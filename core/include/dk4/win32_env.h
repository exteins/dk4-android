#pragma once
#include "dk4/audio_mixer.h"
#include "dk4/font_renderer.h"
#include "dk4/memory.h"
#include "dk4/pe_loader.h"
#include "dk4/x86_cpu.h"
#include <cstdint>
#include <cstdio>
#include <deque>
#include <functional>
#include <map>
#include <string>
#include <unordered_map>
#include <vector>

namespace dk4 {

struct HleStub {
    std::string dll;   // lowercase
    std::string name;
    uint16_t ordinal = 0;
    uint32_t stub_addr = 0;
    std::function<void(X86Cpu&)> handler;
    bool logged_unimpl = false;
};

struct WinMsg {
    uint32_t hwnd = 0;
    uint32_t msg = 0;
    uint32_t wparam = 0;
    uint32_t lparam = 0;
    uint32_t time = 0;
    int32_t pt_x = 0;
    int32_t pt_y = 0;
};

struct WindowClass {
    std::string name;
    uint32_t wndproc = 0;
    uint32_t style = 0;
    uint32_t hinstance = 0;
    uint32_t hcursor = 0;
    uint32_t hicon = 0;
    uint32_t hbr_bg = 0;
};

struct WindowObj {
    uint32_t hwnd = 0;
    std::string class_name;
    std::string title;
    uint32_t wndproc = 0;
    uint32_t style = 0;
    uint32_t ex_style = 0;
    int32_t x = 0, y = 0, w = 640, h = 480;
    uint32_t hmenu = 0;
    uint32_t userdata = 0;
    bool visible = false;
    bool needs_paint = false;
};

struct FileObj {
    FILE* fp = nullptr;
    std::string host_path;
    uint32_t size = 0;
};

struct FileMappingObj {
    uint32_t file_handle = 0;
    uint32_t size = 0;
    std::string name;
};

struct MappedViewObj {
    uint32_t guest_addr = 0;
    uint32_t size = 0;
    uint32_t mapping_handle = 0;
};

struct DDrawPalette {
    uint32_t com_obj = 0;
    uint32_t entries[256] = {0}; // 0xAARRGGBB (alpha=0xFF)
    uint32_t raw_pe[256] = {0};  // PALETTEENTRY (R,G,B,flags)
    int ref_count = 1;
};

struct DDrawSurface {
    uint32_t com_obj = 0;
    int width = 0;
    int height = 0;
    int bpp = 8; // 8, 16, or 32
    int pitch = 0;
    uint32_t caps = 0;
    uint32_t guest_pixels = 0; // Backing pixel buffer in guest RAM
    uint32_t pixel_buf_size = 0;
    uint32_t attached_back = 0; // com_obj of attached backbuffer (for flipping chain)
    uint32_t palette_obj = 0;   // com_obj of attached IDirectDrawPalette
    uint32_t clipper_obj = 0;
    bool has_src_ckey = false;
    uint32_t src_ckey_low = 0;
    uint32_t src_ckey_high = 0;
    bool has_dst_ckey = false;
    uint32_t dst_ckey_low = 0;
    uint32_t dst_ckey_high = 0;
    bool locked = false;
    int ref_count = 1;
    uint32_t linked_hdc = 0;
    // Pixel format masks for 16bpp/32bpp
    uint32_t r_mask = 0xF800, g_mask = 0x07E0, b_mask = 0x001F;
};

struct GdiObject {
    enum Type { BITMAP, FONT, PEN, BRUSH, REGION, PALETTE };
    Type type = BITMAP;
    // Bitmap / DIBSection
    int width = 0;
    int height = 0;
    int bpp = 0;
    int pitch = 0;
    bool top_down = false;
    uint32_t guest_bits = 0;
    uint32_t palette[256] = {0};
    // Font
    int font_height = 12;
    std::string font_face;
    // Pen / Brush
    uint32_t color = 0; // COLORREF 0x00BBGGRR
    int pen_width = 1;
    // Region
    int rgn_l = 0, rgn_t = 0, rgn_r = 0, rgn_b = 0;
    bool rgn_ellipse = false;
};

struct GdiDC {
    uint32_t hdc = 0;
    uint32_t hwnd = 0;
    uint32_t ddraw_surface = 0; // non-zero if created by Surface::GetDC
    uint32_t selected_bitmap = 0;
    uint32_t selected_font = 0;
    uint32_t selected_pen = 0;
    uint32_t selected_brush = 0;
    uint32_t selected_rgn = 0;
    uint32_t text_color = 0x00FFFFFF; // COLORREF
    uint32_t bk_color = 0x00000000;
    int bk_mode = 2; // OPAQUE
    int stretch_mode = 1;
    bool has_clip = false;
    int clip_l = 0, clip_t = 0, clip_r = 0, clip_b = 0;
};

class Win32Env {
public:
    Win32Env(GuestMemory& mem, X86Cpu& cpu);

    void reset();
    void setGameDir(const std::string& dir);
    const std::string& gameDir() const { return game_dir_; }

    // Phase 4: Suez/Panama Canal VFS redirect (World.dat -> World_Canal.dat) & External HD/Mod Override Pack
    void setCanalEnabled(bool enable) { canal_enabled_ = enable; }
    bool canalEnabled() const { return canal_enabled_; }
    bool hasCanalMap() const;
    void setModOverrideDir(const std::string& dir) { mod_override_dir_ = dir; }
    const std::string& modOverrideDir() const { return mod_override_dir_; }

    void setTraceApi(bool enable) { trace_api_ = enable; }
    bool traceApi() const { return trace_api_; }

    // Register a main module or guest DLL
    bool loadMainExe(const std::string& exe_filename, std::string& out_error);
    uint32_t loadGuestDll(const std::string& dll_name);

    // Resolve an imported symbol to an HLE stub address (or real guest export if guest DLL)
    uint32_t resolveImport(const std::string& dll_lower, const std::string& func_name, uint16_t ordinal = 0);

    // Dispatch HLE call when EIP enters [HLE_TRAMPOLINE_BASE, HLE_TRAMPOLINE_END)
    void dispatchHle(X86Cpu& cpu, uint32_t stub_addr);

    // Create a custom COM method stub (returns stub_addr)
    uint32_t registerComStub(const std::string& iface_method, std::function<void(X86Cpu&)> handler);

    // Allocate a guest COM object: [vtable_ptr, magic, obj_id]
    uint32_t createComObject(uint32_t vtable_addr, uint32_t obj_id);

    // Path resolution (case-insensitive within game_dir_)
    std::string resolveHostPath(const std::string& win_path, bool for_write = false) const;
    static std::string toLower(const std::string& s);

    // Framebuffer presentation
    int fbWidth() const { return fb_width_; }
    int fbHeight() const { return fb_height_; }
    const std::vector<uint32_t>& fbArgb() const { return fb_argb_; }
    uint64_t frameCounter() const { return frame_counter_; }
    bool hasNonBlackFrame() const;

    void presentSurface(const DDrawSurface& surf);
    void presentWindowGdi(uint32_t hdc);

    // Input injection
    void postMessage(uint32_t hwnd, uint32_t msg, uint32_t wparam, uint32_t lparam);
    void setMousePos(int x, int y);
    void setMouseButton(int button, bool down); // 0=L, 1=R
    void setKeyState(uint8_t vk, bool down);

    // Virtual time
    uint32_t getTickCount();
    void advanceTimeMs(uint32_t ms) { virtual_time_ms_ += ms; }

    // Process exit status
    bool processExited() const { return process_exited_; }
    uint32_t exitCode() const { return exit_code_; }

    // Main module info
    const LoadedModule* mainModule() const { return main_mod_; }
    LoadedModule* findModuleByHandle(uint32_t hmod);

    // Unimplemented API tracking
    const std::unordered_map<std::string, uint32_t>& unimplCounts() const { return unimpl_counts_; }

    // --- Publicly accessible subsystems for modular win32_*.cpp files ---
    GuestMemory& mem;
    X86Cpu& cpu;

    // Handles
    uint32_t next_handle = 0x1000;
    std::unordered_map<uint32_t, FileObj> files;
    std::unordered_map<uint32_t, FileMappingObj> file_mappings;
    std::unordered_map<uint32_t, MappedViewObj> mapped_views;
    std::unordered_map<uint32_t, std::string> mutexes;
    std::unordered_map<uint32_t, uint32_t> heaps;
    std::unordered_map<uint32_t, uint32_t> tls_slots;
    uint32_t next_tls_index = 1;
    uint32_t last_error = 0;

    // Registry (backed by DH4PK.ini + in-memory map)
    std::map<std::string, std::string> reg_strings;
    std::map<std::string, uint32_t> reg_dwords;
    std::unordered_map<uint32_t, std::string> open_reg_keys;
    void loadIniDefaults();

    // Modules
    std::vector<LoadedModule> modules;
    LoadedModule* main_mod_ = nullptr;
    std::unordered_map<std::string, uint32_t> fake_dll_handles; // HLE-emulated DLL handles

    // Windows & Messages
    std::unordered_map<std::string, WindowClass> wnd_classes;
    std::unordered_map<uint32_t, WindowObj> windows;
    uint32_t main_hwnd = 0;
    std::deque<WinMsg> msg_queue;
    uint8_t key_state[256] = {0};
    uint8_t key_edge[256] = {0};
    int mouse_x = 320, mouse_y = 240;
    int mouse_dx = 0, mouse_dy = 0;
    bool mouse_l = false, mouse_r = false;
    uint32_t empty_peek_count = 0;
    bool quit_posted = false;
    uint32_t quit_code = 0;

    // Font renderer (CP949 Korean pixel font via stb_truetype)
    FontRenderer font_renderer;
    bool loadFontFile(const std::string& path) { return font_renderer.loadFromFile(path); }
    bool loadFontMemory(const uint8_t* data, size_t len) { return font_renderer.loadFromMemory(data, len); }
    bool loadBoldFontFile(const std::string& path) { return font_renderer.loadBoldFromFile(path); }
    bool loadBoldFontMemory(const uint8_t* data, size_t len) { return font_renderer.loadBoldFromMemory(data, len); }
    void setFontTuning(const FontTuning& t) { font_renderer.setTuning(t); }

    // Remaster live Market Trade tooltip good tracker (-1 if none)
    int market_hovered_good_id = -1;
    uint64_t market_hovered_frame = 0;
    uint32_t market_line_hdc = 0;
    int market_line_y = -1;
    int market_line_last_x = -1;
    std::string market_line_cp949;

    // DirectDraw
    uint32_t dd_vtable_1 = 0;
    uint32_t dd_vtable_2 = 0;
    uint32_t dd_vtable_4 = 0;
    uint32_t dd_vtable_7 = 0;
    uint32_t dds_vtable_1 = 0;
    uint32_t dds_vtable_4 = 0;
    uint32_t dds_vtable_7 = 0;
    uint32_t ddp_vtable = 0;
    uint32_t ddc_vtable = 0;
    uint32_t d3d3_vtable = 0;
    uint32_t d3ddev3_vtable = 0;
    uint32_t d3dvp3_vtable = 0;
    uint32_t d3dtex2_vtable = 0;
    uint32_t di_vtable = 0;
    uint32_t did_vtable = 0;

    struct D3DViewportState {
        uint32_t x = 0, y = 0, w = 640, h = 480;
        float clip_x = -1.0f, clip_y = 1.0f, clip_w = 2.0f, clip_h = 2.0f;
        float min_z = 0.0f, max_z = 1.0f;
    };
    struct D3DTextureObj {
        uint32_t surface_obj = 0;
        int ref_count = 1;
    };
    uint32_t d3d_render_target = 0;
    uint32_t d3d_cur_viewport = 0;
    uint32_t d3d_tex_surface[8] = {0};
    bool d3d_colorkey_enable = false;
    bool d3d_alpha_blend_enable = false;
    uint32_t d3d_src_blend = 2;
    uint32_t d3d_dst_blend = 1;
    float d3d_mat_world[16] = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    float d3d_mat_view[16]  = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    float d3d_mat_proj[16]  = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    std::unordered_map<uint32_t, D3DViewportState> d3d_viewports;
    std::unordered_map<uint32_t, D3DTextureObj> d3d_textures;

    int display_width = 800;
    int display_height = 600;
    int display_bpp = 16;
    uint32_t primary_surface = 0;
    uint32_t active_palette = 0;
    std::unordered_map<uint32_t, DDrawSurface> surfaces;
    std::unordered_map<uint32_t, DDrawPalette> palettes;
    std::unordered_map<uint32_t, uint32_t> clippers; // com_obj -> hwnd
    uint32_t next_com_id = 1;

    // GDI32
    std::unordered_map<uint32_t, GdiDC> dcs;
    std::unordered_map<uint32_t, GdiObject> gdi_objs;

    // Audio mixer & BGM command queue (Milestone 4)
    AudioMixer audio_mixer;
    int speed_mult = 1; // 1x, 2x, 4x virtual clock speed multiplier

    // Audio state (koeicda + Koeidsnd)
    int cda_current_track = -1;
    bool cda_playing = false;
    bool cda_paused = false;
    uint32_t cda_start_tick = 0;
    struct DSoundSlot {
        uint32_t id = 0;
        std::vector<uint8_t> wav_data;
        int volume = 0;
        bool playing = false;
        bool loop = false;
    };
    std::unordered_map<uint32_t, DSoundSlot> dsound_slots;
    uint32_t next_dsound_id = 1;

    // Process/Env strings in guest RAM
    uint32_t cmdline_va = 0;
    uint32_t env_a_va = 0;
    uint32_t env_w_va = 0;
    bool process_exited_ = false;
    uint32_t exit_code_ = 0;

    // Registration helpers called in constructor
    void registerAllApis();
    void registerKernelApis();
    void registerUserApis();
    void registerGdiDdrawApis();
    void registerAudioApis();
    void initComVtables();

    void registerApi(const std::string& dll_lower, const std::string& name, std::function<void(X86Cpu&)> handler);

    // Helper for Blt / Pixel conversions
    uint32_t pixelToArgb(const DDrawSurface& s, uint32_t raw) const;
    uint32_t argbToPixel(const DDrawSurface& s, uint32_t argb) const;
    void blitSurface(DDrawSurface& dst, int dx, int dy, int dw, int dh,
                     const DDrawSurface& src, int sx, int sy, int sw, int sh,
                     bool use_src_ckey, uint32_t ckey_lo, uint32_t ckey_hi);
    void fillSurfaceRect(DDrawSurface& dst, int dx, int dy, int dw, int dh, uint32_t color);

private:
    friend class Dk4Runner;

    std::string game_dir_;
    bool canal_enabled_ = false;
    std::string mod_override_dir_;
    bool trace_api_ = false;
    uint32_t virtual_time_ms_ = 1000;
    uint64_t tick_calls_ = 0;

    std::vector<HleStub> stubs_;
    std::unordered_map<std::string, uint32_t> api_to_stub_; // "dll!name" -> stub_addr
    std::unordered_map<std::string, std::function<void(X86Cpu&)>> registered_handlers_;
    std::unordered_map<std::string, uint32_t> unimpl_counts_;

    int fb_width_ = 800;
    int fb_height_ = 600;
    std::vector<uint32_t> fb_argb_;
    uint64_t frame_counter_ = 0;
};

} // namespace dk4
