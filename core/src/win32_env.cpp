#include "dk4/win32_env.h"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <sys/stat.h>

namespace dk4 {

Win32Env::Win32Env(GuestMemory& m, X86Cpu& c)
    : mem(m), cpu(c), fb_argb_(800 * 600, 0xFF000000u) {
    cpu.setHleCallback([this](X86Cpu& x, uint32_t stub) { dispatchHle(x, stub); });
    registerAllApis();
}

std::string Win32Env::toLower(const std::string& s) {
    std::string out = s;
    for (char& ch : out) ch = static_cast<char>(std::tolower(static_cast<unsigned char>(ch)));
    return out;
}

void Win32Env::reset() {
    for (auto& kv : files) {
        if (kv.second.fp) std::fclose(kv.second.fp);
    }
    files.clear();
    file_mappings.clear();
    mapped_views.clear();
    mutexes.clear();
    heaps.clear();
    tls_slots.clear();
    next_handle = 0x1000;
    next_tls_index = 1;
    last_error = 0;

    reg_strings.clear();
    reg_dwords.clear();
    open_reg_keys.clear();

    modules.clear();
    main_mod_ = nullptr;
    fake_dll_handles.clear();

    wnd_classes.clear();
    windows.clear();
    main_hwnd = 0;
    msg_queue.clear();
    std::memset(key_state, 0, sizeof(key_state));
    mouse_x = 400; mouse_y = 300;
    mouse_l = false; mouse_r = false;
    empty_peek_count = 0;
    quit_posted = false;
    quit_code = 0;

    surfaces.clear();
    palettes.clear();
    clippers.clear();
    d3d_viewports.clear();
    d3d_textures.clear();
    d3d_render_target = 0;
    d3d_cur_viewport = 0;
    std::memset(d3d_tex_surface, 0, sizeof(d3d_tex_surface));
    d3d_colorkey_enable = false;
    d3d_alpha_blend_enable = false;
    d3d_src_blend = 2;
    d3d_dst_blend = 1;
    static constexpr float kIdent[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    std::memcpy(d3d_mat_world, kIdent, sizeof(kIdent));
    std::memcpy(d3d_mat_view,  kIdent, sizeof(kIdent));
    std::memcpy(d3d_mat_proj,  kIdent, sizeof(kIdent));
    primary_surface = 0;
    active_palette = 0;
    next_com_id = 1;
    display_width = 800;
    display_height = 600;
    display_bpp = 16;

    dcs.clear();
    gdi_objs.clear();

    audio_mixer.reset();
    cda_current_track = -1;
    cda_playing = false;
    cda_paused = false;
    dsound_slots.clear();
    next_dsound_id = 1;

    stubs_.clear();
    api_to_stub_.clear();
    unimpl_counts_.clear();

    fb_width_ = 800;
    fb_height_ = 600;
    fb_argb_.assign(static_cast<size_t>(fb_width_ * fb_height_), 0xFF000000u);
    frame_counter_ = 0;
    virtual_time_ms_ = 1000;
    tick_calls_ = 0;
    process_exited_ = false;
    exit_code_ = 0;

    // Allocate static command line & environment blocks in guest RAM
    cmdline_va = mem.allocStaticString("\"C:\\DH4PK\\DH4PK.exe\"");
    const char env_a[] = "PATH=C:\\WINDOWS;C:\\DH4PK\0SYSTEMROOT=C:\\WINDOWS\0\0";
    env_a_va = mem.allocStaticBytes(env_a, sizeof(env_a), 4);
    std::vector<uint16_t> env_w;
    for (size_t i = 0; i < sizeof(env_a); ++i) env_w.push_back(static_cast<uint8_t>(env_a[i]));
    env_w_va = mem.allocStaticBytes(env_w.data(), static_cast<uint32_t>(env_w.size() * 2), 4);

    // Pre-create COM vtables in guest RAM
    initComVtables();
}

void Win32Env::setGameDir(const std::string& dir) {
    game_dir_ = dir;
    while (!game_dir_.empty() && (game_dir_.back() == '/' || game_dir_.back() == '\\')) {
        game_dir_.pop_back();
    }
    loadIniDefaults();
}

void Win32Env::loadIniDefaults() {
    // Safe software 2D DirectDraw defaults for DH4PK
    reg_dwords["environment"] = 1;
    reg_dwords["surfaceonvideo"] = 0;
    reg_dwords["3drendering"] = 0;
    reg_dwords["expect8bittexture"] = 1;
    reg_dwords["3donlyemulation"] = 0;
    reg_dwords["fullscreen"] = 1;
    reg_dwords["usewheel"] = 0;
    reg_dwords["forceallupdate"] = 0;
    reg_dwords["bgm"] = 1;
    reg_dwords["se"] = 1;
    reg_dwords["movie"] = 0;
    reg_dwords["opening"] = 0;
    reg_dwords["window"] = 0;
    reg_strings["installdir"] = "C:\\DH4PK\\";

    std::string ini_path = resolveHostPath("DH4PK.ini", false);
    std::ifstream f(ini_path);
    if (!f) return;
    std::string line;
    while (std::getline(f, line)) {
        while (!line.empty() && (line.back() == '\r' || line.back() == '\n' || line.back() == ' ')) line.pop_back();
        if (line.empty() || line[0] == ';' || line[0] == '[') continue;
        auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        std::string k = toLower(line.substr(0, eq));
        std::string v = line.substr(eq + 1);
        // Force 2D software rendering & system memory surfaces for clean DirectDraw HLE
        if (k == "3drendering") v = "0";
        if (k == "surfaceonvideo") v = "0";
        reg_strings[k] = v;
        try {
            reg_dwords[k] = static_cast<uint32_t>(std::stoul(v));
        } catch (...) {}
    }
}

namespace {
std::string resolveInRoot(const std::string& root, const std::string& rel, bool for_write) {
    if (root.empty() || rel.empty()) return {};
    std::string cur = root;
    size_t start = 0;
    while (start < rel.size()) {
        size_t slash = rel.find('/', start);
        std::string part = (slash == std::string::npos) ? rel.substr(start) : rel.substr(start, slash - start);
        start = (slash == std::string::npos) ? rel.size() : slash + 1;
        if (part.empty() || part == ".") continue;

        std::string direct = cur + "/" + part;
        struct stat st{};
        if (stat(direct.c_str(), &st) == 0) {
            cur = direct;
            continue;
        }
        DIR* d = opendir(cur.c_str());
        bool found = false;
        if (d) {
            std::string want = Win32Env::toLower(part);
            while (struct dirent* ent = readdir(d)) {
                if (Win32Env::toLower(ent->d_name) == want) {
                    cur = cur + "/" + ent->d_name;
                    found = true;
                    break;
                }
            }
            closedir(d);
        }
        if (!found) {
            if (for_write) {
                cur = cur + "/" + part;
            } else {
                return {};
            }
        }
    }
    return cur;
}
} // namespace

bool Win32Env::hasCanalMap() const {
    if (game_dir_.empty()) return false;
    return !resolveInRoot(game_dir_, "World_Canal.dat", false).empty();
}

std::string Win32Env::resolveHostPath(const std::string& win_path, bool for_write) const {
    if (game_dir_.empty()) return {};
    std::string p = win_path;
    // Normalize backslashes
    for (char& c : p) if (c == '\\') c = '/';
    // Strip drive prefix like C:/DH4PK/ or C:/ or D:/
    if (p.size() >= 2 && p[1] == ':') {
        p = p.substr(2);
    }
    while (!p.empty() && p[0] == '/') p.erase(p.begin());
    // Strip leading "dh4pk/" if present (since C:\DH4PK maps to game_dir_)
    std::string plow = toLower(p);
    if (plow.rfind("dh4pk/", 0) == 0) {
        p = p.substr(6);
    }
    // Strip leading "./"
    while (p.rfind("./", 0) == 0) p = p.substr(2);

    // Prevent path traversal
    if (p.find("..") != std::string::npos) return {};

    // Phase 4: Suez & Panama Canal Mode (World.dat -> World_Canal.dat)
    if (!for_write && canal_enabled_ && toLower(p) == "world.dat") {
        std::string canal = resolveInRoot(game_dir_, "World_Canal.dat", false);
        if (!canal.empty()) return canal;
    }

    // Phase 4: External HD / Custom Resource Pack override directory (non-invasive read-only overlay)
    if (!for_write && !mod_override_dir_.empty()) {
        std::string ov = resolveInRoot(mod_override_dir_, p, false);
        if (!ov.empty()) return ov;
    }

    return resolveInRoot(game_dir_, p, for_write);
}

bool Win32Env::loadMainExe(const std::string& exe_filename, std::string& out_error) {
    std::string host_path = resolveHostPath(exe_filename, false);
    if (host_path.empty()) {
        out_error = "Could not locate executable '" + exe_filename + "' in " + game_dir_;
        return false;
    }

    LoadedModule mod;
    auto resolver = [this](const std::string& dll_lower, const std::string& fn, uint16_t ord) {
        return resolveImport(dll_lower, fn, ord);
    };
    if (!PeLoader::loadPeFile(host_path, mem, resolver, mod, false, out_error)) {
        return false;
    }
    modules.push_back(std::move(mod));
    main_mod_ = &modules.back();

    cpu.eip = main_mod_->entry_point;
    cpu.regs[ESP] = GUEST_STACK_TOP;
    cpu.push32(HLE_EXIT_SENTINEL);

    std::printf("[LOADER] Loaded %s at 0x%08X (size=0x%X, EP=0x%08X, imports=%zu)\n",
                main_mod_->name.c_str(), main_mod_->image_base, main_mod_->image_size,
                main_mod_->entry_point, stubs_.size());
    return true;
}

uint32_t Win32Env::loadGuestDll(const std::string& dll_name) {
    std::string low = toLower(dll_name);
    // Strip path if any
    size_t pos = low.find_last_of("/\\");
    if (pos != std::string::npos) low = low.substr(pos + 1);
    if (low.find('.') == std::string::npos) low += ".dll";

    // Check if already loaded as a real guest DLL
    for (const auto& m : modules) {
        if (m.name == low) return m.image_base;
    }

    // Known HLE-emulated system/Koei DLLs get synthetic module handles
    static const char* hle_dlls[] = {
        "kernel32.dll", "user32.dll", "gdi32.dll", "ddraw.dll", "dinput.dll",
        "dsound.dll", "winmm.dll", "_inmm.dll", "advapi32.dll", "dh4reg32.dll",
        "ole32.dll", "imm32.dll", "version.dll", "koeicda.dll", "koeidsnd.dll",
        "d3dim.dll", "d3dim700.dll", "quartz.dll", "dmusic.dll", "shell32.dll",
        "comctl32.dll", "msvcrt.dll"
    };
    for (const char* h : hle_dlls) {
        if (low == h) {
            auto it = fake_dll_handles.find(low);
            if (it != fake_dll_handles.end()) return it->second;
            uint32_t handle = 0x71000000u + static_cast<uint32_t>(fake_dll_handles.size() + 1) * 0x10000u;
            fake_dll_handles[low] = handle;
            return handle;
        }
    }

    // Otherwise try loading a real guest DLL from game_dir_ (e.g. World0.dll, World1.dll)
    std::string host_path = resolveHostPath(dll_name, false);
    if (host_path.empty()) {
        std::printf("[LOADER] LoadLibraryA('%s') -> NOT FOUND\n", dll_name.c_str());
        return 0;
    }
    LoadedModule mod;
    std::string err;
    auto resolver = [this](const std::string& d, const std::string& fn, uint16_t ord) {
        return resolveImport(d, fn, ord);
    };
    if (!PeLoader::loadPeFile(host_path, mem, resolver, mod, true, err)) {
        std::printf("[LOADER] Failed loading guest DLL '%s': %s\n", dll_name.c_str(), err.c_str());
        return 0;
    }
    uint32_t base = mod.image_base;
    uint32_t ep = mod.entry_point;
    modules.push_back(std::move(mod));
    main_mod_ = &modules[0]; // preserve pointer after vector realloc

    std::printf("[LOADER] Loaded guest DLL %s at 0x%08X (EP=0x%08X, exports=%zu)\n",
                low.c_str(), base, ep, modules.back().exports_by_name.size());

    // Invoke DllMain(hinstDLL, DLL_PROCESS_ATTACH=1, 0)
    if (ep != 0) {
        cpu.callGuestStdcall(ep, {base, 1u, 0u});
    }
    return base;
}

LoadedModule* Win32Env::findModuleByHandle(uint32_t hmod) {
    if (hmod == 0 && !modules.empty()) return &modules[0];
    for (auto& m : modules) {
        if (m.image_base == hmod) return &m;
    }
    return nullptr;
}

void Win32Env::registerApi(const std::string& dll_lower, const std::string& name, std::function<void(X86Cpu&)> handler) {
    registered_handlers_[dll_lower + "!" + name] = std::move(handler);
}

void Win32Env::registerAllApis() {
    registerKernelApis();
    registerUserApis();
    registerGdiDdrawApis();
    registerAudioApis();
}

uint32_t Win32Env::resolveImport(const std::string& dll_lower, const std::string& func_name, uint16_t ordinal) {
    std::string norm_dll = dll_lower;
    // Alias _inmm.dll -> winmm.dll for audio/timer functions
    if (norm_dll == "_inmm.dll") norm_dll = "winmm.dll";
    // Alias dh4reg32.dll -> advapi32.dll
    if (norm_dll == "dh4reg32.dll") norm_dll = "advapi32.dll";

    std::string key = norm_dll + "!" + func_name;
    auto it = api_to_stub_.find(key);
    if (it != api_to_stub_.end()) return it->second;

    uint32_t id = static_cast<uint32_t>(stubs_.size());
    uint32_t addr = HLE_TRAMPOLINE_BASE + id * 4u;

    HleStub stub;
    stub.dll = norm_dll;
    stub.name = func_name;
    stub.ordinal = ordinal;
    stub.stub_addr = addr;

    auto hit = registered_handlers_.find(key);
    if (hit != registered_handlers_.end()) {
        stub.handler = hit->second;
    }

    stubs_.push_back(std::move(stub));
    api_to_stub_[key] = addr;
    return addr;
}

uint32_t Win32Env::registerComStub(const std::string& iface_method, std::function<void(X86Cpu&)> handler) {
    uint32_t id = static_cast<uint32_t>(stubs_.size());
    uint32_t addr = HLE_TRAMPOLINE_BASE + id * 4u;
    HleStub stub;
    stub.dll = "com";
    stub.name = iface_method;
    stub.stub_addr = addr;
    stub.handler = std::move(handler);
    stubs_.push_back(std::move(stub));
    return addr;
}

uint32_t Win32Env::createComObject(uint32_t vtable_addr, uint32_t obj_id) {
    uint32_t ptr = mem.alloc(16, 16, true);
    mem.write32(ptr + 0, vtable_addr);
    mem.write32(ptr + 4, 0x444B3443u); // "DK4C" magic
    mem.write32(ptr + 8, obj_id);
    return ptr;
}

void Win32Env::dispatchHle(X86Cpu& c, uint32_t stub_addr) {
    uint32_t idx = (stub_addr - HLE_TRAMPOLINE_BASE) / 4u;
    if (idx >= stubs_.size()) {
        char buf[96];
        std::snprintf(buf, sizeof(buf), "Invalid HLE stub 0x%08X", stub_addr);
        c.raiseFault(buf);
        return;
    }
    HleStub& s = stubs_[idx];
    if (trace_api_) {
        uint32_t caller = mem.read32(c.regs[ESP]);
        std::printf("[API] %s!%s(0x%X, 0x%X, 0x%X, 0x%X) from 0x%08X\n",
                    s.dll.c_str(), s.name.c_str(), c.arg(0), c.arg(1), c.arg(2), c.arg(3), caller);
    }
    if (s.handler) {
        s.handler(c);
        return;
    }
    // Unimplemented API fallback: log once, count, and return 0 (cdecl-safe: pops 0 args — may need fixup if stdcall)
    std::string full = s.dll + "!" + s.name;
    unimpl_counts_[full]++;
    if (!s.logged_unimpl) {
        s.logged_unimpl = true;
        uint32_t caller = mem.read32(c.regs[ESP]);
        std::printf("[UNIMPL] %s(0x%X, 0x%X, 0x%X, 0x%X) caller=0x%08X\n",
                    full.c_str(), c.arg(0), c.arg(1), c.arg(2), c.arg(3), caller);
    }
    c.hleReturn(0, 0);
}

uint32_t Win32Env::getTickCount() {
    // Advance slowly on repeated polling so spin-wait timers never freeze
    tick_calls_++;
    if ((tick_calls_ & 0x3Fu) == 0) {
        virtual_time_ms_ += 1;
    }
    return virtual_time_ms_;
}

void Win32Env::postMessage(uint32_t hwnd, uint32_t msg, uint32_t wparam, uint32_t lparam) {
    WinMsg m;
    m.hwnd = hwnd ? hwnd : main_hwnd;
    m.msg = msg;
    m.wparam = wparam;
    m.lparam = lparam;
    m.time = getTickCount();
    m.pt_x = mouse_x;
    m.pt_y = mouse_y;
    msg_queue.push_back(m);
}

void Win32Env::setMousePos(int x, int y) {
    mouse_dx += (x - mouse_x);
    mouse_dy += (y - mouse_y);
    mouse_x = x;
    mouse_y = y;
    uint32_t lparam = (static_cast<uint32_t>(y & 0xFFFF) << 16) | static_cast<uint32_t>(x & 0xFFFF);
    uint32_t wparam = (mouse_l ? 0x0001u : 0u) | (mouse_r ? 0x0002u : 0u);
    postMessage(main_hwnd, 0x0200u, wparam, lparam); // WM_MOUSEMOVE
}

void Win32Env::setMouseButton(int button, bool down) {
    uint32_t lparam = (static_cast<uint32_t>(mouse_y & 0xFFFF) << 16) | static_cast<uint32_t>(mouse_x & 0xFFFF);
    if (button == 0) {
        if (down && !mouse_l) key_edge[0x01] = 1;
        mouse_l = down;
        key_state[0x01] = down ? 0x80 : 0x00;
        postMessage(main_hwnd, down ? 0x0201u : 0x0202u, down ? 0x0001u : 0u, lparam);
    } else if (button == 1) {
        if (down && !mouse_r) key_edge[0x02] = 1;
        mouse_r = down;
        key_state[0x02] = down ? 0x80 : 0x00;
        postMessage(main_hwnd, down ? 0x0204u : 0x0205u, down ? 0x0002u : 0u, lparam);
    }
}

void Win32Env::setKeyState(uint8_t vk, bool down) {
    if (down && !(key_state[vk] & 0x80)) key_edge[vk] = 1;
    key_state[vk] = down ? 0x80 : 0x00;
    postMessage(main_hwnd, down ? 0x0100u : 0x0101u, vk, down ? 1u : 0xC0000001u);
}

bool Win32Env::hasNonBlackFrame() const {
    int non_black = 0;
    for (uint32_t c : fb_argb_) {
        if ((c & 0x00FFFFFFu) != 0) {
            if (++non_black >= 64) return true;
        }
    }
    return false;
}

void Win32Env::presentSurface(const DDrawSurface& surf) {
    if (surf.width <= 0 || surf.height <= 0 || surf.guest_pixels == 0) return;
    fb_width_ = surf.width;
    fb_height_ = surf.height;
    fb_argb_.resize(static_cast<size_t>(fb_width_ * fb_height_));

    const uint8_t* base = mem.ptr(surf.guest_pixels, surf.pixel_buf_size);
    if (!base) return;

    for (int y = 0; y < surf.height; ++y) {
        const uint8_t* row = base + y * surf.pitch;
        uint32_t* dst = fb_argb_.data() + y * surf.width;
        if (surf.bpp == 8) {
            const uint32_t* pal = nullptr;
            uint32_t pid = surf.palette_obj ? surf.palette_obj : active_palette;
            auto pit = palettes.find(pid);
            if (pit != palettes.end()) pal = pit->second.entries;
            for (int x = 0; x < surf.width; ++x) {
                uint8_t idx = row[x];
                dst[x] = pal ? pal[idx] : (0xFF000000u | (idx << 16) | (idx << 8) | idx);
            }
        } else if (surf.bpp == 16) {
            const uint16_t* r16 = reinterpret_cast<const uint16_t*>(row);
            if (surf.g_mask == 0x03E0u) {
                for (int x = 0; x < surf.width; ++x) {
                    uint32_t p = r16[x];
                    uint32_t r = (p >> 10) & 0x1Fu; r = (r << 3) | (r >> 2);
                    uint32_t g = (p >> 5) & 0x1Fu;  g = (g << 3) | (g >> 2);
                    uint32_t b = p & 0x1Fu;         b = (b << 3) | (b >> 2);
                    dst[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
                }
            } else {
                for (int x = 0; x < surf.width; ++x) {
                    uint32_t p = r16[x];
                    uint32_t r = (p >> 11) & 0x1Fu; r = (r << 3) | (r >> 2);
                    uint32_t g = (p >> 5) & 0x3Fu;  g = (g << 2) | (g >> 4);
                    uint32_t b = p & 0x1Fu;         b = (b << 3) | (b >> 2);
                    dst[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
                }
            }
        } else if (surf.bpp == 24) {
            for (int x = 0; x < surf.width; ++x) {
                uint32_t b = row[x * 3 + 0], g = row[x * 3 + 1], r = row[x * 3 + 2];
                dst[x] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        } else {
            const uint32_t* r32 = reinterpret_cast<const uint32_t*>(row);
            for (int x = 0; x < surf.width; ++x) {
                dst[x] = 0xFF000000u | (r32[x] & 0x00FFFFFFu);
            }
        }
    }
    frame_counter_++;
}

void Win32Env::presentWindowGdi(uint32_t hdc) {
    auto it = dcs.find(hdc);
    if (it == dcs.end()) return;
    if (it->second.ddraw_surface) {
        auto sit = surfaces.find(it->second.ddraw_surface);
        if (sit != surfaces.end()) {
            presentSurface(sit->second);
            return;
        }
    }
    if (it->second.selected_bitmap) {
        auto bit = gdi_objs.find(it->second.selected_bitmap);
        if (bit != gdi_objs.end() && bit->second.guest_bits) {
            DDrawSurface tmp;
            tmp.width = bit->second.width;
            tmp.height = bit->second.height;
            tmp.bpp = bit->second.bpp;
            tmp.pitch = bit->second.pitch;
            tmp.guest_pixels = bit->second.guest_bits;
            tmp.pixel_buf_size = static_cast<uint32_t>(tmp.pitch * tmp.height);
            presentSurface(tmp);
        }
    }
}

} // namespace dk4
