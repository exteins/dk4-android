#include "dk4/runner.h"
#include <zlib.h>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace dk4 {

namespace {

constexpr uint32_t kSaveMagic   = 0x53344B44u; // "DK4S"
constexpr uint32_t kSaveVersion = 1u;
constexpr uint32_t kPageSize    = 4096u;

class GzWriter {
public:
    explicit GzWriter(gzFile f) : f_(f) {}
    bool ok() const { return ok_; }

    void writeBytes(const void* data, size_t len) {
        if (!ok_ || len == 0) return;
        const uint8_t* p = static_cast<const uint8_t*>(data);
        while (len > 0) {
            unsigned chunk = static_cast<unsigned>(len > 0x40000000u ? 0x40000000u : len);
            int w = gzwrite(f_, p, chunk);
            if (w <= 0) { ok_ = false; return; }
            p += w;
            len -= static_cast<size_t>(w);
        }
    }

    template <typename T>
    void writePod(const T& v) { writeBytes(&v, sizeof(T)); }

    void writeStr(const std::string& s) {
        uint32_t len = static_cast<uint32_t>(s.size());
        writePod(len);
        if (len > 0) writeBytes(s.data(), len);
    }

private:
    gzFile f_;
    bool ok_ = true;
};

class GzReader {
public:
    explicit GzReader(gzFile f) : f_(f) {}
    bool ok() const { return ok_; }

    void readBytes(void* data, size_t len) {
        if (!ok_ || len == 0) return;
        uint8_t* p = static_cast<uint8_t*>(data);
        while (len > 0) {
            unsigned chunk = static_cast<unsigned>(len > 0x40000000u ? 0x40000000u : len);
            int r = gzread(f_, p, chunk);
            if (r <= 0) { ok_ = false; return; }
            p += r;
            len -= static_cast<size_t>(r);
        }
    }

    template <typename T>
    void readPod(T& v) { readBytes(&v, sizeof(T)); }

    std::string readStr() {
        uint32_t len = 0;
        readPod(len);
        if (!ok_ || len > 16u * 1024u * 1024u) { ok_ = false; return {}; }
        std::string s(len, '\0');
        if (len > 0) readBytes(s.data(), len);
        return s;
    }

private:
    gzFile f_;
    bool ok_ = true;
};

bool isZeroPage(const uint8_t* p) {
    const uint64_t* q = reinterpret_cast<const uint64_t*>(p);
    for (size_t i = 0; i < kPageSize / 8; ++i) {
        if (q[i] != 0) return false;
    }
    return true;
}

} // namespace

bool Dk4Runner::saveState(const std::string& path) {
    if (cpu_.faulted || env_.processExited() || !env_.main_mod_) {
        last_error_ = "Cannot save state: game not running";
        return false;
    }

    std::string tmp_path = path + ".tmp";
    gzFile gz = gzopen(tmp_path.c_str(), "wb1");
    if (!gz) {
        last_error_ = "Failed to open save-state file for writing: " + tmp_path;
        return false;
    }

    GzWriter w(gz);
    w.writePod(kSaveMagic);
    w.writePod(kSaveVersion);
    w.writePod(reached_winmain_);

    // 1) CPU state
    w.writeBytes(cpu_.regs, sizeof(cpu_.regs));
    w.writePod(cpu_.eip);
    w.writePod(cpu_.eflags);
    w.writePod(cpu_.fs_base);
    w.writeBytes(cpu_.fpu.st, sizeof(cpu_.fpu.st));
    w.writePod(cpu_.fpu.top);
    w.writePod(cpu_.fpu.cw);
    w.writePod(cpu_.fpu.sw);
    w.writePod(cpu_.fpu.tw);
    w.writePod(cpu_.insn_count);
    w.writePod(cpu_.halted);
    w.writePod(cpu_.yield_requested);

    // 2) GuestMemory allocator + non-zero 4KB RAM pages
    w.writePod(mem_.dll_cursor_);
    w.writePod(mem_.env_cursor_);
    uint32_t nblocks = static_cast<uint32_t>(mem_.blocks_.size());
    w.writePod(nblocks);
    for (const auto& b : mem_.blocks_) {
        w.writePod(b.addr);
        w.writePod(b.size);
        uint8_t used = b.used ? 1u : 0u;
        w.writePod(used);
    }

    uint32_t total_pages = GUEST_RAM_SIZE / kPageSize;
    std::vector<uint32_t> nonzero_pages;
    nonzero_pages.reserve(8192);
    const uint8_t* raw = mem_.raw();
    for (uint32_t pg = 0; pg < total_pages; ++pg) {
        if (!isZeroPage(raw + pg * kPageSize)) {
            nonzero_pages.push_back(pg);
        }
    }
    uint32_t npg = static_cast<uint32_t>(nonzero_pages.size());
    w.writePod(npg);
    for (uint32_t pg : nonzero_pages) {
        w.writePod(pg);
        w.writeBytes(raw + pg * kPageSize, kPageSize);
    }

    // 3) Win32Env scalars & tables
    w.writePod(env_.next_handle);
    w.writePod(env_.next_tls_index);
    w.writePod(env_.last_error);
    w.writePod(env_.cmdline_va);
    w.writePod(env_.env_a_va);
    w.writePod(env_.env_w_va);
    w.writePod(env_.virtual_time_ms_);
    w.writePod(env_.tick_calls_);
    w.writePod(env_.fb_width_);
    w.writePod(env_.fb_height_);
    w.writePod(env_.frame_counter_);

    // Open file handles
    uint32_t nfiles = static_cast<uint32_t>(env_.files.size());
    w.writePod(nfiles);
    for (const auto& kv : env_.files) {
        w.writePod(kv.first);
        w.writeStr(kv.second.host_path);
        w.writePod(kv.second.size);
        int64_t pos = kv.second.fp ? static_cast<int64_t>(std::ftell(kv.second.fp)) : 0;
        w.writePod(pos);
    }

    // File mappings & views
    w.writePod(static_cast<uint32_t>(env_.file_mappings.size()));
    for (const auto& kv : env_.file_mappings) {
        w.writePod(kv.first);
        w.writePod(kv.second.file_handle);
        w.writePod(kv.second.size);
        w.writeStr(kv.second.name);
    }
    w.writePod(static_cast<uint32_t>(env_.mapped_views.size()));
    for (const auto& kv : env_.mapped_views) {
        w.writePod(kv.first);
        w.writePod(kv.second.guest_addr);
        w.writePod(kv.second.size);
        w.writePod(kv.second.mapping_handle);
    }

    // Mutexes, heaps, TLS
    w.writePod(static_cast<uint32_t>(env_.mutexes.size()));
    for (const auto& kv : env_.mutexes) { w.writePod(kv.first); w.writeStr(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.heaps.size()));
    for (const auto& kv : env_.heaps) { w.writePod(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.tls_slots.size()));
    for (const auto& kv : env_.tls_slots) { w.writePod(kv.first); w.writePod(kv.second); }

    // Registry
    w.writePod(static_cast<uint32_t>(env_.reg_strings.size()));
    for (const auto& kv : env_.reg_strings) { w.writeStr(kv.first); w.writeStr(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.reg_dwords.size()));
    for (const auto& kv : env_.reg_dwords) { w.writeStr(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.open_reg_keys.size()));
    for (const auto& kv : env_.open_reg_keys) { w.writePod(kv.first); w.writeStr(kv.second); }

    // Loaded modules & fake DLL handles
    w.writePod(static_cast<uint32_t>(env_.modules.size()));
    for (const auto& m : env_.modules) {
        w.writeStr(m.name);
        w.writeStr(m.full_path);
        w.writePod(m.image_base);
        w.writePod(m.image_size);
        w.writePod(m.entry_point);
        w.writePod(m.rsrc_rva);
        w.writePod(m.rsrc_size);
        w.writePod(m.timestamp);
        uint8_t isd = m.is_dll ? 1u : 0u;
        w.writePod(isd);
        w.writePod(static_cast<uint32_t>(m.exports_by_name.size()));
        for (const auto& e : m.exports_by_name) { w.writeStr(e.first); w.writePod(e.second); }
        w.writePod(static_cast<uint32_t>(m.exports_by_ordinal.size()));
        for (const auto& e : m.exports_by_ordinal) { w.writePod(e.first); w.writePod(e.second); }
    }
    w.writePod(static_cast<uint32_t>(env_.fake_dll_handles.size()));
    for (const auto& kv : env_.fake_dll_handles) { w.writeStr(kv.first); w.writePod(kv.second); }

    // Extra dynamic stubs resolved after startup (e.g. World0/1.dll imports)
    w.writePod(static_cast<uint32_t>(env_.stubs_.size()));
    for (const auto& st : env_.stubs_) {
        w.writeStr(st.dll);
        w.writeStr(st.name);
        w.writePod(st.ordinal);
        w.writePod(st.stub_addr);
    }

    // Windows & messages
    w.writePod(static_cast<uint32_t>(env_.wnd_classes.size()));
    for (const auto& kv : env_.wnd_classes) {
        w.writeStr(kv.first);
        w.writeStr(kv.second.name);
        w.writePod(kv.second.wndproc);
        w.writePod(kv.second.style);
        w.writePod(kv.second.hinstance);
        w.writePod(kv.second.hcursor);
        w.writePod(kv.second.hicon);
        w.writePod(kv.second.hbr_bg);
    }
    w.writePod(static_cast<uint32_t>(env_.windows.size()));
    for (const auto& kv : env_.windows) {
        w.writePod(kv.first);
        const auto& win = kv.second;
        w.writePod(win.hwnd);
        w.writeStr(win.class_name);
        w.writeStr(win.title);
        w.writePod(win.wndproc);
        w.writePod(win.style);
        w.writePod(win.ex_style);
        w.writePod(win.x); w.writePod(win.y); w.writePod(win.w); w.writePod(win.h);
        w.writePod(win.hmenu);
        w.writePod(win.userdata);
        w.writePod(win.visible);
        w.writePod(win.needs_paint);
    }
    w.writePod(env_.main_hwnd);
    w.writePod(static_cast<uint32_t>(env_.msg_queue.size()));
    for (const auto& m : env_.msg_queue) w.writePod(m);
    w.writePod(env_.mouse_x);
    w.writePod(env_.mouse_y);
    w.writePod(env_.empty_peek_count);
    w.writePod(env_.quit_posted);
    w.writePod(env_.quit_code);

    // DirectDraw & Direct3D 3
    w.writePod(env_.display_width);
    w.writePod(env_.display_height);
    w.writePod(env_.display_bpp);
    w.writePod(env_.primary_surface);
    w.writePod(env_.active_palette);
    w.writePod(env_.next_com_id);

    w.writePod(static_cast<uint32_t>(env_.surfaces.size()));
    for (const auto& kv : env_.surfaces) { w.writePod(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.palettes.size()));
    for (const auto& kv : env_.palettes) { w.writePod(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.clippers.size()));
    for (const auto& kv : env_.clippers) { w.writePod(kv.first); w.writePod(kv.second); }

    w.writePod(env_.d3d_render_target);
    w.writePod(env_.d3d_cur_viewport);
    w.writeBytes(env_.d3d_tex_surface, sizeof(env_.d3d_tex_surface));
    w.writePod(env_.d3d_colorkey_enable);
    w.writePod(env_.d3d_alpha_blend_enable);
    w.writePod(env_.d3d_src_blend);
    w.writePod(env_.d3d_dst_blend);
    w.writeBytes(env_.d3d_mat_world, sizeof(env_.d3d_mat_world));
    w.writeBytes(env_.d3d_mat_view, sizeof(env_.d3d_mat_view));
    w.writeBytes(env_.d3d_mat_proj, sizeof(env_.d3d_mat_proj));
    w.writePod(static_cast<uint32_t>(env_.d3d_viewports.size()));
    for (const auto& kv : env_.d3d_viewports) { w.writePod(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.d3d_textures.size()));
    for (const auto& kv : env_.d3d_textures) { w.writePod(kv.first); w.writePod(kv.second); }

    // GDI32
    w.writePod(static_cast<uint32_t>(env_.dcs.size()));
    for (const auto& kv : env_.dcs) { w.writePod(kv.first); w.writePod(kv.second); }
    w.writePod(static_cast<uint32_t>(env_.gdi_objs.size()));
    for (const auto& kv : env_.gdi_objs) {
        w.writePod(kv.first);
        const auto& g = kv.second;
        w.writePod(g.type);
        w.writePod(g.width); w.writePod(g.height); w.writePod(g.bpp); w.writePod(g.pitch);
        w.writePod(g.top_down);
        w.writePod(g.guest_bits);
        w.writeBytes(g.palette, sizeof(g.palette));
        w.writePod(g.font_height);
        w.writeStr(g.font_face);
        w.writePod(g.color);
        w.writePod(g.pen_width);
        w.writePod(g.rgn_l); w.writePod(g.rgn_t); w.writePod(g.rgn_r); w.writePod(g.rgn_b);
        w.writePod(g.rgn_ellipse);
    }

    // Audio state
    w.writePod(env_.cda_current_track);
    w.writePod(env_.cda_playing);
    w.writePod(env_.cda_paused);
    w.writePod(env_.cda_start_tick);
    w.writePod(env_.next_dsound_id);
    w.writePod(static_cast<uint32_t>(env_.dsound_slots.size()));
    for (const auto& kv : env_.dsound_slots) {
        w.writePod(kv.first);
        w.writePod(kv.second.id);
        uint32_t wlen = static_cast<uint32_t>(kv.second.wav_data.size());
        w.writePod(wlen);
        if (wlen > 0) w.writeBytes(kv.second.wav_data.data(), wlen);
        w.writePod(kv.second.volume);
        w.writePod(kv.second.playing);
        w.writePod(kv.second.loop);
    }

    int close_rc = gzclose(gz);
    if (!w.ok() || close_rc != Z_OK) {
        std::remove(tmp_path.c_str());
        last_error_ = "Failed while writing compressed save-state";
        return false;
    }
    if (std::rename(tmp_path.c_str(), path.c_str()) != 0) {
        std::remove(tmp_path.c_str());
        last_error_ = "Failed to finalize save-state file";
        return false;
    }
    std::printf("[SAVESTATE] Saved %s (%u non-zero pages)\n", path.c_str(), npg);
    return true;
}

bool Dk4Runner::loadState(const std::string& path) {
    if (!env_.main_mod_) {
        last_error_ = "Game must be loaded before loading save-state";
        return false;
    }

    gzFile gz = gzopen(path.c_str(), "rb");
    if (!gz) {
        last_error_ = "Save-state file not found: " + path;
        return false;
    }

    GzReader r(gz);
    uint32_t magic = 0, ver = 0;
    r.readPod(magic);
    r.readPod(ver);
    if (!r.ok() || magic != kSaveMagic || ver != kSaveVersion) {
        gzclose(gz);
        last_error_ = "Invalid or incompatible save-state format";
        return false;
    }

    bool saved_winmain = false;
    r.readPod(saved_winmain);

    // 1) CPU state
    uint32_t regs[8];
    uint32_t eip = 0, eflags = 0, fs_base = 0;
    X87State fpu;
    uint64_t insn_count = 0;
    bool halted = false, yield_req = false;
    r.readBytes(regs, sizeof(regs));
    r.readPod(eip);
    r.readPod(eflags);
    r.readPod(fs_base);
    r.readBytes(fpu.st, sizeof(fpu.st));
    r.readPod(fpu.top);
    r.readPod(fpu.cw);
    r.readPod(fpu.sw);
    r.readPod(fpu.tw);
    r.readPod(insn_count);
    r.readPod(halted);
    r.readPod(yield_req);

    // 2) GuestMemory allocator + pages
    uint32_t dll_cursor = 0, env_cursor = 0, nblocks = 0;
    r.readPod(dll_cursor);
    r.readPod(env_cursor);
    r.readPod(nblocks);
    if (!r.ok() || nblocks > 1000000u) { gzclose(gz); last_error_ = "Corrupt save-state blocks"; return false; }
    std::vector<GuestMemory::Block> blocks(nblocks);
    for (uint32_t i = 0; i < nblocks; ++i) {
        uint8_t used = 0;
        r.readPod(blocks[i].addr);
        r.readPod(blocks[i].size);
        r.readPod(used);
        blocks[i].used = (used != 0);
    }

    uint32_t npg = 0;
    r.readPod(npg);
    uint32_t total_pages = GUEST_RAM_SIZE / kPageSize;
    if (!r.ok() || npg > total_pages) { gzclose(gz); last_error_ = "Corrupt save-state RAM"; return false; }

    // Commit CPU + RAM restore
    std::memcpy(cpu_.regs, regs, sizeof(regs));
    cpu_.eip = eip;
    cpu_.eflags = eflags;
    cpu_.fs_base = fs_base;
    cpu_.fpu = fpu;
    cpu_.insn_count = insn_count;
    cpu_.halted = halted;
    cpu_.yield_requested = yield_req;
    cpu_.faulted = false;
    cpu_.fault_msg.clear();
    reached_winmain_ = saved_winmain;
    if (reached_winmain_) cpu_.removeEipHook(DH4PK_WINMAIN_VA);

    mem_.dll_cursor_ = dll_cursor;
    mem_.env_cursor_ = env_cursor;
    mem_.blocks_ = std::move(blocks);
    uint8_t* raw = mem_.raw();
    std::memset(raw, 0, GUEST_RAM_SIZE);
    for (uint32_t i = 0; i < npg; ++i) {
        uint32_t pg = 0;
        r.readPod(pg);
        if (!r.ok() || pg >= total_pages) { gzclose(gz); last_error_ = "Corrupt save-state page"; return false; }
        r.readBytes(raw + pg * kPageSize, kPageSize);
    }

    // 3) Close existing open files before overwriting Win32Env state
    for (auto& kv : env_.files) {
        if (kv.second.fp) std::fclose(kv.second.fp);
    }
    env_.files.clear();

    r.readPod(env_.next_handle);
    r.readPod(env_.next_tls_index);
    r.readPod(env_.last_error);
    r.readPod(env_.cmdline_va);
    r.readPod(env_.env_a_va);
    r.readPod(env_.env_w_va);
    r.readPod(env_.virtual_time_ms_);
    r.readPod(env_.tick_calls_);
    r.readPod(env_.fb_width_);
    r.readPod(env_.fb_height_);
    r.readPod(env_.frame_counter_);

    uint32_t nfiles = 0;
    r.readPod(nfiles);
    for (uint32_t i = 0; i < nfiles; ++i) {
        uint32_t h = 0; uint32_t sz = 0; int64_t pos = 0;
        r.readPod(h);
        std::string hp = r.readStr();
        r.readPod(sz);
        r.readPod(pos);
        FILE* fp = std::fopen(hp.c_str(), "rb");
        if (!fp) fp = std::fopen(hp.c_str(), "r+b");
        if (fp && pos > 0) std::fseek(fp, static_cast<long>(pos), SEEK_SET);
        env_.files[h] = FileObj{fp, hp, sz};
    }

    env_.file_mappings.clear();
    uint32_t nmaps = 0; r.readPod(nmaps);
    for (uint32_t i = 0; i < nmaps; ++i) {
        uint32_t k = 0; FileMappingObj fm;
        r.readPod(k); r.readPod(fm.file_handle); r.readPod(fm.size); fm.name = r.readStr();
        env_.file_mappings[k] = std::move(fm);
    }
    env_.mapped_views.clear();
    uint32_t nviews = 0; r.readPod(nviews);
    for (uint32_t i = 0; i < nviews; ++i) {
        uint32_t k = 0; MappedViewObj mv;
        r.readPod(k); r.readPod(mv.guest_addr); r.readPod(mv.size); r.readPod(mv.mapping_handle);
        env_.mapped_views[k] = mv;
    }

    env_.mutexes.clear();
    uint32_t nmtx = 0; r.readPod(nmtx);
    for (uint32_t i = 0; i < nmtx; ++i) { uint32_t k = 0; r.readPod(k); env_.mutexes[k] = r.readStr(); }
    env_.heaps.clear();
    uint32_t nhp = 0; r.readPod(nhp);
    for (uint32_t i = 0; i < nhp; ++i) { uint32_t k = 0, v = 0; r.readPod(k); r.readPod(v); env_.heaps[k] = v; }
    env_.tls_slots.clear();
    uint32_t ntls = 0; r.readPod(ntls);
    for (uint32_t i = 0; i < ntls; ++i) { uint32_t k = 0, v = 0; r.readPod(k); r.readPod(v); env_.tls_slots[k] = v; }

    env_.reg_strings.clear();
    uint32_t nrs = 0; r.readPod(nrs);
    for (uint32_t i = 0; i < nrs; ++i) { std::string k = r.readStr(); env_.reg_strings[k] = r.readStr(); }
    env_.reg_dwords.clear();
    uint32_t nrd = 0; r.readPod(nrd);
    for (uint32_t i = 0; i < nrd; ++i) { std::string k = r.readStr(); uint32_t v = 0; r.readPod(v); env_.reg_dwords[k] = v; }
    env_.open_reg_keys.clear();
    uint32_t nrk = 0; r.readPod(nrk);
    for (uint32_t i = 0; i < nrk; ++i) { uint32_t k = 0; r.readPod(k); env_.open_reg_keys[k] = r.readStr(); }

    env_.modules.clear();
    uint32_t nmod = 0; r.readPod(nmod);
    env_.modules.reserve(nmod + 4);
    for (uint32_t i = 0; i < nmod; ++i) {
        LoadedModule m;
        m.name = r.readStr();
        m.full_path = r.readStr();
        r.readPod(m.image_base); r.readPod(m.image_size); r.readPod(m.entry_point);
        r.readPod(m.rsrc_rva); r.readPod(m.rsrc_size); r.readPod(m.timestamp);
        uint8_t isd = 0; r.readPod(isd); m.is_dll = (isd != 0);
        uint32_t nen = 0; r.readPod(nen);
        for (uint32_t j = 0; j < nen; ++j) { std::string k = r.readStr(); uint32_t v = 0; r.readPod(v); m.exports_by_name[k] = v; }
        uint32_t neo = 0; r.readPod(neo);
        for (uint32_t j = 0; j < neo; ++j) { uint16_t k = 0; uint32_t v = 0; r.readPod(k); r.readPod(v); m.exports_by_ordinal[k] = v; }
        env_.modules.push_back(std::move(m));
    }
    env_.main_mod_ = env_.modules.empty() ? nullptr : &env_.modules[0];

    env_.fake_dll_handles.clear();
    uint32_t nfd = 0; r.readPod(nfd);
    for (uint32_t i = 0; i < nfd; ++i) { std::string k = r.readStr(); uint32_t v = 0; r.readPod(v); env_.fake_dll_handles[k] = v; }

    // Restore any dynamically added HLE stubs (COM stubs at start of stubs_ stay untouched & bound!)
    uint32_t nstubs = 0; r.readPod(nstubs);
    for (uint32_t i = 0; i < nstubs; ++i) {
        std::string dll = r.readStr();
        std::string name = r.readStr();
        uint16_t ord = 0; uint32_t saddr = 0;
        r.readPod(ord); r.readPod(saddr);
        if (i < env_.stubs_.size()) continue;
        std::string key = dll + "!" + name;
        HleStub st;
        st.dll = dll; st.name = name; st.ordinal = ord; st.stub_addr = saddr;
        auto hit = env_.registered_handlers_.find(key);
        if (hit != env_.registered_handlers_.end()) st.handler = hit->second;
        env_.stubs_.push_back(std::move(st));
        env_.api_to_stub_[key] = saddr;
    }

    // Windows & messages
    env_.wnd_classes.clear();
    uint32_t nwc = 0; r.readPod(nwc);
    for (uint32_t i = 0; i < nwc; ++i) {
        std::string k = r.readStr();
        WindowClass wc;
        wc.name = r.readStr();
        r.readPod(wc.wndproc); r.readPod(wc.style); r.readPod(wc.hinstance);
        r.readPod(wc.hcursor); r.readPod(wc.hicon); r.readPod(wc.hbr_bg);
        env_.wnd_classes[k] = std::move(wc);
    }
    env_.windows.clear();
    uint32_t nwin = 0; r.readPod(nwin);
    for (uint32_t i = 0; i < nwin; ++i) {
        uint32_t k = 0; r.readPod(k);
        WindowObj win;
        r.readPod(win.hwnd);
        win.class_name = r.readStr(); win.title = r.readStr();
        r.readPod(win.wndproc); r.readPod(win.style); r.readPod(win.ex_style);
        r.readPod(win.x); r.readPod(win.y); r.readPod(win.w); r.readPod(win.h);
        r.readPod(win.hmenu); r.readPod(win.userdata); r.readPod(win.visible); r.readPod(win.needs_paint);
        env_.windows[k] = std::move(win);
    }
    r.readPod(env_.main_hwnd);
    env_.msg_queue.clear();
    uint32_t nmsg = 0; r.readPod(nmsg);
    for (uint32_t i = 0; i < nmsg; ++i) { WinMsg m; r.readPod(m); env_.msg_queue.push_back(m); }
    r.readPod(env_.mouse_x);
    r.readPod(env_.mouse_y);
    r.readPod(env_.empty_peek_count);
    r.readPod(env_.quit_posted);
    r.readPod(env_.quit_code);

    // Clear live pressed input state so no keys/buttons stick after load
    std::memset(env_.key_state, 0, sizeof(env_.key_state));
    std::memset(env_.key_edge, 0, sizeof(env_.key_edge));
    env_.mouse_l = false; env_.mouse_r = false;
    env_.mouse_dx = 0; env_.mouse_dy = 0;

    // DirectDraw & Direct3D 3
    r.readPod(env_.display_width);
    r.readPod(env_.display_height);
    r.readPod(env_.display_bpp);
    r.readPod(env_.primary_surface);
    r.readPod(env_.active_palette);
    r.readPod(env_.next_com_id);

    env_.surfaces.clear();
    uint32_t nsurf = 0; r.readPod(nsurf);
    for (uint32_t i = 0; i < nsurf; ++i) { uint32_t k = 0; DDrawSurface s; r.readPod(k); r.readPod(s); env_.surfaces[k] = s; }
    env_.palettes.clear();
    uint32_t npal = 0; r.readPod(npal);
    for (uint32_t i = 0; i < npal; ++i) { uint32_t k = 0; DDrawPalette p; r.readPod(k); r.readPod(p); env_.palettes[k] = p; }
    env_.clippers.clear();
    uint32_t nclip = 0; r.readPod(nclip);
    for (uint32_t i = 0; i < nclip; ++i) { uint32_t k = 0, v = 0; r.readPod(k); r.readPod(v); env_.clippers[k] = v; }

    r.readPod(env_.d3d_render_target);
    r.readPod(env_.d3d_cur_viewport);
    r.readBytes(env_.d3d_tex_surface, sizeof(env_.d3d_tex_surface));
    r.readPod(env_.d3d_colorkey_enable);
    r.readPod(env_.d3d_alpha_blend_enable);
    r.readPod(env_.d3d_src_blend);
    r.readPod(env_.d3d_dst_blend);
    r.readBytes(env_.d3d_mat_world, sizeof(env_.d3d_mat_world));
    r.readBytes(env_.d3d_mat_view, sizeof(env_.d3d_mat_view));
    r.readBytes(env_.d3d_mat_proj, sizeof(env_.d3d_mat_proj));

    env_.d3d_viewports.clear();
    uint32_t nvp = 0; r.readPod(nvp);
    for (uint32_t i = 0; i < nvp; ++i) { uint32_t k = 0; Win32Env::D3DViewportState vp; r.readPod(k); r.readPod(vp); env_.d3d_viewports[k] = vp; }
    env_.d3d_textures.clear();
    uint32_t ntex = 0; r.readPod(ntex);
    for (uint32_t i = 0; i < ntex; ++i) { uint32_t k = 0; Win32Env::D3DTextureObj tx; r.readPod(k); r.readPod(tx); env_.d3d_textures[k] = tx; }

    // GDI32
    env_.dcs.clear();
    uint32_t ndc = 0; r.readPod(ndc);
    for (uint32_t i = 0; i < ndc; ++i) { uint32_t k = 0; GdiDC dc; r.readPod(k); r.readPod(dc); env_.dcs[k] = dc; }
    env_.gdi_objs.clear();
    uint32_t ngdi = 0; r.readPod(ngdi);
    for (uint32_t i = 0; i < ngdi; ++i) {
        uint32_t k = 0; r.readPod(k);
        GdiObject g;
        r.readPod(g.type);
        r.readPod(g.width); r.readPod(g.height); r.readPod(g.bpp); r.readPod(g.pitch);
        r.readPod(g.top_down); r.readPod(g.guest_bits);
        r.readBytes(g.palette, sizeof(g.palette));
        r.readPod(g.font_height); g.font_face = r.readStr();
        r.readPod(g.color); r.readPod(g.pen_width);
        r.readPod(g.rgn_l); r.readPod(g.rgn_t); r.readPod(g.rgn_r); r.readPod(g.rgn_b);
        r.readPod(g.rgn_ellipse);
        env_.gdi_objs[k] = std::move(g);
    }

    // Audio state
    r.readPod(env_.cda_current_track);
    r.readPod(env_.cda_playing);
    r.readPod(env_.cda_paused);
    r.readPod(env_.cda_start_tick);
    r.readPod(env_.next_dsound_id);
    env_.dsound_slots.clear();
    uint32_t nds = 0; r.readPod(nds);
    for (uint32_t i = 0; i < nds; ++i) {
        uint32_t k = 0; Win32Env::DSoundSlot sl;
        r.readPod(k); r.readPod(sl.id);
        uint32_t wlen = 0; r.readPod(wlen);
        if (wlen > 0 && wlen < 64u * 1024u * 1024u) {
            sl.wav_data.resize(wlen);
            r.readBytes(sl.wav_data.data(), wlen);
        }
        r.readPod(sl.volume); r.readPod(sl.playing); r.readPod(sl.loop);
        env_.dsound_slots[k] = std::move(sl);
    }

    gzclose(gz);
    if (!r.ok()) {
        last_error_ = "Truncated or corrupt save-state file";
        return false;
    }

    env_.process_exited_ = false;
    env_.exit_code_ = 0;
    env_.audio_mixer.reset();
    if (env_.cda_playing && !env_.cda_paused && env_.cda_current_track > 0) {
        env_.audio_mixer.pushBgmCommand(BgmCommand::PLAY, env_.cda_current_track);
    } else {
        env_.audio_mixer.pushBgmCommand(BgmCommand::STOP, 0);
    }

    auto pit = env_.surfaces.find(env_.primary_surface);
    if (pit != env_.surfaces.end()) {
        env_.presentSurface(pit->second);
    }

    std::printf("[SAVESTATE] Loaded %s (%u pages, eip=0x%08X, frame=%llu)\n",
                path.c_str(), npg, cpu_.eip, static_cast<unsigned long long>(env_.frame_counter_));
    return true;
}

} // namespace dk4
