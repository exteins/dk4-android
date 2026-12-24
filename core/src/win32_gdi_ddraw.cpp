#include "dk4/win32_env.h"
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

namespace dk4 {

namespace {

constexpr uint32_t DD_OK = 0;
constexpr uint32_t DDERR_NOINTERFACE = 0x80004002u;
constexpr uint32_t DDERR_INVALIDPARAMS = 0x80070057u;
constexpr uint32_t DDERR_NOTFOUND = 0x887600FFu;

// DDSURFACEDESC / DDSURFACEDESC2 offsets (identical up to offset 0x6C!)
// +0x00 dwSize (108 for DDSD, 124 for DDSD2)
// +0x04 dwFlags
// +0x08 dwHeight
// +0x0C dwWidth
// +0x10 lPitch
// +0x14 dwBackBufferCount
// +0x24 lpSurface
// +0x48 ddpfPixelFormat (32 bytes: +0 dwSize=32, +4 dwFlags, +8 dwFourCC, +12 dwRGBBitCount, +16 R, +20 G, +24 B, +28 A)
// +0x68 ddsCaps.dwCaps

constexpr uint32_t DDSD_CAPS            = 0x00000001u;
constexpr uint32_t DDSD_HEIGHT          = 0x00000002u;
constexpr uint32_t DDSD_WIDTH           = 0x00000004u;
constexpr uint32_t DDSD_PITCH           = 0x00000008u;
constexpr uint32_t DDSD_BACKBUFFERCOUNT = 0x00000020u;
constexpr uint32_t DDSD_PIXELFORMAT     = 0x00001000u;

constexpr uint32_t DDSCAPS_BACKBUFFER   = 0x00000004u;
constexpr uint32_t DDSCAPS_COMPLEX      = 0x00000008u;
constexpr uint32_t DDSCAPS_FLIP         = 0x00000010u;
constexpr uint32_t DDSCAPS_PRIMARYSURFACE = 0x00000200u;

constexpr uint32_t DDPF_PALETTEINDEXED8 = 0x00000020u;
constexpr uint32_t DDPF_RGB             = 0x00000040u;

constexpr uint32_t DDBLT_COLORFILL      = 0x00000400u;
constexpr uint32_t DDBLT_KEYSRC         = 0x00008000u;
constexpr uint32_t DDBLT_KEYSRCOVERRIDE = 0x00010000u;
constexpr uint32_t DDBLTFAST_SRCCOLORKEY  = 0x00000001u;
constexpr uint32_t DDBLTFAST_DESTCOLORKEY = 0x00000002u;
constexpr uint32_t DDBLTFAST_WAIT         = 0x00000010u;

inline float readF32(GuestMemory& mem, uint32_t addr) {
    uint32_t u = mem.read32(addr);
    float f;
    std::memcpy(&f, &u, 4);
    return f;
}

inline void writeF32(GuestMemory& mem, uint32_t addr, float f) {
    uint32_t u;
    std::memcpy(&u, &f, 4);
    mem.write32(addr, u);
}

void matMul4x4(const float a[16], const float b[16], float out[16]) {
    float r[16];
    for (int row = 0; row < 4; ++row) {
        for (int col = 0; col < 4; ++col) {
            r[row * 4 + col] =
                a[row * 4 + 0] * b[0 * 4 + col] +
                a[row * 4 + 1] * b[1 * 4 + col] +
                a[row * 4 + 2] * b[2 * 4 + col] +
                a[row * 4 + 3] * b[3 * 4 + col];
        }
    }
    std::memcpy(out, r, sizeof(r));
}

struct TLVert {
    float sx, sy, sz, rhw;
    uint32_t color;
    float tu, tv;
};

void writePixelFormat(GuestMemory& mem, uint32_t pf_ptr, int bpp, uint32_t rm, uint32_t gm, uint32_t bm) {
    mem.write32(pf_ptr + 0, 32);
    if (bpp == 8) {
        mem.write32(pf_ptr + 4, DDPF_RGB | DDPF_PALETTEINDEXED8);
        mem.write32(pf_ptr + 8, 0);
        mem.write32(pf_ptr + 12, 8);
        mem.write32(pf_ptr + 16, 0);
        mem.write32(pf_ptr + 20, 0);
        mem.write32(pf_ptr + 24, 0);
        mem.write32(pf_ptr + 28, 0);
    } else if (bpp == 16) {
        mem.write32(pf_ptr + 4, DDPF_RGB);
        mem.write32(pf_ptr + 8, 0);
        mem.write32(pf_ptr + 12, 16);
        mem.write32(pf_ptr + 16, rm);
        mem.write32(pf_ptr + 20, gm);
        mem.write32(pf_ptr + 24, bm);
        mem.write32(pf_ptr + 28, 0);
    } else {
        mem.write32(pf_ptr + 4, DDPF_RGB);
        mem.write32(pf_ptr + 8, 0);
        mem.write32(pf_ptr + 12, 32);
        mem.write32(pf_ptr + 16, 0x00FF0000u);
        mem.write32(pf_ptr + 20, 0x0000FF00u);
        mem.write32(pf_ptr + 24, 0x000000FFu);
        mem.write32(pf_ptr + 28, 0);
    }
}

void writeSurfaceDesc(GuestMemory& mem, uint32_t desc_ptr, const DDrawSurface& s, bool include_ptr) {
    uint32_t dwSize = mem.read32(desc_ptr);
    if (dwSize < 108) dwSize = 108;
    mem.write32(desc_ptr + 0x04, DDSD_CAPS | DDSD_HEIGHT | DDSD_WIDTH | DDSD_PITCH | DDSD_PIXELFORMAT);
    mem.write32(desc_ptr + 0x08, static_cast<uint32_t>(s.height));
    mem.write32(desc_ptr + 0x0C, static_cast<uint32_t>(s.width));
    mem.write32(desc_ptr + 0x10, static_cast<uint32_t>(s.pitch));
    mem.write32(desc_ptr + 0x14, s.attached_back ? 1u : 0u);
    if (include_ptr) mem.write32(desc_ptr + 0x24, s.guest_pixels);
    writePixelFormat(mem, desc_ptr + 0x48, s.bpp, s.r_mask, s.g_mask, s.b_mask);
    mem.write32(desc_ptr + 0x68, s.caps);
}

} // namespace

uint32_t Win32Env::pixelToArgb(const DDrawSurface& s, uint32_t raw) const {
    if (s.bpp == 8) {
        uint32_t pid = s.palette_obj ? s.palette_obj : active_palette;
        auto pit = palettes.find(pid);
        if (pit != palettes.end()) return pit->second.entries[raw & 0xFF];
        uint32_t g = raw & 0xFF;
        return 0xFF000000u | (g << 16) | (g << 8) | g;
    } else if (s.bpp == 16) {
        if (s.g_mask == 0x03E0u) {
            uint32_t r5 = (raw >> 10) & 0x1Fu;
            uint32_t g5 = (raw >> 5) & 0x1Fu;
            uint32_t b5 = raw & 0x1Fu;
            return 0xFF000000u | (((r5 << 3) | (r5 >> 2)) << 16) | (((g5 << 3) | (g5 >> 2)) << 8) | ((b5 << 3) | (b5 >> 2));
        }
        uint32_t r5 = (raw >> 11) & 0x1Fu;
        uint32_t g6 = (raw >> 5) & 0x3Fu;
        uint32_t b5 = raw & 0x1Fu;
        return 0xFF000000u | (((r5 << 3) | (r5 >> 2)) << 16) | (((g6 << 2) | (g6 >> 4)) << 8) | ((b5 << 3) | (b5 >> 2));
    }
    return 0xFF000000u | (raw & 0x00FFFFFFu);
}

uint32_t Win32Env::argbToPixel(const DDrawSurface& s, uint32_t argb) const {
    if (s.bpp == 8) {
        return argb & 0xFF;
    } else if (s.bpp == 16) {
        uint32_t r = (argb >> 16) & 0xFF;
        uint32_t g = (argb >> 8) & 0xFF;
        uint32_t b = argb & 0xFF;
        if (s.g_mask == 0x03E0u) {
            return ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
        }
        return ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3);
    }
    return argb & 0x00FFFFFFu;
}

void Win32Env::fillSurfaceRect(DDrawSurface& dst, int dx, int dy, int dw, int dh, uint32_t color) {
    if (!dst.guest_pixels || dw <= 0 || dh <= 0) return;
    int x0 = std::max(0, dx), y0 = std::max(0, dy);
    int x1 = std::min(dst.width, dx + dw), y1 = std::min(dst.height, dy + dh);
    if (x0 >= x1 || y0 >= y1) return;
    uint8_t* base = mem.ptr(dst.guest_pixels, dst.pixel_buf_size);
    if (!base) return;
    for (int y = y0; y < y1; ++y) {
        uint8_t* row = base + y * dst.pitch;
        if (dst.bpp == 8) {
            std::memset(row + x0, static_cast<int>(color & 0xFF), static_cast<size_t>(x1 - x0));
        } else if (dst.bpp == 16) {
            uint16_t* r16 = reinterpret_cast<uint16_t*>(row);
            uint16_t c16 = static_cast<uint16_t>(color);
            for (int x = x0; x < x1; ++x) r16[x] = c16;
        } else {
            uint32_t* r32 = reinterpret_cast<uint32_t*>(row);
            for (int x = x0; x < x1; ++x) r32[x] = color;
        }
    }
}

void Win32Env::blitSurface(DDrawSurface& dst, int dx, int dy, int dw, int dh,
                           const DDrawSurface& src, int sx, int sy, int sw, int sh,
                           bool use_src_ckey, uint32_t ckey_lo, uint32_t ckey_hi) {
    if (!dst.guest_pixels || !src.guest_pixels || dw <= 0 || dh <= 0 || sw <= 0 || sh <= 0) return;
    uint8_t* dbase = mem.ptr(dst.guest_pixels, dst.pixel_buf_size);
    const uint8_t* sbase = mem.ptr(src.guest_pixels, src.pixel_buf_size);
    if (!dbase || !sbase) return;

    // Fast path: 1:1 same-bpp unclipped/clipped copy
    if (dw == sw && dh == sh && dst.bpp == src.bpp) {
        int x0 = 0, y0 = 0, w = dw, h = dh;
        if (dx < 0) { x0 = -dx; w += dx; sx -= dx; dx = 0; }
        if (dy < 0) { y0 = -dy; h += dy; sy -= dy; dy = 0; }
        if (sx < 0) { int d = -sx; dx += d; sx = 0; w -= d; }
        if (sy < 0) { int d = -sy; dy += d; sy = 0; h -= d; }
        if (dx + w > dst.width) w = dst.width - dx;
        if (dy + h > dst.height) h = dst.height - dy;
        if (sx + w > src.width) w = src.width - sx;
        if (sy + h > src.height) h = src.height - sy;
        if (w <= 0 || h <= 0) return;
        (void)x0; (void)y0;

        if (!use_src_ckey) {
            size_t row_bytes = static_cast<size_t>(w) * static_cast<size_t>(dst.bpp / 8);
            for (int y = 0; y < h; ++y) {
                std::memcpy(dbase + (dy + y) * dst.pitch + dx * (dst.bpp / 8),
                            sbase + (sy + y) * src.pitch + sx * (src.bpp / 8),
                            row_bytes);
            }
            return;
        }
        if (dst.bpp == 8) {
            for (int y = 0; y < h; ++y) {
                uint8_t* dr = dbase + (dy + y) * dst.pitch + dx;
                const uint8_t* sr = sbase + (sy + y) * src.pitch + sx;
                for (int x = 0; x < w; ++x) {
                    uint8_t p = sr[x];
                    if (p < ckey_lo || p > ckey_hi) dr[x] = p;
                }
            }
            return;
        }
        if (dst.bpp == 16) {
            for (int y = 0; y < h; ++y) {
                uint16_t* dr = reinterpret_cast<uint16_t*>(dbase + (dy + y) * dst.pitch) + dx;
                const uint16_t* sr = reinterpret_cast<const uint16_t*>(sbase + (sy + y) * src.pitch) + sx;
                for (int x = 0; x < w; ++x) {
                    uint16_t p = sr[x];
                    if (p < ckey_lo || p > ckey_hi) dr[x] = p;
                }
            }
            return;
        }
    }

    // Fast path: scaled 16bpp -> 16bpp (heavily used by 256-strip ocean perspective renderer)
    if (dst.bpp == 16 && src.bpp == 16) {
        int y0 = (dy < 0) ? -dy : 0;
        int y1 = (dy + dh > dst.height) ? (dst.height - dy) : dh;
        int x0 = (dx < 0) ? -dx : 0;
        int x1 = (dx + dw > dst.width) ? (dst.width - dx) : dw;
        if (x0 >= x1 || y0 >= y1) return;

        uint64_t step_x = (static_cast<uint64_t>(sw) << 16) / static_cast<uint64_t>(dw);
        uint64_t start_u = (static_cast<uint64_t>(sx) << 16) + static_cast<uint64_t>(x0) * step_x;
        uint32_t max_cx = static_cast<uint32_t>(src.width - 1);

        for (int y = y0; y < y1; ++y) {
            int cy = sy + (y * sh) / dh;
            if (cy < 0 || cy >= src.height) continue;
            const uint16_t* srow = reinterpret_cast<const uint16_t*>(sbase + cy * src.pitch);
            uint16_t* drow = reinterpret_cast<uint16_t*>(dbase + (dy + y) * dst.pitch) + dx;
            uint64_t u = start_u;
            if (!use_src_ckey) {
                for (int x = x0; x < x1; ++x) {
                    uint32_t cx = static_cast<uint32_t>(u >> 16);
                    if (cx <= max_cx) drow[x] = srow[cx];
                    u += step_x;
                }
            } else {
                for (int x = x0; x < x1; ++x) {
                    uint32_t cx = static_cast<uint32_t>(u >> 16);
                    if (cx <= max_cx) {
                        uint16_t p = srow[cx];
                        if (p < ckey_lo || p > ckey_hi) drow[x] = p;
                    }
                    u += step_x;
                }
            }
        }
        return;
    }

    // General scaled / cross-bpp blit
    for (int y = 0; y < dh; ++y) {
        int ty = dy + y;
        if (ty < 0 || ty >= dst.height) continue;
        int cy = sy + (y * sh) / dh;
        if (cy < 0 || cy >= src.height) continue;
        const uint8_t* srow = sbase + cy * src.pitch;
        uint8_t* drow = dbase + ty * dst.pitch;

        for (int x = 0; x < dw; ++x) {
            int tx = dx + x;
            if (tx < 0 || tx >= dst.width) continue;
            int cx = sx + (x * sw) / dw;
            if (cx < 0 || cx >= src.width) continue;

            uint32_t raw = 0;
            if (src.bpp == 8) raw = srow[cx];
            else if (src.bpp == 16) raw = reinterpret_cast<const uint16_t*>(srow)[cx];
            else raw = reinterpret_cast<const uint32_t*>(srow)[cx];

            if (use_src_ckey && raw >= ckey_lo && raw <= ckey_hi) continue;

            uint32_t out_px = (src.bpp == dst.bpp) ? raw : argbToPixel(dst, pixelToArgb(src, raw));
            if (dst.bpp == 8) drow[tx] = static_cast<uint8_t>(out_px);
            else if (dst.bpp == 16) reinterpret_cast<uint16_t*>(drow)[tx] = static_cast<uint16_t>(out_px);
            else reinterpret_cast<uint32_t*>(drow)[tx] = out_px;
        }
    }
}

void Win32Env::initComVtables() {
    auto allocVtable = [&](const std::vector<uint32_t>& entries) -> uint32_t {
        uint32_t vt = mem.allocStaticBytes(entries.data(), static_cast<uint32_t>(entries.size() * 4), 4);
        return vt;
    };

    // --- Helper to create a DDrawSurface object ---
    auto makeSurface = [this](int w, int h, int bpp, uint32_t caps, uint32_t vtable) -> uint32_t {
        if (w <= 0) w = display_width;
        if (h <= 0) h = display_height;
        if (bpp <= 0) bpp = display_bpp;
        int pitch = ((w * (bpp / 8)) + 3) & ~3;
        uint32_t sz = static_cast<uint32_t>(pitch * h);
        uint32_t pixels = mem.alloc(sz, 16, true);
        uint32_t obj = createComObject(vtable, next_com_id++);
        DDrawSurface s;
        s.com_obj = obj;
        s.width = w; s.height = h; s.bpp = bpp; s.pitch = pitch;
        s.caps = caps;
        s.guest_pixels = pixels;
        s.pixel_buf_size = sz;
        if (bpp == 16) { s.r_mask = 0xF800; s.g_mask = 0x07E0; s.b_mask = 0x001F; }
        else if (bpp == 32) { s.r_mask = 0x00FF0000; s.g_mask = 0x0000FF00; s.b_mask = 0x000000FF; }
        surfaces[obj] = s;
        return obj;
    };

    // =========================================================================
    // IDirectDrawPalette vtable (7 slots)
    // =========================================================================
    uint32_t ddp_qi = registerComStub("IDDPalette::QueryInterface", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t ddp_addref = registerComStub("IDDPalette::AddRef", [](X86Cpu& c) { c.hleReturn(2, 4); });
    uint32_t ddp_rel = registerComStub("IDDPalette::Release", [](X86Cpu& c) { c.hleReturn(0, 4); });
    uint32_t ddp_getcaps = registerComStub("IDDPalette::GetCaps", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 0x04); // DDPCAPS_8BIT
        c.hleReturn(DD_OK, 8);
    });
    uint32_t ddp_getentries = registerComStub("IDDPalette::GetEntries", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), start = c.arg(2), count = c.arg(3), dst = c.arg(4);
        auto it = palettes.find(obj);
        if (it != palettes.end() && dst) {
            for (uint32_t i = 0; i < count && start + i < 256; ++i) {
                mem.write32(dst + i * 4, it->second.raw_pe[start + i]);
            }
        }
        c.hleReturn(DD_OK, 20);
    });
    uint32_t ddp_init = registerComStub("IDDPalette::Initialize", [](X86Cpu& c) { c.hleReturn(DD_OK, 16); });
    uint32_t ddp_setentries = registerComStub("IDDPalette::SetEntries", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), start = c.arg(2), count = c.arg(3), src = c.arg(4);
        auto it = palettes.find(obj);
        if (it != palettes.end() && src) {
            for (uint32_t i = 0; i < count && start + i < 256; ++i) {
                uint32_t pe = mem.read32(src + i * 4);
                it->second.raw_pe[start + i] = pe;
                uint32_t r = pe & 0xFF, g = (pe >> 8) & 0xFF, b = (pe >> 16) & 0xFF;
                it->second.entries[start + i] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
            active_palette = obj;
            // Re-present primary if 8bpp
            auto pit = surfaces.find(primary_surface);
            if (pit != surfaces.end() && pit->second.bpp == 8) presentSurface(pit->second);
        }
        c.hleReturn(DD_OK, 20);
    });
    ddp_vtable = allocVtable({ddp_qi, ddp_addref, ddp_rel, ddp_getcaps, ddp_getentries, ddp_init, ddp_setentries});

    // =========================================================================
    // IDirectDrawClipper vtable (9 slots)
    // =========================================================================
    uint32_t ddc_qi = registerComStub("IDDClipper::QueryInterface", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t ddc_addref = registerComStub("IDDClipper::AddRef", [](X86Cpu& c) { c.hleReturn(2, 4); });
    uint32_t ddc_rel = registerComStub("IDDClipper::Release", [](X86Cpu& c) { c.hleReturn(0, 4); });
    uint32_t ddc_getcl = registerComStub("IDDClipper::GetClipList", [](X86Cpu& c) { c.hleReturn(DD_OK, 16); });
    uint32_t ddc_gethwnd = registerComStub("IDDClipper::GetHWnd", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), clippers[c.arg(0)]);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t ddc_init = registerComStub("IDDClipper::Initialize", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t ddc_isch = registerComStub("IDDClipper::IsClipListChanged", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 0);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t ddc_setcl = registerComStub("IDDClipper::SetClipList", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t ddc_sethwnd = registerComStub("IDDClipper::SetHWnd", [this](X86Cpu& c) {
        clippers[c.arg(0)] = c.arg(2);
        c.hleReturn(DD_OK, 12);
    });
    ddc_vtable = allocVtable({ddc_qi, ddc_addref, ddc_rel, ddc_getcl, ddc_gethwnd, ddc_init, ddc_isch, ddc_setcl, ddc_sethwnd});

    // =========================================================================
    // IDirectDrawSurface / 2 / 3 / 4 / 7 vtable (45 slots)
    // =========================================================================
    uint32_t dds_qi = registerComStub("IDDSurface::QueryInterface", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), riid = c.arg(1), ppv = c.arg(2);
        uint32_t d1 = riid ? mem.read32(riid) : 0;
        if (d1 == 0x2CDCD9E0u || d1 == 0x93281502u) { // IDirect3DTexture / IDirect3DTexture2
            uint32_t tex_obj = createComObject(d3dtex2_vtable, next_com_id++);
            d3d_textures[tex_obj] = {obj, 1};
            auto sit = surfaces.find(obj);
            if (sit != surfaces.end()) sit->second.ref_count++;
            if (ppv) mem.write32(ppv, tex_obj);
            c.hleReturn(DD_OK, 12);
            return;
        }
        if (ppv) mem.write32(ppv, obj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dds_addref = registerComStub("IDDSurface::AddRef", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        int rc = (it != surfaces.end()) ? ++it->second.ref_count : 1;
        c.hleReturn(static_cast<uint32_t>(rc), 4);
    });
    uint32_t dds_rel = registerComStub("IDDSurface::Release", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0);
        auto it = surfaces.find(obj);
        if (it != surfaces.end()) {
            if (--it->second.ref_count <= 0) {
                if (it->second.guest_pixels) mem.free(it->second.guest_pixels);
                if (primary_surface == obj) primary_surface = 0;
                if (d3d_render_target == obj) d3d_render_target = 0;
                for (int i = 0; i < 8; ++i) {
                    if (d3d_tex_surface[i] == obj) d3d_tex_surface[i] = 0;
                }
                surfaces.erase(it);
                mem.free(obj);
                c.hleReturn(0, 4);
                return;
            }
            c.hleReturn(static_cast<uint32_t>(it->second.ref_count), 4);
            return;
        }
        c.hleReturn(0, 4);
    });
    uint32_t dds_addatt = registerComStub("IDDSurface::AddAttachedSurface", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end()) it->second.attached_back = c.arg(1);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_addovl = registerComStub("IDDSurface::AddOverlayDirtyRect", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_blt = registerComStub("IDDSurface::Blt", [this](X86Cpu& c) {
        uint32_t dst_obj = c.arg(0), lp_drc = c.arg(1), src_obj = c.arg(2), lp_src = c.arg(3), flags = c.arg(4), lp_fx = c.arg(5);
        auto dit = surfaces.find(dst_obj);
        if (dit == surfaces.end()) { c.hleReturn(DDERR_INVALIDPARAMS, 24); return; }
        DDrawSurface& dst = dit->second;
        int dx = 0, dy = 0, dw = dst.width, dh = dst.height;
        if (lp_drc) {
            dx = static_cast<int32_t>(mem.read32(lp_drc + 0));
            dy = static_cast<int32_t>(mem.read32(lp_drc + 4));
            dw = static_cast<int32_t>(mem.read32(lp_drc + 8)) - dx;
            dh = static_cast<int32_t>(mem.read32(lp_drc + 12)) - dy;
        }
        if (flags & DDBLT_COLORFILL) {
            uint32_t fill = lp_fx ? mem.read32(lp_fx + 0x50) : 0; // DDBLTFX.dwFillColor at offset 0x50
            fillSurfaceRect(dst, dx, dy, dw, dh, fill);
        } else if (src_obj) {
            auto sit = surfaces.find(src_obj);
            if (sit != surfaces.end()) {
                const DDrawSurface& src = sit->second;
                int sx = 0, sy = 0, sw = src.width, sh = src.height;
                if (lp_src) {
                    sx = static_cast<int32_t>(mem.read32(lp_src + 0));
                    sy = static_cast<int32_t>(mem.read32(lp_src + 4));
                    sw = static_cast<int32_t>(mem.read32(lp_src + 8)) - sx;
                    sh = static_cast<int32_t>(mem.read32(lp_src + 12)) - sy;
                }
                bool use_ck = false;
                uint32_t ck_lo = 0, ck_hi = 0;
                if (flags & DDBLT_KEYSRC) {
                    use_ck = src.has_src_ckey; ck_lo = src.src_ckey_low; ck_hi = src.src_ckey_high;
                } else if ((flags & DDBLT_KEYSRCOVERRIDE) && lp_fx) {
                    use_ck = true; ck_lo = mem.read32(lp_fx + 0x5C); ck_hi = mem.read32(lp_fx + 0x60);
                }
                blitSurface(dst, dx, dy, dw, dh, src, sx, sy, sw, sh, use_ck, ck_lo, ck_hi);
            }
        }
        if (dst_obj == primary_surface) {
            presentSurface(dst);
            c.yield_requested = true;
        }
        c.hleReturn(DD_OK, 24);
    });
    uint32_t dds_bltbatch = registerComStub("IDDSurface::BltBatch", [](X86Cpu& c) { c.hleReturn(DD_OK, 16); });
    uint32_t dds_bltfast = registerComStub("IDDSurface::BltFast", [this](X86Cpu& c) {
        uint32_t dst_obj = c.arg(0);
        int dx = static_cast<int32_t>(c.arg(1));
        int dy = static_cast<int32_t>(c.arg(2));
        uint32_t src_obj = c.arg(3), lp_src = c.arg(4), trans = c.arg(5);
        auto dit = surfaces.find(dst_obj);
        auto sit = surfaces.find(src_obj);
        if (dit != surfaces.end() && sit != surfaces.end()) {
            const DDrawSurface& src = sit->second;
            int sx = 0, sy = 0, sw = src.width, sh = src.height;
            if (lp_src) {
                sx = static_cast<int32_t>(mem.read32(lp_src + 0));
                sy = static_cast<int32_t>(mem.read32(lp_src + 4));
                sw = static_cast<int32_t>(mem.read32(lp_src + 8)) - sx;
                sh = static_cast<int32_t>(mem.read32(lp_src + 12)) - sy;
            }
            bool use_ck = ((trans & DDBLTFAST_SRCCOLORKEY) != 0) && src.has_src_ckey;
            blitSurface(dit->second, dx, dy, sw, sh, src, sx, sy, sw, sh, use_ck, src.src_ckey_low, src.src_ckey_high);
            if (dst_obj == primary_surface) {
                presentSurface(dit->second);
            }
        }
        c.hleReturn(DD_OK, 24);
    });
    uint32_t dds_delatt = registerComStub("IDDSurface::DeleteAttachedSurface", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_enumatt = registerComStub("IDDSurface::EnumAttachedSurfaces", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_enumovl = registerComStub("IDDSurface::EnumOverlayZOrders", [](X86Cpu& c) { c.hleReturn(DD_OK, 16); });
    uint32_t dds_flip = registerComStub("IDDSurface::Flip", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0);
        auto pit = surfaces.find(obj);
        if (pit != surfaces.end() && pit->second.attached_back) {
            auto bit = surfaces.find(pit->second.attached_back);
            if (bit != surfaces.end()) {
                std::swap(pit->second.guest_pixels, bit->second.guest_pixels);
                presentSurface(pit->second);
                c.yield_requested = true;
            }
        } else if (pit != surfaces.end()) {
            presentSurface(pit->second);
            c.yield_requested = true;
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dds_getatt = registerComStub("IDDSurface::GetAttachedSurface", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), lplp = c.arg(2);
        auto it = surfaces.find(obj);
        if (it != surfaces.end() && it->second.attached_back) {
            if (lplp) mem.write32(lplp, it->second.attached_back);
            surfaces[it->second.attached_back].ref_count++;
            c.hleReturn(DD_OK, 12);
        } else {
            if (lplp) mem.write32(lplp, 0);
            c.hleReturn(DDERR_NOTFOUND, 12);
        }
    });
    uint32_t dds_getbltst = registerComStub("IDDSurface::GetBltStatus", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_getcaps = registerComStub("IDDSurface::GetCaps", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && c.arg(1)) mem.write32(c.arg(1), it->second.caps);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_getclip = registerComStub("IDDSurface::GetClipper", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && it->second.clipper_obj && c.arg(1)) {
            mem.write32(c.arg(1), it->second.clipper_obj);
            c.hleReturn(DD_OK, 8);
        } else {
            c.hleReturn(DDERR_NOTFOUND, 8);
        }
    });
    uint32_t dds_getck = registerComStub("IDDSurface::GetColorKey", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && c.arg(2)) {
            mem.write32(c.arg(2), it->second.src_ckey_low);
            mem.write32(c.arg(2) + 4, it->second.src_ckey_high);
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dds_getdc = registerComStub("IDDSurface::GetDC", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), lphdc = c.arg(1);
        uint32_t hdc = next_handle++;
        GdiDC dc;
        dc.hdc = hdc;
        dc.ddraw_surface = obj;
        dcs[hdc] = dc;
        if (surfaces.count(obj)) surfaces[obj].linked_hdc = hdc;
        if (lphdc) mem.write32(lphdc, hdc);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_getflipst = registerComStub("IDDSurface::GetFlipStatus", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_getovlpos = registerComStub("IDDSurface::GetOverlayPosition", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_getpal = registerComStub("IDDSurface::GetPalette", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && it->second.palette_obj && c.arg(1)) {
            mem.write32(c.arg(1), it->second.palette_obj);
            c.hleReturn(DD_OK, 8);
        } else {
            c.hleReturn(DDERR_NOTFOUND, 8);
        }
    });
    uint32_t dds_getpf = registerComStub("IDDSurface::GetPixelFormat", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && c.arg(1)) {
            writePixelFormat(mem, c.arg(1), it->second.bpp, it->second.r_mask, it->second.g_mask, it->second.b_mask);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_getdesc = registerComStub("IDDSurface::GetSurfaceDesc", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end() && c.arg(1)) writeSurfaceDesc(mem, c.arg(1), it->second, false);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_init = registerComStub("IDDSurface::Initialize", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_islost = registerComStub("IDDSurface::IsLost", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dds_lock = registerComStub("IDDSurface::Lock", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), lprc = c.arg(1), lpdesc = c.arg(2);
        auto it = surfaces.find(obj);
        if (it == surfaces.end() || !lpdesc) { c.hleReturn(DDERR_INVALIDPARAMS, 20); return; }
        it->second.locked = true;
        writeSurfaceDesc(mem, lpdesc, it->second, true);
        if (lprc) {
            int x = static_cast<int32_t>(mem.read32(lprc + 0));
            int y = static_cast<int32_t>(mem.read32(lprc + 4));
            uint32_t off = static_cast<uint32_t>(y * it->second.pitch + x * (it->second.bpp / 8));
            mem.write32(lpdesc + 0x24, it->second.guest_pixels + off);
        }
        c.hleReturn(DD_OK, 20);
    });
    uint32_t dds_reldc = registerComStub("IDDSurface::ReleaseDC", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), hdc = c.arg(1);
        dcs.erase(hdc);
        auto it = surfaces.find(obj);
        if (it != surfaces.end()) {
            it->second.linked_hdc = 0;
            if (obj == primary_surface) presentSurface(it->second);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_restore = registerComStub("IDDSurface::Restore", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dds_setclip = registerComStub("IDDSurface::SetClipper", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end()) it->second.clipper_obj = c.arg(1);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_setck = registerComStub("IDDSurface::SetColorKey", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), flags = c.arg(1), lpck = c.arg(2);
        auto it = surfaces.find(obj);
        if (it != surfaces.end()) {
            if (flags & 0x08u) { // DDCKEY_SRCBLT
                if (lpck) {
                    it->second.has_src_ckey = true;
                    it->second.src_ckey_low = mem.read32(lpck);
                    it->second.src_ckey_high = mem.read32(lpck + 4);
                } else {
                    it->second.has_src_ckey = false;
                }
            } else if (flags & 0x02u) {
                if (lpck) {
                    it->second.has_dst_ckey = true;
                    it->second.dst_ckey_low = mem.read32(lpck);
                    it->second.dst_ckey_high = mem.read32(lpck + 4);
                } else {
                    it->second.has_dst_ckey = false;
                }
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dds_setovlpos = registerComStub("IDDSurface::SetOverlayPosition", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_setpal = registerComStub("IDDSurface::SetPalette", [this](X86Cpu& c) {
        auto it = surfaces.find(c.arg(0));
        if (it != surfaces.end()) {
            it->second.palette_obj = c.arg(1);
            if (c.arg(1)) active_palette = c.arg(1);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_unlock = registerComStub("IDDSurface::Unlock", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0);
        auto it = surfaces.find(obj);
        if (it != surfaces.end()) {
            it->second.locked = false;
            if (obj == primary_surface) presentSurface(it->second);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dds_updovl = registerComStub("IDDSurface::UpdateOverlay", [](X86Cpu& c) { c.hleReturn(DD_OK, 24); });
    uint32_t dds_updovld = registerComStub("IDDSurface::UpdateOverlayDisplay", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_updovlz = registerComStub("IDDSurface::UpdateOverlayZOrder", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_getdd = registerComStub("IDDSurface::GetDDInterface", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_plock = registerComStub("IDDSurface::PageLock", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_punlock = registerComStub("IDDSurface::PageUnlock", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_setdesc = registerComStub("IDDSurface::SetSurfaceDesc", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });
    uint32_t dds_setpd = registerComStub("IDDSurface::SetPrivateData", [](X86Cpu& c) { c.hleReturn(DD_OK, 20); });
    uint32_t dds_getpd = registerComStub("IDDSurface::GetPrivateData", [](X86Cpu& c) { c.hleReturn(DDERR_NOTFOUND, 16); });
    uint32_t dds_freepd = registerComStub("IDDSurface::FreePrivateData", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_getuniq = registerComStub("IDDSurface::GetUniquenessValue", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dds_chguniq = registerComStub("IDDSurface::ChangeUniquenessValue", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });

    dds_vtable_1 = allocVtable({
        dds_qi, dds_addref, dds_rel, dds_addatt, dds_addovl, dds_blt, dds_bltbatch, dds_bltfast,
        dds_delatt, dds_enumatt, dds_enumovl, dds_flip, dds_getatt, dds_getbltst, dds_getcaps, dds_getclip,
        dds_getck, dds_getdc, dds_getflipst, dds_getovlpos, dds_getpal, dds_getpf, dds_getdesc, dds_init,
        dds_islost, dds_lock, dds_reldc, dds_restore, dds_setclip, dds_setck, dds_setovlpos, dds_setpal,
        dds_unlock, dds_updovl, dds_updovld, dds_updovlz, dds_getdd, dds_plock, dds_punlock, dds_setdesc,
        dds_setpd, dds_getpd, dds_freepd, dds_getuniq, dds_chguniq
    });
    dds_vtable_4 = dds_vtable_1;
    dds_vtable_7 = dds_vtable_1;

    // =========================================================================
    // IDirectDraw / 2 / 4 / 7 vtables
    // =========================================================================
    uint32_t dd_qi = registerComStub("IDDraw::QueryInterface", [this](X86Cpu& c) {
        uint32_t riid = c.arg(1), ppv = c.arg(2);
        uint32_t d1 = riid ? mem.read32(riid) : 0;
        // IID_IDirect3D3 = {BB223240-E72B-11D0-A9B4-00AA00C0993E}
        if (d1 == 0xBB223240u || d1 == 0x6AAE1EC1u || d1 == 0x3BBA0080u) {
            uint32_t obj = createComObject(d3d3_vtable, next_com_id++);
            if (ppv) mem.write32(ppv, obj);
            std::printf("[DDRAW] QueryInterface(IID_IDirect3D3 d1=0x%08X) -> 0x%08X\n", d1, obj);
            c.hleReturn(DD_OK, 12);
            return;
        }
        uint32_t vt = dd_vtable_4;
        if (d1 == 0x6C14DB80u) vt = dd_vtable_1;
        else if (d1 == 0xB3A6F3E0u) vt = dd_vtable_2;
        else if (d1 == 0x15E65EC0u) vt = dd_vtable_7;
        uint32_t nobj = createComObject(vt, next_com_id++);
        if (ppv) mem.write32(ppv, nobj);
        std::printf("[DDRAW] QueryInterface(d1=0x%08X) -> 0x%08X\n", d1, nobj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_addref = registerComStub("IDDraw::AddRef", [](X86Cpu& c) { c.hleReturn(2, 4); });
    uint32_t dd_rel = registerComStub("IDDraw::Release", [](X86Cpu& c) { c.hleReturn(0, 4); });
    uint32_t dd_compact = registerComStub("IDDraw::Compact", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dd_createclip = registerComStub("IDDraw::CreateClipper", [this](X86Cpu& c) {
        uint32_t obj = createComObject(ddc_vtable, next_com_id++);
        clippers[obj] = 0;
        if (c.arg(2)) mem.write32(c.arg(2), obj);
        c.hleReturn(DD_OK, 16);
    });
    uint32_t dd_createpal = registerComStub("IDDraw::CreatePalette", [this](X86Cpu& c) {
        uint32_t lpTable = c.arg(2), lplpPal = c.arg(3);
        uint32_t obj = createComObject(ddp_vtable, next_com_id++);
        DDrawPalette p;
        p.com_obj = obj;
        if (lpTable) {
            for (int i = 0; i < 256; ++i) {
                uint32_t pe = mem.read32(lpTable + static_cast<uint32_t>(i * 4));
                p.raw_pe[i] = pe;
                uint32_t r = pe & 0xFF, g = (pe >> 8) & 0xFF, b = (pe >> 16) & 0xFF;
                p.entries[i] = 0xFF000000u | (r << 16) | (g << 8) | b;
            }
        }
        palettes[obj] = p;
        active_palette = obj;
        if (lplpPal) mem.write32(lplpPal, obj);
        c.hleReturn(DD_OK, 20);
    });
    uint32_t dd_createsurf = registerComStub("IDDraw::CreateSurface", [this, makeSurface](X86Cpu& c) {
        uint32_t lpdesc = c.arg(1), lplp = c.arg(2);
        if (!lpdesc || !lplp) { c.hleReturn(DDERR_INVALIDPARAMS, 16); return; }
        uint32_t flags = mem.read32(lpdesc + 0x04);
        int h = (flags & DDSD_HEIGHT) ? static_cast<int>(mem.read32(lpdesc + 0x08)) : display_height;
        int w = (flags & DDSD_WIDTH)  ? static_cast<int>(mem.read32(lpdesc + 0x0C)) : display_width;
        uint32_t bbc = (flags & DDSD_BACKBUFFERCOUNT) ? mem.read32(lpdesc + 0x14) : 0;
        uint32_t caps = (flags & DDSD_CAPS) ? mem.read32(lpdesc + 0x68) : 0;
        int bpp = display_bpp;
        if (flags & DDSD_PIXELFORMAT) {
            uint32_t pf_bpp = mem.read32(lpdesc + 0x48 + 12);
            if (pf_bpp == 8 || pf_bpp == 16 || pf_bpp == 24 || pf_bpp == 32) bpp = static_cast<int>(pf_bpp);
        }

        uint32_t surf_obj = makeSurface(w, h, bpp, caps, dds_vtable_4);
        if (caps & DDSCAPS_PRIMARYSURFACE) {
            primary_surface = surf_obj;
            if ((caps & DDSCAPS_COMPLEX) && (caps & DDSCAPS_FLIP) && bbc > 0) {
                uint32_t back = makeSurface(w, h, bpp, DDSCAPS_BACKBUFFER, dds_vtable_4);
                surfaces[surf_obj].attached_back = back;
            }
        }
        mem.write32(lplp, surf_obj);
        std::printf("[DDRAW] CreateSurface(%dx%d %dbpp caps=0x%X bbc=%u) -> 0x%08X\n",
                    w, h, bpp, caps, bbc, surf_obj);
        c.hleReturn(DD_OK, 16);
    });
    uint32_t dd_dupsurf = registerComStub("IDDraw::DuplicateSurface", [](X86Cpu& c) { c.hleReturn(DDERR_INVALIDPARAMS, 12); });
    uint32_t dd_enummodes = registerComStub("IDDraw::EnumDisplayModes", [this](X86Cpu& c) {
        uint32_t ctx = c.arg(3), cb = c.arg(4);
        if (cb) {
            uint32_t desc = mem.alloc(124, 16, true);
            const struct { int w, h, bpp; } modes[] = {
                {800, 600, 16}, {800, 600, 8}, {800, 600, 32}, {640, 480, 16}, {640, 480, 8}
            };
            for (const auto& m : modes) {
                mem.zeroBytes(desc, 124);
                mem.write32(desc + 0, 124);
                mem.write32(desc + 4, DDSD_WIDTH | DDSD_HEIGHT | DDSD_PIXELFORMAT);
                mem.write32(desc + 8, static_cast<uint32_t>(m.h));
                mem.write32(desc + 12, static_cast<uint32_t>(m.w));
                mem.write32(desc + 16, static_cast<uint32_t>(m.w * (m.bpp / 8)));
                writePixelFormat(mem, desc + 0x48, m.bpp, 0xF800, 0x07E0, 0x001F);
                uint32_t r = c.callGuestStdcall(cb, {desc, ctx});
                if (r == 0) break; // DDENUMRET_CANCEL
            }
            mem.free(desc);
        }
        c.hleReturn(DD_OK, 20);
    });
    uint32_t dd_enumsurf = registerComStub("IDDraw::EnumSurfaces", [](X86Cpu& c) { c.hleReturn(DD_OK, 20); });
    uint32_t dd_flipgdi = registerComStub("IDDraw::FlipToGDISurface", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dd_getcaps = registerComStub("IDDraw::GetCaps", [this](X86Cpu& c) {
        auto fillCaps = [&](uint32_t ptr) {
            if (!ptr) return;
            uint32_t sz = mem.read32(ptr);
            if (sz > 4 && sz <= 512) mem.zeroBytes(ptr + 4, sz - 4);
            mem.write32(ptr + 4, 0x00000040u | 0x00000800u | 0x00004000u); // BLT | COLORKEY | PALETTE
            mem.write32(ptr + 8, 0x00000001u);
            mem.write32(ptr + 12, 0x00000010u); // DDCKEYCAPS_SRCBLT
            mem.write32(ptr + 28, 16 * 1024 * 1024); // dwVidMemTotal = 16MB
            mem.write32(ptr + 32, 16 * 1024 * 1024); // dwVidMemFree = 16MB
        };
        fillCaps(c.arg(1));
        fillCaps(c.arg(2));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_getmode = registerComStub("IDDraw::GetDisplayMode", [this](X86Cpu& c) {
        uint32_t lpdesc = c.arg(1);
        if (lpdesc) {
            DDrawSurface tmp;
            tmp.width = display_width; tmp.height = display_height; tmp.bpp = display_bpp;
            tmp.pitch = display_width * (display_bpp / 8);
            tmp.r_mask = 0xF800; tmp.g_mask = 0x07E0; tmp.b_mask = 0x001F;
            writeSurfaceDesc(mem, lpdesc, tmp, false);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dd_get4cc = registerComStub("IDDraw::GetFourCCCodes", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 0);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_getgdi = registerComStub("IDDraw::GetGDISurface", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), primary_surface);
        c.hleReturn(primary_surface ? DD_OK : DDERR_NOTFOUND, 8);
    });
    uint32_t dd_getfreq = registerComStub("IDDraw::GetMonitorFrequency", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 60);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dd_getscan = registerComStub("IDDraw::GetScanLine", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 0);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dd_getvb = registerComStub("IDDraw::GetVerticalBlankStatus", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 1);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t dd_init = registerComStub("IDDraw::Initialize", [](X86Cpu& c) { c.hleReturn(DD_OK, 8); });
    uint32_t dd_restmode = registerComStub("IDDraw::RestoreDisplayMode", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dd_setcoop = registerComStub("IDDraw::SetCooperativeLevel", [](X86Cpu& c) {
        std::printf("[DDRAW] SetCooperativeLevel(hwnd=0x%X, flags=0x%X)\n", c.arg(1), c.arg(2));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_setmode1 = registerComStub("IDDraw1::SetDisplayMode", [this](X86Cpu& c) {
        display_width = static_cast<int>(c.arg(1));
        display_height = static_cast<int>(c.arg(2));
        display_bpp = static_cast<int>(c.arg(3));
        std::printf("[DDRAW] SetDisplayMode(v1: %dx%d %dbpp)\n", display_width, display_height, display_bpp);
        c.hleReturn(DD_OK, 16);
    });
    uint32_t dd_setmode2 = registerComStub("IDDraw2+::SetDisplayMode", [this](X86Cpu& c) {
        display_width = static_cast<int>(c.arg(1));
        display_height = static_cast<int>(c.arg(2));
        display_bpp = static_cast<int>(c.arg(3));
        std::printf("[DDRAW] SetDisplayMode(v2+: %dx%d %dbpp)\n", display_width, display_height, display_bpp);
        c.hleReturn(DD_OK, 24);
    });
    uint32_t dd_waitvb = registerComStub("IDDraw::WaitForVerticalBlank", [](X86Cpu& c) {
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_getvidmem = registerComStub("IDDraw2::GetAvailableVidMem", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), 16 * 1024 * 1024);
        if (c.arg(3)) mem.write32(c.arg(3), 16 * 1024 * 1024);
        c.hleReturn(DD_OK, 16);
    });
    uint32_t dd_getsurfdc = registerComStub("IDDraw4::GetSurfaceFromDC", [](X86Cpu& c) { c.hleReturn(DDERR_NOTFOUND, 12); });
    uint32_t dd_restall = registerComStub("IDDraw4::RestoreAllSurfaces", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dd_testcoop = registerComStub("IDDraw4::TestCooperativeLevel", [](X86Cpu& c) { c.hleReturn(DD_OK, 4); });
    uint32_t dd_getdevid = registerComStub("IDDraw4::GetDeviceIdentifier", [this](X86Cpu& c) {
        uint32_t p = c.arg(1);
        if (p) {
            mem.zeroBytes(p, 1072);
            mem.writeCString(p + 0, "dk4hle.dll", 512);
            mem.writeCString(p + 512, "DK4 HLE 2D Display Driver", 512);
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t dd_startmt = registerComStub("IDDraw7::StartModeTest", [](X86Cpu& c) { c.hleReturn(DD_OK, 16); });
    uint32_t dd_evalm = registerComStub("IDDraw7::EvaluateMode", [](X86Cpu& c) { c.hleReturn(DD_OK, 12); });

    dd_vtable_1 = allocVtable({
        dd_qi, dd_addref, dd_rel, dd_compact, dd_createclip, dd_createpal, dd_createsurf, dd_dupsurf,
        dd_enummodes, dd_enumsurf, dd_flipgdi, dd_getcaps, dd_getmode, dd_get4cc, dd_getgdi, dd_getfreq,
        dd_getscan, dd_getvb, dd_init, dd_restmode, dd_setcoop, dd_setmode1, dd_waitvb
    });
    dd_vtable_2 = allocVtable({
        dd_qi, dd_addref, dd_rel, dd_compact, dd_createclip, dd_createpal, dd_createsurf, dd_dupsurf,
        dd_enummodes, dd_enumsurf, dd_flipgdi, dd_getcaps, dd_getmode, dd_get4cc, dd_getgdi, dd_getfreq,
        dd_getscan, dd_getvb, dd_init, dd_restmode, dd_setcoop, dd_setmode2, dd_waitvb, dd_getvidmem,
        dd_getsurfdc, dd_restall, dd_testcoop, dd_getdevid, dd_startmt, dd_evalm
    });
    dd_vtable_4 = dd_vtable_2;
    dd_vtable_7 = dd_vtable_2;

    // =========================================================================
    // IDirect3DTexture2, IDirect3DViewport3, IDirect3DDevice3, IDirect3D3 HLE
    // =========================================================================
    auto d3dOk = [&](const char* name, uint32_t arg_bytes) {
        return registerComStub(name, [arg_bytes](X86Cpu& c) { c.hleReturn(DD_OK, arg_bytes); });
    };

    // --- IDirect3DTexture2 vtable (6 slots) ---
    uint32_t d3dtex_qi = registerComStub("ID3DTex2::QI", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3dtex_addref = registerComStub("ID3DTex2::AddRef", [this](X86Cpu& c) {
        auto it = d3d_textures.find(c.arg(0));
        int rc = (it != d3d_textures.end()) ? ++it->second.ref_count : 1;
        c.hleReturn(static_cast<uint32_t>(rc), 4);
    });
    uint32_t d3dtex_rel = registerComStub("ID3DTex2::Release", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0);
        auto it = d3d_textures.find(obj);
        if (it != d3d_textures.end()) {
            if (--it->second.ref_count <= 0) {
                uint32_t surf_obj = it->second.surface_obj;
                d3d_textures.erase(it);
                mem.free(obj);
                auto sit = surfaces.find(surf_obj);
                if (sit != surfaces.end() && --sit->second.ref_count <= 0) {
                    if (sit->second.guest_pixels) mem.free(sit->second.guest_pixels);
                    if (primary_surface == surf_obj) primary_surface = 0;
                    if (d3d_render_target == surf_obj) d3d_render_target = 0;
                    for (int i = 0; i < 8; ++i) {
                        if (d3d_tex_surface[i] == surf_obj) d3d_tex_surface[i] = 0;
                    }
                    surfaces.erase(sit);
                    mem.free(surf_obj);
                }
                c.hleReturn(0, 4);
                return;
            }
            c.hleReturn(static_cast<uint32_t>(it->second.ref_count), 4);
            return;
        }
        c.hleReturn(0, 4);
    });
    uint32_t d3dtex_gethandle = registerComStub("ID3DTex2::GetHandle", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3dtex_load = registerComStub("ID3DTex2::Load", [this](X86Cpu& c) {
        uint32_t dst_t = c.arg(0), src_t = c.arg(1);
        auto dit = d3d_textures.find(dst_t);
        auto sit = d3d_textures.find(src_t);
        if (dit != d3d_textures.end() && sit != d3d_textures.end()) {
            auto ds = surfaces.find(dit->second.surface_obj);
            auto ss = surfaces.find(sit->second.surface_obj);
            if (ds != surfaces.end() && ss != surfaces.end()) {
                blitSurface(ds->second, 0, 0, ds->second.width, ds->second.height,
                            ss->second, 0, 0, ss->second.width, ss->second.height, false, 0, 0);
                ds->second.palette_obj = ss->second.palette_obj;
                ds->second.has_src_ckey = ss->second.has_src_ckey;
                ds->second.src_ckey_low = ss->second.src_ckey_low;
                ds->second.src_ckey_high = ss->second.src_ckey_high;
            }
        }
        c.hleReturn(DD_OK, 8);
    });
    d3dtex2_vtable = allocVtable({
        d3dtex_qi, d3dtex_addref, d3dtex_rel, d3dtex_gethandle,
        d3dOk("ID3DTex2::PaletteChanged", 12), d3dtex_load
    });

    // --- IDirect3DViewport3 vtable (21 slots) ---
    uint32_t d3dvp_setvp = registerComStub("ID3DVP3::SetVP", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), ptr = c.arg(1);
        if (ptr) {
            D3DViewportState vp;
            vp.x = mem.read32(ptr + 0x04);
            vp.y = mem.read32(ptr + 0x08);
            vp.w = mem.read32(ptr + 0x0C);
            vp.h = mem.read32(ptr + 0x10);
            float max_x = readF32(mem, ptr + 0x1C);
            float max_y = readF32(mem, ptr + 0x20);
            if (max_x <= 0.0f) max_x = 1.0f;
            if (max_y <= 0.0f) max_y = 1.0f;
            vp.clip_x = -max_x; vp.clip_y = max_y;
            vp.clip_w = 2.0f * max_x; vp.clip_h = 2.0f * max_y;
            vp.min_z = readF32(mem, ptr + 0x24);
            vp.max_z = readF32(mem, ptr + 0x28);
            d3d_viewports[obj] = vp;
            if (!d3d_cur_viewport) d3d_cur_viewport = obj;
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3dvp_getvp = registerComStub("ID3DVP3::GetVP", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), ptr = c.arg(1);
        if (ptr) {
            const D3DViewportState& vp = d3d_viewports[obj];
            mem.write32(ptr + 0x04, vp.x);
            mem.write32(ptr + 0x08, vp.y);
            mem.write32(ptr + 0x0C, vp.w);
            mem.write32(ptr + 0x10, vp.h);
            writeF32(mem, ptr + 0x14, vp.w * 0.5f);
            writeF32(mem, ptr + 0x18, vp.h * 0.5f);
            writeF32(mem, ptr + 0x1C, vp.clip_w * 0.5f);
            writeF32(mem, ptr + 0x20, vp.clip_h * 0.5f);
            writeF32(mem, ptr + 0x24, vp.min_z);
            writeF32(mem, ptr + 0x28, vp.max_z);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3dvp_setvp2 = registerComStub("ID3DVP3::SetVP2", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), ptr = c.arg(1);
        if (ptr) {
            D3DViewportState vp;
            vp.x = mem.read32(ptr + 0x04);
            vp.y = mem.read32(ptr + 0x08);
            vp.w = mem.read32(ptr + 0x0C);
            vp.h = mem.read32(ptr + 0x10);
            vp.clip_x = readF32(mem, ptr + 0x14);
            vp.clip_y = readF32(mem, ptr + 0x18);
            vp.clip_w = readF32(mem, ptr + 0x1C);
            vp.clip_h = readF32(mem, ptr + 0x20);
            vp.min_z  = readF32(mem, ptr + 0x24);
            vp.max_z  = readF32(mem, ptr + 0x28);
            d3d_viewports[obj] = vp;
            if (!d3d_cur_viewport) d3d_cur_viewport = obj;
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3dvp_getvp2 = registerComStub("ID3DVP3::GetVP2", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0), ptr = c.arg(1);
        if (ptr) {
            const D3DViewportState& vp = d3d_viewports[obj];
            mem.write32(ptr + 0x04, vp.x);
            mem.write32(ptr + 0x08, vp.y);
            mem.write32(ptr + 0x0C, vp.w);
            mem.write32(ptr + 0x10, vp.h);
            writeF32(mem, ptr + 0x14, vp.clip_x);
            writeF32(mem, ptr + 0x18, vp.clip_y);
            writeF32(mem, ptr + 0x1C, vp.clip_w);
            writeF32(mem, ptr + 0x20, vp.clip_h);
            writeF32(mem, ptr + 0x24, vp.min_z);
            writeF32(mem, ptr + 0x28, vp.max_z);
        }
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3dvp_transform = registerComStub("ID3DVP3::Transform", [this](X86Cpu& c) {
        uint32_t obj = c.arg(0);
        uint32_t count = c.arg(1);
        uint32_t lpData = c.arg(2);
        uint32_t flags = c.arg(3);
        uint32_t lpOffScreen = c.arg(4);
        if (!lpData || count == 0) {
            if (lpOffScreen) mem.write32(lpOffScreen, 0);
            c.hleReturn(DD_OK, 20);
            return;
        }
        uint32_t lpIn      = mem.read32(lpData + 0x04);
        uint32_t dwInSize  = mem.read32(lpData + 0x08);
        uint32_t lpOut     = mem.read32(lpData + 0x0C);
        uint32_t dwOutSize = mem.read32(lpData + 0x10);
        uint32_t lpHOut    = mem.read32(lpData + 0x14);

        float wv[16], m[16];
        matMul4x4(d3d_mat_world, d3d_mat_view, wv);
        matMul4x4(wv, d3d_mat_proj, m);

        D3DViewportState vp;
        auto vpit = d3d_viewports.find(obj);
        if (vpit != d3d_viewports.end()) vp = vpit->second;

        float scale_x = (vp.clip_w != 0.0f) ? (static_cast<float>(vp.w) / vp.clip_w) : (static_cast<float>(vp.w) * 0.5f);
        float scale_y = (vp.clip_h != 0.0f) ? (static_cast<float>(vp.h) / vp.clip_h) : (static_cast<float>(vp.h) * 0.5f);
        float z_range = vp.max_z - vp.min_z;
        if (z_range == 0.0f) z_range = 1.0f;

        bool clipped = (flags & 1u) != 0; // D3DTRANSFORM_CLIPPED
        uint32_t clip_union = 0;
        uint32_t clip_inter = 0xFFFFFFFFu;
        uint32_t extra_bytes = (dwInSize > 16 && dwOutSize > 16) ? std::min(dwInSize, dwOutSize) - 16 : 0;

        for (uint32_t i = 0; i < count; ++i) {
            uint32_t in_p  = lpIn  + i * dwInSize;
            uint32_t out_p = lpOut + i * dwOutSize;
            float x = readF32(mem, in_p + 0);
            float y = readF32(mem, in_p + 4);
            float z = readF32(mem, in_p + 8);

            float cx = x * m[0] + y * m[4] + z * m[8]  + m[12];
            float cy = x * m[1] + y * m[5] + z * m[9]  + m[13];
            float cz = x * m[2] + y * m[6] + z * m[10] + m[14];
            float cw = x * m[3] + y * m[7] + z * m[11] + m[15];

            uint32_t cf = 0;
            if (clipped) {
                float lx = vp.clip_x * cw;
                float rx = (vp.clip_x + vp.clip_w) * cw;
                float ty = vp.clip_y * cw;
                float by = (vp.clip_y - vp.clip_h) * cw;
                if (cx < lx) cf |= 0x01u; // D3DCLIP_LEFT
                if (cx > rx) cf |= 0x02u; // D3DCLIP_RIGHT
                if (cy > ty) cf |= 0x04u; // D3DCLIP_TOP
                if (cy < by) cf |= 0x08u; // D3DCLIP_BOTTOM
                if (cz < vp.min_z * cw) cf |= 0x10u; // D3DCLIP_FRONT
                if (cz > vp.max_z * cw) cf |= 0x20u; // D3DCLIP_BACK
                clip_union |= cf;
                clip_inter &= cf;
                if (lpHOut) {
                    uint32_t hp = lpHOut + i * 16;
                    mem.write32(hp + 0, cf);
                    writeF32(mem, hp + 4, cx);
                    writeF32(mem, hp + 8, cy);
                    writeF32(mem, hp + 12, cz);
                }
            }

            float rhw = (std::fabs(cw) > 1e-12f) ? (1.0f / cw) : 1.0f;
            float nx = cx * rhw;
            float ny = cy * rhw;
            float nz = cz * rhw;
            float sx = static_cast<float>(vp.x) + (nx - vp.clip_x) * scale_x;
            float sy = static_cast<float>(vp.y) + (vp.clip_y - ny) * scale_y;
            float sz = (nz - vp.min_z) / z_range;

            writeF32(mem, out_p + 0, sx);
            writeF32(mem, out_p + 4, sy);
            writeF32(mem, out_p + 8, sz);
            writeF32(mem, out_p + 12, rhw);

            if (extra_bytes > 0) {
                const uint8_t* sp = mem.ptr(in_p + 16, extra_bytes);
                uint8_t* dp = mem.ptr(out_p + 16, extra_bytes);
                if (sp && dp) std::memcpy(dp, sp, extra_bytes);
            }
        }
        if (clipped) {
            mem.write32(lpData + 0x1C, clip_inter);
            mem.write32(lpData + 0x20, clip_union);
            if (lpOffScreen) mem.write32(lpOffScreen, clip_inter);
        } else {
            if (lpOffScreen) mem.write32(lpOffScreen, 0);
        }
        c.hleReturn(DD_OK, 20);
    });
    uint32_t d3dvp_clear2 = registerComStub("ID3DVP3::Clear2", [this](X86Cpu& c) {
        uint32_t count = c.arg(1), lpRects = c.arg(2), flags = c.arg(3), color = c.arg(4);
        if ((flags & 1u) && lpRects && count > 0) { // D3DCLEAR_TARGET
            uint32_t rt = d3d_render_target;
            if (!rt && primary_surface) {
                auto pit = surfaces.find(primary_surface);
                if (pit != surfaces.end()) rt = pit->second.attached_back ? pit->second.attached_back : primary_surface;
            }
            auto dit = surfaces.find(rt);
            if (dit != surfaces.end()) {
                uint32_t px = argbToPixel(dit->second, color);
                for (uint32_t i = 0; i < count; ++i) {
                    int x1 = static_cast<int32_t>(mem.read32(lpRects + i * 16 + 0));
                    int y1 = static_cast<int32_t>(mem.read32(lpRects + i * 16 + 4));
                    int x2 = static_cast<int32_t>(mem.read32(lpRects + i * 16 + 8));
                    int y2 = static_cast<int32_t>(mem.read32(lpRects + i * 16 + 12));
                    fillSurfaceRect(dit->second, x1, y1, x2 - x1, y2 - y1, px);
                }
            }
        }
        c.hleReturn(DD_OK, 28);
    });
    d3dvp3_vtable = allocVtable({
        d3dOk("ID3DVP3::QI", 12), d3dOk("ID3DVP3::AddRef", 4), d3dOk("ID3DVP3::Rel", 4),
        d3dOk("ID3DVP3::Init", 8), d3dvp_getvp, d3dvp_setvp,
        d3dvp_transform, d3dOk("ID3DVP3::LightElem", 12),
        d3dOk("ID3DVP3::SetBg", 8), d3dOk("ID3DVP3::GetBg", 12),
        d3dOk("ID3DVP3::SetBgD", 8), d3dOk("ID3DVP3::GetBgD", 12), d3dOk("ID3DVP3::Clear", 16),
        d3dOk("ID3DVP3::AddLight", 8), d3dOk("ID3DVP3::DelLight", 8), d3dOk("ID3DVP3::NextLight", 16),
        d3dvp_getvp2, d3dvp_setvp2,
        d3dOk("ID3DVP3::SetBgD2", 8), d3dOk("ID3DVP3::GetBgD2", 12), d3dvp_clear2
    });

    // --- IDirect3DDevice3 vtable (41 slots) ---
    auto drawD3DPrimitives = [this](uint32_t prim_type, uint32_t fvf, uint32_t lpVerts, uint32_t vert_count,
                                    uint32_t lpIndices, uint32_t idx_count) {
        if (!lpVerts || vert_count < 3) return;
        uint32_t rt = d3d_render_target;
        if (!rt && primary_surface) {
            auto pit = surfaces.find(primary_surface);
            if (pit != surfaces.end()) rt = pit->second.attached_back ? pit->second.attached_back : primary_surface;
        }
        auto dit = surfaces.find(rt);
        if (dit == surfaces.end() || !dit->second.guest_pixels) return;
        DDrawSurface& dst = dit->second;
        uint8_t* dbase = mem.ptr(dst.guest_pixels, dst.pixel_buf_size);
        if (!dbase) return;

        // Determine clip rect from current viewport
        int clip_x0 = 0, clip_y0 = 0, clip_x1 = dst.width, clip_y1 = dst.height;
        auto vpit = d3d_viewports.find(d3d_cur_viewport);
        if (vpit != d3d_viewports.end() && vpit->second.w > 0 && vpit->second.h > 0) {
            clip_x0 = std::max(0, static_cast<int>(vpit->second.x));
            clip_y0 = std::max(0, static_cast<int>(vpit->second.y));
            clip_x1 = std::min(dst.width, static_cast<int>(vpit->second.x + vpit->second.w));
            clip_y1 = std::min(dst.height, static_cast<int>(vpit->second.y + vpit->second.h));
        }
        if (clip_x0 >= clip_x1 || clip_y0 >= clip_y1) return;

        // Compute FVF stride & offsets
        uint32_t pos_mask = fvf & 0x0Eu;
        bool is_tl = (pos_mask == 0x04u); // D3DFVF_XYZRHW
        uint32_t off = is_tl ? 16u : 12u;
        if (fvf & 0x10u) off += 12u; // NORMAL
        int off_diffuse = -1;
        if (fvf & 0x40u) { off_diffuse = static_cast<int>(off); off += 4u; }
        if (fvf & 0x80u) off += 4u; // SPECULAR
        uint32_t tex_cnt = (fvf >> 8) & 0x0Fu;
        int off_uv = (tex_cnt > 0) ? static_cast<int>(off) : -1;
        uint32_t stride = off + tex_cnt * 8u;
        if (stride < 12) return;

        // If untransformed (XYZ), build combined WVP matrix + viewport
        float wvp[16] = {};
        D3DViewportState vp;
        float vp_sx = 1.0f, vp_sy = 1.0f;
        if (!is_tl) {
            float wv[16];
            matMul4x4(d3d_mat_world, d3d_mat_view, wv);
            matMul4x4(wv, d3d_mat_proj, wvp);
            if (vpit != d3d_viewports.end()) vp = vpit->second;
            vp_sx = (vp.clip_w != 0.0f) ? (static_cast<float>(vp.w) / vp.clip_w) : (static_cast<float>(vp.w) * 0.5f);
            vp_sy = (vp.clip_h != 0.0f) ? (static_cast<float>(vp.h) / vp.clip_h) : (static_cast<float>(vp.h) * 0.5f);
        }

        auto loadVert = [&](uint32_t vi) -> TLVert {
            uint32_t p = lpVerts + vi * stride;
            TLVert v{};
            if (is_tl) {
                v.sx = readF32(mem, p + 0);
                v.sy = readF32(mem, p + 4);
                v.sz = readF32(mem, p + 8);
                v.rhw = readF32(mem, p + 12);
            } else {
                float x = readF32(mem, p + 0), y = readF32(mem, p + 4), z = readF32(mem, p + 8);
                float cx = x * wvp[0] + y * wvp[4] + z * wvp[8]  + wvp[12];
                float cy = x * wvp[1] + y * wvp[5] + z * wvp[9]  + wvp[13];
                float cz = x * wvp[2] + y * wvp[6] + z * wvp[10] + wvp[14];
                float cw = x * wvp[3] + y * wvp[7] + z * wvp[11] + wvp[15];
                v.rhw = (std::fabs(cw) > 1e-12f) ? (1.0f / cw) : 1.0f;
                v.sx = static_cast<float>(vp.x) + (cx * v.rhw - vp.clip_x) * vp_sx;
                v.sy = static_cast<float>(vp.y) + (vp.clip_y - cy * v.rhw) * vp_sy;
                v.sz = cz * v.rhw;
            }
            v.color = (off_diffuse >= 0) ? mem.read32(p + static_cast<uint32_t>(off_diffuse)) : 0xFFFFFFFFu;
            if (off_uv >= 0) {
                v.tu = readF32(mem, p + static_cast<uint32_t>(off_uv));
                v.tv = readF32(mem, p + static_cast<uint32_t>(off_uv) + 4);
            }
            return v;
        };

        // Lookup active texture (stage 0)
        const DDrawSurface* tex = nullptr;
        const uint8_t* tbase = nullptr;
        const uint32_t* tpal = nullptr;
        if (d3d_tex_surface[0] && off_uv >= 0) {
            auto tit = surfaces.find(d3d_tex_surface[0]);
            if (tit != surfaces.end() && tit->second.guest_pixels) {
                tex = &tit->second;
                tbase = mem.ptr(tex->guest_pixels, tex->pixel_buf_size);
                if (tex->bpp == 8) {
                    uint32_t pid = tex->palette_obj ? tex->palette_obj : active_palette;
                    auto pit = palettes.find(pid);
                    if (pit != palettes.end()) tpal = pit->second.entries;
                }
            }
        }
        bool use_ckey = d3d_colorkey_enable && tex && tex->has_src_ckey;
        uint32_t ckey_lo = tex ? tex->src_ckey_low : 0;
        uint32_t ckey_hi = tex ? tex->src_ckey_high : 0;
        bool dst_is_555 = (dst.bpp == 16 && dst.g_mask == 0x03E0u);

        auto rasterTri = [&](const TLVert& a, const TLVert& b, const TLVert& c_v) {
            float area = (b.sx - a.sx) * (c_v.sy - a.sy) - (c_v.sx - a.sx) * (b.sy - a.sy);
            if (std::fabs(area) < 1e-4f) return;
            float inv_area = 1.0f / area;

            int min_x = std::max(clip_x0, static_cast<int>(std::floor(std::min({a.sx, b.sx, c_v.sx}))));
            int max_x = std::min(clip_x1 - 1, static_cast<int>(std::ceil(std::max({a.sx, b.sx, c_v.sx}))));
            int min_y = std::max(clip_y0, static_cast<int>(std::floor(std::min({a.sy, b.sy, c_v.sy}))));
            int max_y = std::min(clip_y1 - 1, static_cast<int>(std::ceil(std::max({a.sy, b.sy, c_v.sy}))));
            if (min_x > max_x || min_y > max_y) return;

            bool persp = (a.rhw > 1e-6f && b.rhw > 1e-6f && c_v.rhw > 1e-6f);
            float u0 = persp ? a.tu * a.rhw : a.tu, v0 = persp ? a.tv * a.rhw : a.tv;
            float u1 = persp ? b.tu * b.rhw : b.tu, v1 = persp ? b.tv * b.rhw : b.tv;
            float u2 = persp ? c_v.tu * c_v.rhw : c_v.tu, v2 = persp ? c_v.tv * c_v.rhw : c_v.tv;

            bool flat_white = ((a.color & 0x00FFFFFFu) == 0x00FFFFFFu &&
                               (b.color & 0x00FFFFFFu) == 0x00FFFFFFu &&
                               (c_v.color & 0x00FFFFFFu) == 0x00FFFFFFu);
            uint32_t vc_a = (a.color >> 24) & 0xFFu;
            uint32_t vc_r = (a.color >> 16) & 0xFFu;
            uint32_t vc_g = (a.color >> 8) & 0xFFu;
            uint32_t vc_b = a.color & 0xFFu;

            for (int y = min_y; y <= max_y; ++y) {
                float py = static_cast<float>(y) + 0.5f;
                uint8_t* drow = dbase + y * dst.pitch;
                for (int x = min_x; x <= max_x; ++x) {
                    float px = static_cast<float>(x) + 0.5f;
                    float w0 = ((b.sx - px) * (c_v.sy - py) - (c_v.sx - px) * (b.sy - py)) * inv_area;
                    if (w0 < -1e-4f) continue;
                    float w1 = ((c_v.sx - px) * (a.sy - py) - (a.sx - px) * (c_v.sy - py)) * inv_area;
                    if (w1 < -1e-4f) continue;
                    float w2 = 1.0f - w0 - w1;
                    if (w2 < -1e-4f) continue;

                    uint32_t argb = a.color;
                    if (tex && tbase) {
                        float u, v;
                        if (persp) {
                            float q = w0 * a.rhw + w1 * b.rhw + w2 * c_v.rhw;
                            float inv_q = (q > 1e-12f) ? (1.0f / q) : 1.0f;
                            u = (w0 * u0 + w1 * u1 + w2 * u2) * inv_q;
                            v = (w0 * v0 + w1 * v1 + w2 * v2) * inv_q;
                        } else {
                            u = w0 * u0 + w1 * u1 + w2 * u2;
                            v = w0 * v0 + w1 * v1 + w2 * v2;
                        }
                        int tx = std::clamp(static_cast<int>(std::floor(u * static_cast<float>(tex->width))), 0, tex->width - 1);
                        int ty = std::clamp(static_cast<int>(std::floor(v * static_cast<float>(tex->height))), 0, tex->height - 1);
                        uint32_t raw = 0;
                        const uint8_t* trow = tbase + ty * tex->pitch;
                        if (tex->bpp == 8) raw = trow[tx];
                        else if (tex->bpp == 16) raw = reinterpret_cast<const uint16_t*>(trow)[tx];
                        else raw = reinterpret_cast<const uint32_t*>(trow)[tx];

                        if (use_ckey && raw >= ckey_lo && raw <= ckey_hi) continue;

                        if (tex->bpp == 8) {
                            argb = tpal ? tpal[raw & 0xFFu] : (0xFF000000u | (raw << 16) | (raw << 8) | raw);
                        } else {
                            argb = pixelToArgb(*tex, raw);
                        }
                        if (!flat_white) {
                            uint32_t tr = ((argb >> 16) & 0xFFu) * vc_r / 255u;
                            uint32_t tg = ((argb >> 8) & 0xFFu) * vc_g / 255u;
                            uint32_t tb = (argb & 0xFFu) * vc_b / 255u;
                            argb = (vc_a << 24) | (tr << 16) | (tg << 8) | tb;
                        }
                    }

                    if (d3d_alpha_blend_enable) {
                        uint32_t sr = (argb >> 16) & 0xFFu, sg = (argb >> 8) & 0xFFu, sb = argb & 0xFFu;
                        uint32_t alpha = vc_a;
                        uint32_t dst_raw = (dst.bpp == 16) ? reinterpret_cast<const uint16_t*>(drow)[x]
                                         : (dst.bpp == 8 ? drow[x] : reinterpret_cast<const uint32_t*>(drow)[x]);
                        uint32_t dargb = pixelToArgb(dst, dst_raw);
                        uint32_t dr = (dargb >> 16) & 0xFFu, dg = (dargb >> 8) & 0xFFu, db = dargb & 0xFFu;
                        uint32_t or_, og, ob;
                        if (d3d_src_blend == 2 && d3d_dst_blend == 2) { // ONE + ONE (additive)
                            or_ = std::min(255u, sr + dr);
                            og  = std::min(255u, sg + dg);
                            ob  = std::min(255u, sb + db);
                        } else { // SRCALPHA / INVSRCALPHA
                            uint32_t inv_a = 255u - alpha;
                            or_ = (sr * alpha + dr * inv_a) / 255u;
                            og  = (sg * alpha + dg * inv_a) / 255u;
                            ob  = (sb * alpha + db * inv_a) / 255u;
                        }
                        argb = 0xFF000000u | (or_ << 16) | (og << 8) | ob;
                    }

                    if (dst.bpp == 16) {
                        uint32_t r = (argb >> 16) & 0xFFu, g = (argb >> 8) & 0xFFu, b = argb & 0xFFu;
                        uint16_t out16 = dst_is_555
                            ? static_cast<uint16_t>(((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3))
                            : static_cast<uint16_t>(((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3));
                        reinterpret_cast<uint16_t*>(drow)[x] = out16;
                    } else if (dst.bpp == 32) {
                        reinterpret_cast<uint32_t*>(drow)[x] = argb & 0x00FFFFFFu;
                    } else {
                        drow[x] = static_cast<uint8_t>(argb & 0xFFu);
                    }
                }
            }
        };

        auto getIdx = [&](uint32_t k) -> uint32_t {
            if (lpIndices) return mem.read16(lpIndices + k * 2);
            return k;
        };
        uint32_t n = lpIndices ? idx_count : vert_count;
        if (prim_type == 4) { // D3DPT_TRIANGLELIST
            for (uint32_t i = 0; i + 2 < n; i += 3) {
                rasterTri(loadVert(getIdx(i)), loadVert(getIdx(i + 1)), loadVert(getIdx(i + 2)));
            }
        } else if (prim_type == 5) { // D3DPT_TRIANGLESTRIP
            for (uint32_t i = 0; i + 2 < n; ++i) {
                rasterTri(loadVert(getIdx(i)), loadVert(getIdx(i + 1)), loadVert(getIdx(i + 2)));
            }
        } else if (prim_type == 6) { // D3DPT_TRIANGLEFAN
            TLVert v0 = loadVert(getIdx(0));
            for (uint32_t i = 1; i + 1 < n; ++i) {
                rasterTri(v0, loadVert(getIdx(i)), loadVert(getIdx(i + 1)));
            }
        }
    };

    uint32_t d3ddev_enumtex = registerComStub("ID3DDev3::EnumTextureFormats", [this](X86Cpu& c) {
        uint32_t cb = c.arg(1), ctx = c.arg(2);
        if (cb) {
            uint32_t pf = mem.alloc(32, 16, true);
            writePixelFormat(mem, pf, 16, 0xF800, 0x07E0, 0x001F);
            uint32_t r = c.callGuestStdcall(cb, {pf, ctx});
            if (r != 0) {
                writePixelFormat(mem, pf, 8, 0, 0, 0);
                c.callGuestStdcall(cb, {pf, ctx});
            }
            mem.free(pf);
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_getcaps = registerComStub("ID3DDev3::GetCaps", [this](X86Cpu& c) {
        for (int a = 1; a <= 2; ++a) {
            uint32_t p = c.arg(static_cast<uint32_t>(a));
            if (p) {
                uint32_t sz = mem.read32(p);
                if (sz > 4 && sz <= 512) mem.zeroBytes(p + 4, sz - 4);
                mem.write32(p + 4, 0xFFFFu); // dwFlags
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_val = registerComStub("ID3DDev3::ValidateDevice", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 1);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3ddev_setcurvp = registerComStub("ID3DDev3::SetCurVP", [this](X86Cpu& c) {
        d3d_cur_viewport = c.arg(1);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3ddev_getcurvp = registerComStub("ID3DDev3::GetCurVP", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), d3d_cur_viewport);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3ddev_setrt = registerComStub("ID3DDev3::SetRT", [this](X86Cpu& c) {
        d3d_render_target = c.arg(1);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_getrt = registerComStub("ID3DDev3::GetRT", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), d3d_render_target);
        c.hleReturn(DD_OK, 8);
    });
    uint32_t d3ddev_setrs = registerComStub("ID3DDev3::SetRS", [this](X86Cpu& c) {
        uint32_t st = c.arg(1), val = c.arg(2);
        if (st == 19) d3d_src_blend = val;
        else if (st == 20) d3d_dst_blend = val;
        else if (st == 27) d3d_alpha_blend_enable = (val != 0);
        else if (st == 41) d3d_colorkey_enable = (val != 0);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_getrs = registerComStub("ID3DDev3::GetRS", [this](X86Cpu& c) {
        uint32_t st = c.arg(1), ptr = c.arg(2);
        if (ptr) {
            uint32_t v = 0;
            if (st == 19) v = d3d_src_blend;
            else if (st == 20) v = d3d_dst_blend;
            else if (st == 27) v = d3d_alpha_blend_enable ? 1u : 0u;
            else if (st == 41) v = d3d_colorkey_enable ? 1u : 0u;
            mem.write32(ptr, v);
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_settr = registerComStub("ID3DDev3::SetTr", [this](X86Cpu& c) {
        uint32_t st = c.arg(1), ptr = c.arg(2);
        if (ptr) {
            float* dst = (st == 1) ? d3d_mat_world : (st == 2) ? d3d_mat_view : (st == 3) ? d3d_mat_proj : nullptr;
            if (dst) {
                for (int i = 0; i < 16; ++i) dst[i] = readF32(mem, ptr + static_cast<uint32_t>(i * 4));
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_gettr = registerComStub("ID3DDev3::GetTr", [this](X86Cpu& c) {
        uint32_t st = c.arg(1), ptr = c.arg(2);
        if (ptr) {
            const float* src = (st == 1) ? d3d_mat_world : (st == 2) ? d3d_mat_view : (st == 3) ? d3d_mat_proj : nullptr;
            if (src) {
                for (int i = 0; i < 16; ++i) writeF32(mem, ptr + static_cast<uint32_t>(i * 4), src[i]);
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_multr = registerComStub("ID3DDev3::MulTr", [this](X86Cpu& c) {
        uint32_t st = c.arg(1), ptr = c.arg(2);
        if (ptr) {
            float* dst = (st == 1) ? d3d_mat_world : (st == 2) ? d3d_mat_view : (st == 3) ? d3d_mat_proj : nullptr;
            if (dst) {
                float m[16];
                for (int i = 0; i < 16; ++i) m[i] = readF32(mem, ptr + static_cast<uint32_t>(i * 4));
                matMul4x4(m, dst, dst);
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_drawprim = registerComStub("ID3DDev3::DrawPrim", [drawD3DPrimitives](X86Cpu& c) {
        drawD3DPrimitives(c.arg(1), c.arg(2), c.arg(3), c.arg(4), 0, 0);
        c.hleReturn(DD_OK, 24);
    });
    uint32_t d3ddev_drawidxprim = registerComStub("ID3DDev3::DrawIdxPrim", [drawD3DPrimitives](X86Cpu& c) {
        drawD3DPrimitives(c.arg(1), c.arg(2), c.arg(3), c.arg(4), c.arg(5), c.arg(6));
        c.hleReturn(DD_OK, 32);
    });
    uint32_t d3ddev_settex = registerComStub("ID3DDev3::SetTex", [this](X86Cpu& c) {
        uint32_t stage = c.arg(1), tex_obj = c.arg(2);
        if (stage < 8) {
            if (tex_obj == 0) {
                d3d_tex_surface[stage] = 0;
            } else {
                auto it = d3d_textures.find(tex_obj);
                if (it != d3d_textures.end()) d3d_tex_surface[stage] = it->second.surface_obj;
                else if (surfaces.count(tex_obj)) d3d_tex_surface[stage] = tex_obj;
                else d3d_tex_surface[stage] = 0;
            }
        }
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3ddev_gettex = registerComStub("ID3DDev3::GetTex", [this](X86Cpu& c) {
        uint32_t stage = c.arg(1), ptr = c.arg(2);
        if (ptr) mem.write32(ptr, (stage < 8) ? d3d_tex_surface[stage] : 0u);
        c.hleReturn(DD_OK, 12);
    });
    d3ddev3_vtable = allocVtable({
        d3dOk("ID3DDev3::QI", 12), d3dOk("ID3DDev3::AddRef", 4), d3dOk("ID3DDev3::Rel", 4),
        d3ddev_getcaps, d3dOk("ID3DDev3::GetStats", 8),
        d3dOk("ID3DDev3::AddVP", 8), d3dOk("ID3DDev3::DelVP", 8), d3dOk("ID3DDev3::NextVP", 16),
        d3ddev_enumtex, d3dOk("ID3DDev3::BeginScene", 4), d3dOk("ID3DDev3::EndScene", 4),
        d3dOk("ID3DDev3::GetD3D", 8), d3ddev_setcurvp, d3ddev_getcurvp,
        d3ddev_setrt, d3ddev_getrt,
        d3dOk("ID3DDev3::Begin", 16), d3dOk("ID3DDev3::BeginIdx", 24),
        d3dOk("ID3DDev3::Vertex", 8), d3dOk("ID3DDev3::Index", 8), d3dOk("ID3DDev3::End", 8),
        d3ddev_getrs, d3ddev_setrs,
        d3dOk("ID3DDev3::GetLS", 12), d3dOk("ID3DDev3::SetLS", 12),
        d3ddev_settr, d3ddev_gettr, d3ddev_multr,
        d3ddev_drawprim, d3ddev_drawidxprim,
        d3dOk("ID3DDev3::SetClip", 8), d3dOk("ID3DDev3::GetClip", 8),
        d3dOk("ID3DDev3::DrawPrimS", 24), d3dOk("ID3DDev3::DrawIdxPrimS", 32),
        d3dOk("ID3DDev3::DrawPrimVB", 24), d3dOk("ID3DDev3::DrawIdxPrimVB", 24),
        d3dOk("ID3DDev3::CompSphere", 20),
        d3ddev_gettex, d3ddev_settex,
        d3dOk("ID3DDev3::GetTSS", 16), d3dOk("ID3DDev3::SetTSS", 16), d3ddev_val
    });

    uint32_t d3dmat_vtable = allocVtable({
        d3dOk("ID3DMat::QI", 12), d3dOk("ID3DMat::AddRef", 4), d3dOk("ID3DMat::Rel", 4),
        d3dOk("ID3DMat::SetMat", 8), d3dOk("ID3DMat::GetMat", 8),
        registerComStub("ID3DMat::GetHandle", [this](X86Cpu& c) {
            if (c.arg(2)) mem.write32(c.arg(2), 1);
            c.hleReturn(DD_OK, 12);
        }),
        d3dOk("ID3DMat::Reserve", 4), d3dOk("ID3DMat::Unreserve", 4)
    });
    uint32_t d3d3_createlight = registerComStub("ID3D3::CreateLight", [this, d3dmat_vtable](X86Cpu& c) {
        uint32_t obj = createComObject(d3dmat_vtable, next_com_id++);
        if (c.arg(1)) mem.write32(c.arg(1), obj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3d3_createmat = registerComStub("ID3D3::CreateMaterial", [this, d3dmat_vtable](X86Cpu& c) {
        uint32_t obj = createComObject(d3dmat_vtable, next_com_id++);
        if (c.arg(1)) mem.write32(c.arg(1), obj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3d3_createvp = registerComStub("ID3D3::CreateViewport", [this](X86Cpu& c) {
        uint32_t obj = createComObject(d3dvp3_vtable, next_com_id++);
        d3d_viewports[obj] = D3DViewportState{};
        if (c.arg(1)) mem.write32(c.arg(1), obj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3d3_createdev = registerComStub("ID3D3::CreateDevice", [this](X86Cpu& c) {
        uint32_t obj = createComObject(d3ddev3_vtable, next_com_id++);
        if (c.arg(2)) d3d_render_target = c.arg(2);
        if (c.arg(3)) mem.write32(c.arg(3), obj);
        std::printf("[D3D3] CreateDevice(rt=0x%08X) -> 0x%08X\n", d3d_render_target, obj);
        c.hleReturn(DD_OK, 20);
    });
    d3d3_vtable = allocVtable({
        d3dOk("ID3D3::QI", 12), d3dOk("ID3D3::AddRef", 4), d3dOk("ID3D3::Rel", 4),
        d3dOk("ID3D3::EnumDevices", 12), d3d3_createlight,
        d3d3_createmat, d3d3_createvp, d3dOk("ID3D3::FindDevice", 12),
        d3d3_createdev, d3dOk("ID3D3::CreateVB", 20),
        d3dOk("ID3D3::EnumZBuf", 16), d3dOk("ID3D3::EvictTex", 4)
    });

    // =========================================================================
    // IDirectInput + IDirectInputDevice/2A vtables
    // =========================================================================
    uint32_t did_qi = registerComStub("IDInputDev::QueryInterface", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(0, 12);
    });
    uint32_t did_getstate = registerComStub("IDInputDev::GetDeviceState", [this](X86Cpu& c) {
        uint32_t cb = c.arg(1), ptr = c.arg(2);
        if (ptr && cb > 0) {
            mem.zeroBytes(ptr, cb);
            // DIMOUSESTATE (16 bytes) or DIMOUSESTATE2 (20 bytes)
            if (cb == 16 || cb == 20) {
                mem.write32(ptr + 0, static_cast<uint32_t>(mouse_dx));
                mem.write32(ptr + 4, static_cast<uint32_t>(mouse_dy));
                mem.write32(ptr + 8, 0);
                mem.write8(ptr + 12, mouse_l ? 0x80 : 0x00);
                mem.write8(ptr + 13, mouse_r ? 0x80 : 0x00);
                mouse_dx = 0;
                mouse_dy = 0;
            } else if (cb == 256) {
                // DirectInput Keyboard (256-byte DIK_* scancode array)
                static const struct { uint8_t vk; uint8_t dik; } kMap[] = {
                    {0x1B, 0x01}, {0x0D, 0x1C}, {0x20, 0x39}, {0x09, 0x0F},
                    {0x10, 0x2A}, {0x11, 0x1D}, {0x12, 0x38},
                    {0x26, 0xC8}, {0x28, 0xD0}, {0x25, 0xCB}, {0x27, 0xCD},
                    {0x60, 0x52}, {0x61, 0x4F}, {0x62, 0x50}, {0x63, 0x51},
                    {0x64, 0x4B}, {0x65, 0x4C}, {0x66, 0x4D}, {0x67, 0x47},
                    {0x68, 0x48}, {0x69, 0x49}, {0x6B, 0x4E}, {0x6D, 0x4A},
                    {0x70, 0x3B}, {0x71, 0x3C}, {0x72, 0x3D}, {0x73, 0x3E},
                    {0x74, 0x3F}, {0x75, 0x40}, {0x76, 0x41}, {0x77, 0x42},
                    {0x78, 0x43}, {0x79, 0x44}, {0x7A, 0x57}, {0x7B, 0x58}
                };
                for (const auto& m : kMap) {
                    if (key_state[m.vk] & 0x80) mem.write8(ptr + m.dik, 0x80);
                }
            }
        }
        c.hleReturn(0, 12);
    });
    uint32_t did_getdata = registerComStub("IDInputDev::GetDeviceData", [this](X86Cpu& c) {
        uint32_t pdwInOut = c.arg(3);
        if (pdwInOut) mem.write32(pdwInOut, 0);
        c.hleReturn(0, 20);
    });
    did_vtable = allocVtable({
        did_qi, d3dOk("IDInputDev::AddRef", 4), d3dOk("IDInputDev::Release", 4),
        d3dOk("IDInputDev::GetCaps", 8), d3dOk("IDInputDev::EnumObj", 16),
        d3dOk("IDInputDev::GetProp", 12), d3dOk("IDInputDev::SetProp", 12),
        d3dOk("IDInputDev::Acquire", 4), d3dOk("IDInputDev::Unacquire", 4),
        did_getstate, did_getdata,
        d3dOk("IDInputDev::SetDataFormat", 8), d3dOk("IDInputDev::SetEventNotif", 8),
        d3dOk("IDInputDev::SetCoopLevel", 12), d3dOk("IDInputDev::GetObjInfo", 16),
        d3dOk("IDInputDev::GetDevInfo", 8), d3dOk("IDInputDev::RunCPL", 12),
        d3dOk("IDInputDev::Initialize", 16),
        d3dOk("IDInputDev2::CreateEffect", 20), d3dOk("IDInputDev2::EnumEffects", 16),
        d3dOk("IDInputDev2::GetEffectInfo", 12), d3dOk("IDInputDev2::GetFFState", 8),
        d3dOk("IDInputDev2::SendFFCmd", 8), d3dOk("IDInputDev2::EnumCreated", 16),
        d3dOk("IDInputDev2::Escape", 8), d3dOk("IDInputDev2::Poll", 4),
        d3dOk("IDInputDev2::SendDevData", 20)
    });

    uint32_t di_qi = registerComStub("IDInput::QueryInterface", [this](X86Cpu& c) {
        if (c.arg(2)) mem.write32(c.arg(2), c.arg(0));
        c.hleReturn(0, 12);
    });
    uint32_t di_addref = registerComStub("IDInput::AddRef", [](X86Cpu& c) { c.hleReturn(2, 4); });
    uint32_t di_rel = registerComStub("IDInput::Release", [](X86Cpu& c) { c.hleReturn(0, 4); });
    uint32_t di_cdev = registerComStub("IDInput::CreateDevice", [this](X86Cpu& c) {
        uint32_t obj = createComObject(did_vtable, next_com_id++);
        if (c.arg(2)) mem.write32(c.arg(2), obj);
        std::printf("[DINPUT] CreateDevice -> 0x%08X\n", obj);
        c.hleReturn(0, 16);
    });
    uint32_t di_enum = registerComStub("IDInput::EnumDevices", [](X86Cpu& c) { c.hleReturn(0, 20); }); // 0 joysticks
    uint32_t di_stat = registerComStub("IDInput::GetDeviceStatus", [](X86Cpu& c) { c.hleReturn(0, 8); });
    uint32_t di_cpl  = registerComStub("IDInput::RunControlPanel", [](X86Cpu& c) { c.hleReturn(0, 12); });
    uint32_t di_init = registerComStub("IDInput::Initialize", [](X86Cpu& c) { c.hleReturn(0, 12); });
    di_vtable = allocVtable({di_qi, di_addref, di_rel, di_cdev, di_enum, di_stat, di_cpl, di_init});
}

void Win32Env::registerGdiDdrawApis() {
    // =========================================================================
    // DDRAW.dll entry points
    // =========================================================================
    registerApi("ddraw.dll", "DirectDrawCreate", [this](X86Cpu& c) {
        uint32_t lplpDD = c.arg(1);
        uint32_t obj = createComObject(dd_vtable_1, next_com_id++);
        if (lplpDD) mem.write32(lplpDD, obj);
        std::printf("[DDRAW] DirectDrawCreate -> 0x%08X\n", obj);
        c.hleReturn(DD_OK, 12);
    });
    registerApi("ddraw.dll", "DirectDrawCreateEx", [this](X86Cpu& c) {
        uint32_t lplpDD = c.arg(1);
        uint32_t obj = createComObject(dd_vtable_7, next_com_id++);
        if (lplpDD) mem.write32(lplpDD, obj);
        std::printf("[DDRAW] DirectDrawCreateEx -> 0x%08X\n", obj);
        c.hleReturn(DD_OK, 16);
    });
    registerApi("ddraw.dll", "DirectDrawEnumerateA", [this](X86Cpu& c) {
        uint32_t cb = c.arg(0), ctx = c.arg(1);
        if (cb) {
            uint32_t desc = mem.allocStaticString("Primary Display Driver");
            uint32_t name = mem.allocStaticString("display");
            c.callGuestStdcall(cb, {0u, desc, name, ctx});
        }
        c.hleReturn(DD_OK, 8);
    });

    // =========================================================================
    // GDI32.dll (All 25 imported APIs)
    // =========================================================================
    registerApi("gdi32.dll", "CreateCompatibleDC", [this](X86Cpu& c) {
        uint32_t hdc = next_handle++;
        GdiDC dc;
        dc.hdc = hdc;
        dcs[hdc] = dc;
        c.hleReturn(hdc, 4);
    });
    registerApi("gdi32.dll", "DeleteDC", [this](X86Cpu& c) {
        dcs.erase(c.arg(0));
        c.hleReturn(1, 4);
    });
    registerApi("gdi32.dll", "CreateDIBSection", [this](X86Cpu& c) {
        // (hdc, pbmi, usage, ppvBits, hSection, offset) -> 24 bytes
        uint32_t pbmi = c.arg(1), ppvBits = c.arg(3);
        int w = static_cast<int32_t>(mem.read32(pbmi + 4));
        int h = static_cast<int32_t>(mem.read32(pbmi + 8));
        bool top_down = (h < 0);
        if (h < 0) h = -h;
        int bpp = static_cast<int>(mem.read16(pbmi + 14));
        if (bpp == 0) bpp = 16;
        int pitch = ((w * bpp + 31) / 32) * 4;
        uint32_t buf_sz = static_cast<uint32_t>(pitch * h);
        uint32_t bits = mem.alloc(buf_sz ? buf_sz : 64, 16, true);

        uint32_t hbmp = next_handle++;
        GdiObject obj;
        obj.type = GdiObject::BITMAP;
        obj.width = w; obj.height = h; obj.bpp = bpp; obj.pitch = pitch;
        obj.top_down = top_down;
        obj.guest_bits = bits;
        if (bpp <= 8) {
            uint32_t biSize = mem.read32(pbmi + 0);
            uint32_t clr_used = mem.read32(pbmi + 32);
            int num_colors = (clr_used > 0 && clr_used <= 256) ? static_cast<int>(clr_used) : (1 << bpp);
            uint32_t pal_off = pbmi + (biSize >= 40 ? biSize : 40);
            for (int i = 0; i < num_colors && i < 256; ++i) {
                uint32_t q = mem.read32(pal_off + static_cast<uint32_t>(i * 4)); // RGBQUAD: B,G,R,0
                obj.palette[i] = 0xFF000000u | (q & 0x00FFFFFFu);
            }
        }
        gdi_objs[hbmp] = obj;
        if (ppvBits) mem.write32(ppvBits, bits);
        c.hleReturn(hbmp, 24);
    });
    registerApi("gdi32.dll", "SelectObject", [this](X86Cpu& c) {
        uint32_t hdc = c.arg(0), hgdi = c.arg(1);
        auto dcit = dcs.find(hdc);
        auto oit = gdi_objs.find(hgdi);
        uint32_t prev = 0;
        if (dcit != dcs.end() && oit != gdi_objs.end()) {
            switch (oit->second.type) {
                case GdiObject::BITMAP: prev = dcit->second.selected_bitmap; dcit->second.selected_bitmap = hgdi; break;
                case GdiObject::FONT:   prev = dcit->second.selected_font;   dcit->second.selected_font = hgdi; break;
                case GdiObject::PEN:    prev = dcit->second.selected_pen;    dcit->second.selected_pen = hgdi; break;
                case GdiObject::BRUSH:  prev = dcit->second.selected_brush;  dcit->second.selected_brush = hgdi; break;
                case GdiObject::REGION: prev = dcit->second.selected_rgn;    dcit->second.selected_rgn = hgdi; break;
                default: break;
            }
        }
        c.hleReturn(prev ? prev : 0x7001u, 8);
    });
    registerApi("gdi32.dll", "DeleteObject", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        auto it = gdi_objs.find(h);
        if (it != gdi_objs.end()) {
            if (it->second.guest_bits) mem.free(it->second.guest_bits);
            gdi_objs.erase(it);
        }
        c.hleReturn(1, 4);
    });
    registerApi("gdi32.dll", "GetObjectA", [this](X86Cpu& c) {
        uint32_t h = c.arg(0), cb = c.arg(1), lpv = c.arg(2);
        auto it = gdi_objs.find(h);
        if (it != gdi_objs.end() && it->second.type == GdiObject::BITMAP && lpv && cb >= 24) {
            mem.write32(lpv + 0, 0); // bmType
            mem.write32(lpv + 4, static_cast<uint32_t>(it->second.width));
            mem.write32(lpv + 8, static_cast<uint32_t>(it->second.height));
            mem.write32(lpv + 12, static_cast<uint32_t>(it->second.pitch));
            mem.write16(lpv + 16, 1); // bmPlanes
            mem.write16(lpv + 18, static_cast<uint16_t>(it->second.bpp));
            mem.write32(lpv + 20, it->second.guest_bits);
            c.hleReturn(24, 12);
            return;
        }
        c.hleReturn(0, 12);
    });
    registerApi("gdi32.dll", "GetDIBColorTable", [this](X86Cpu& c) {
        uint32_t hdc = c.arg(0), start = c.arg(1), count = c.arg(2), out = c.arg(3);
        auto dcit = dcs.find(hdc);
        if (dcit != dcs.end() && out) {
            auto bit = gdi_objs.find(dcit->second.selected_bitmap);
            if (bit != gdi_objs.end()) {
                uint32_t n = 0;
                for (uint32_t i = 0; i < count && start + i < 256; ++i, ++n) {
                    mem.write32(out + i * 4, bit->second.palette[start + i] & 0x00FFFFFFu);
                }
                c.hleReturn(n, 16);
                return;
            }
        }
        c.hleReturn(0, 16);
    });
    registerApi("gdi32.dll", "GetStockObject", [this](X86Cpu& c) {
        int idx = static_cast<int>(c.arg(0));
        uint32_t h = 0x7000u + static_cast<uint32_t>(idx & 0xFF);
        if (!gdi_objs.count(h)) {
            GdiObject obj;
            obj.type = (idx >= 10 && idx <= 17) ? GdiObject::FONT : GdiObject::BRUSH;
            if (idx == 4) obj.color = 0x00000000u; // BLACK_BRUSH
            else if (idx == 0) obj.color = 0x00FFFFFFu; // WHITE_BRUSH
            gdi_objs[h] = obj;
        }
        c.hleReturn(h, 4);
    });
    registerApi("gdi32.dll", "CreateFontA", [this](X86Cpu& c) {
        // 14 args = 56 bytes
        uint32_t h = next_handle++;
        GdiObject obj;
        obj.type = GdiObject::FONT;
        int fh = static_cast<int32_t>(c.arg(0));
        obj.font_height = fh < 0 ? -fh : (fh > 0 ? fh : 12);
        obj.font_face = c.arg(13) ? mem.readCString(c.arg(13)) : "";
        gdi_objs[h] = obj;
        c.hleReturn(h, 56);
    });
    registerApi("gdi32.dll", "CreatePen", [this](X86Cpu& c) {
        uint32_t h = next_handle++;
        GdiObject obj;
        obj.type = GdiObject::PEN;
        obj.pen_width = static_cast<int>(c.arg(1));
        obj.color = c.arg(2);
        gdi_objs[h] = obj;
        c.hleReturn(h, 12);
    });
    registerApi("gdi32.dll", "CreateRectRgnIndirect", [this](X86Cpu& c) {
        uint32_t rc = c.arg(0);
        uint32_t h = next_handle++;
        GdiObject obj;
        obj.type = GdiObject::REGION;
        if (rc) {
            obj.rgn_l = static_cast<int32_t>(mem.read32(rc + 0));
            obj.rgn_t = static_cast<int32_t>(mem.read32(rc + 4));
            obj.rgn_r = static_cast<int32_t>(mem.read32(rc + 8));
            obj.rgn_b = static_cast<int32_t>(mem.read32(rc + 12));
        }
        gdi_objs[h] = obj;
        c.hleReturn(h, 4);
    });
    registerApi("gdi32.dll", "CreateEllipticRgn", [this](X86Cpu& c) {
        uint32_t h = next_handle++;
        GdiObject obj;
        obj.type = GdiObject::REGION;
        obj.rgn_l = static_cast<int32_t>(c.arg(0));
        obj.rgn_t = static_cast<int32_t>(c.arg(1));
        obj.rgn_r = static_cast<int32_t>(c.arg(2));
        obj.rgn_b = static_cast<int32_t>(c.arg(3));
        obj.rgn_ellipse = true;
        gdi_objs[h] = obj;
        c.hleReturn(h, 16);
    });
    registerApi("gdi32.dll", "SelectClipRgn", [](X86Cpu& c) { c.hleReturn(2, 8); }); // SIMPLEREGION
    registerApi("gdi32.dll", "ExtSelectClipRgn", [](X86Cpu& c) { c.hleReturn(2, 12); });
    registerApi("gdi32.dll", "SetStretchBltMode", [this](X86Cpu& c) {
        auto it = dcs.find(c.arg(0));
        int prev = 1;
        if (it != dcs.end()) { prev = it->second.stretch_mode; it->second.stretch_mode = static_cast<int>(c.arg(1)); }
        c.hleReturn(static_cast<uint32_t>(prev), 8);
    });
    registerApi("gdi32.dll", "SetBkMode", [this](X86Cpu& c) {
        auto it = dcs.find(c.arg(0));
        int prev = 2;
        if (it != dcs.end()) { prev = it->second.bk_mode; it->second.bk_mode = static_cast<int>(c.arg(1)); }
        c.hleReturn(static_cast<uint32_t>(prev), 8);
    });
    registerApi("gdi32.dll", "SetTextColor", [this](X86Cpu& c) {
        auto it = dcs.find(c.arg(0));
        uint32_t prev = 0x00FFFFFFu;
        if (it != dcs.end()) { prev = it->second.text_color; it->second.text_color = c.arg(1); }
        c.hleReturn(prev, 8);
    });
    registerApi("gdi32.dll", "GetDeviceCaps", [this](X86Cpu& c) {
        int idx = static_cast<int>(c.arg(1));
        uint32_t v = 0;
        if (idx == 8) v = static_cast<uint32_t>(display_width);   // HORZRES
        else if (idx == 10) v = static_cast<uint32_t>(display_height); // VERTRES
        else if (idx == 12) v = static_cast<uint32_t>(display_bpp);    // BITSPIXEL
        else if (idx == 14) v = 1; // PLANES
        else if (idx == 88 || idx == 90) v = 96; // LOGPIXELSX / Y
        else if (idx == 38) v = 0; // RASTERCAPS (non-palette unless 8bpp)
        c.hleReturn(v, 8);
    });
    registerApi("gdi32.dll", "GetPaletteEntries", [](X86Cpu& c) { c.hleReturn(0, 16); });

    // Helper: get writable target buffer from an HDC (either DDrawSurface or selected DIBSection)
    auto getDcSurface = [this](uint32_t hdc, DDrawSurface& out, bool& is_bottom_up, const uint32_t*& dib_pal) -> bool {
        is_bottom_up = false;
        dib_pal = nullptr;
        auto it = dcs.find(hdc);
        if (it == dcs.end()) return false;
        if (it->second.ddraw_surface) {
            auto sit = surfaces.find(it->second.ddraw_surface);
            if (sit != surfaces.end()) { out = sit->second; return true; }
        }
        if (it->second.selected_bitmap) {
            auto bit = gdi_objs.find(it->second.selected_bitmap);
            if (bit != gdi_objs.end() && bit->second.guest_bits) {
                out.width = bit->second.width;
                out.height = bit->second.height;
                out.bpp = bit->second.bpp;
                out.pitch = bit->second.pitch;
                out.guest_pixels = bit->second.guest_bits;
                out.pixel_buf_size = static_cast<uint32_t>(bit->second.pitch * bit->second.height);
                out.r_mask = 0x7C00; out.g_mask = 0x03E0; out.b_mask = 0x001F; // DIB 16bpp is RGB555
                is_bottom_up = !bit->second.top_down;
                if (bit->second.bpp <= 8) dib_pal = bit->second.palette;
                return true;
            }
        }
        return false;
    };

    auto gdiStretchCopy = [this, getDcSurface](uint32_t hdc_dst, int dx, int dy, int dw, int dh,
                                               uint32_t hdc_src, int sx, int sy, int sw, int sh) {
        DDrawSurface dst, src;
        bool d_bu = false, s_bu = false;
        const uint32_t* d_pal = nullptr;
        const uint32_t* s_pal = nullptr;
        if (!getDcSurface(hdc_dst, dst, d_bu, d_pal)) return;
        if (!getDcSurface(hdc_src, src, s_bu, s_pal)) return;
        uint8_t* dbase = mem.ptr(dst.guest_pixels, dst.pixel_buf_size);
        const uint8_t* sbase = mem.ptr(src.guest_pixels, src.pixel_buf_size);
        if (!dbase || !sbase || dw == 0 || dh == 0 || sw == 0 || sh == 0) return;

        bool flip_x = (dw < 0) != (sw < 0);
        bool flip_y = (dh < 0) != (sh < 0);
        int adw = std::abs(dw), adh = std::abs(dh);
        int asw = std::abs(sw), ash = std::abs(sh);
        int d_x0 = (dw > 0) ? dx : (dx + dw + 1);
        int d_y0 = (dh > 0) ? dy : (dy + dh + 1);
        int s_x0 = (sw > 0) ? sx : (sx + sw + 1);
        int s_y0 = (sh > 0) ? sy : (sy + sh + 1);

        for (int y = 0; y < adh; ++y) {
            int ty = d_y0 + y;
            if (ty < 0 || ty >= dst.height) continue;
            int sy_idx = flip_y ? (ash - 1 - (y * ash) / adh) : ((y * ash) / adh);
            int cy = s_y0 + sy_idx;
            if (cy < 0 || cy >= src.height) continue;
            int drow_idx = d_bu ? (dst.height - 1 - ty) : ty;
            int srow_idx = s_bu ? (src.height - 1 - cy) : cy;
            uint8_t* drow = dbase + drow_idx * dst.pitch;
            const uint8_t* srow = sbase + srow_idx * src.pitch;

            for (int x = 0; x < adw; ++x) {
                int tx = d_x0 + x;
                if (tx < 0 || tx >= dst.width) continue;
                int sx_idx = flip_x ? (asw - 1 - (x * asw) / adw) : ((x * asw) / adw);
                int cx = s_x0 + sx_idx;
                if (cx < 0 || cx >= src.width) continue;

                uint32_t argb = 0xFF000000u;
                uint8_t pal_idx = 0;
                if (src.bpp == 1) {
                    pal_idx = (srow[cx >> 3] >> (7 - (cx & 7))) & 1u;
                    argb = s_pal ? s_pal[pal_idx] : (pal_idx ? 0xFFFFFFFFu : 0xFF000000u);
                } else if (src.bpp == 4) {
                    pal_idx = (cx & 1) ? (srow[cx >> 1] & 0x0Fu) : ((srow[cx >> 1] >> 4) & 0x0Fu);
                    argb = s_pal ? s_pal[pal_idx] : pixelToArgb(src, pal_idx);
                } else if (src.bpp == 8) {
                    pal_idx = srow[cx];
                    argb = s_pal ? s_pal[pal_idx] : pixelToArgb(src, pal_idx);
                } else if (src.bpp == 16) {
                    argb = pixelToArgb(src, reinterpret_cast<const uint16_t*>(srow)[cx]);
                } else if (src.bpp == 24) {
                    argb = 0xFF000000u | (srow[cx*3+2] << 16) | (srow[cx*3+1] << 8) | srow[cx*3+0];
                } else {
                    argb = 0xFF000000u | (reinterpret_cast<const uint32_t*>(srow)[cx] & 0x00FFFFFFu);
                }

                if (dst.bpp == 8) {
                    drow[tx] = (src.bpp <= 8) ? pal_idx : static_cast<uint8_t>(argb & 0xFF);
                } else if (dst.bpp == 16) {
                    reinterpret_cast<uint16_t*>(drow)[tx] = static_cast<uint16_t>(argbToPixel(dst, argb));
                } else if (dst.bpp == 24) {
                    drow[tx*3+0] = static_cast<uint8_t>(argb & 0xFF);
                    drow[tx*3+1] = static_cast<uint8_t>((argb >> 8) & 0xFF);
                    drow[tx*3+2] = static_cast<uint8_t>((argb >> 16) & 0xFF);
                } else {
                    reinterpret_cast<uint32_t*>(drow)[tx] = argb & 0x00FFFFFFu;
                }
            }
        }
        auto dcit = dcs.find(hdc_dst);
        if (dcit != dcs.end() && dcit->second.ddraw_surface == primary_surface && primary_surface) {
            presentSurface(surfaces[primary_surface]);
        }
    };

    registerApi("gdi32.dll", "BitBlt", [gdiStretchCopy](X86Cpu& c) {
        // (hdcDest, x, y, cx, cy, hdcSrc, x1, y1, rop) -> 36 bytes
        gdiStretchCopy(c.arg(0), static_cast<int32_t>(c.arg(1)), static_cast<int32_t>(c.arg(2)),
                       static_cast<int32_t>(c.arg(3)), static_cast<int32_t>(c.arg(4)),
                       c.arg(5), static_cast<int32_t>(c.arg(6)), static_cast<int32_t>(c.arg(7)),
                       static_cast<int32_t>(c.arg(3)), static_cast<int32_t>(c.arg(4)));
        c.hleReturn(1, 36);
    });
    registerApi("gdi32.dll", "StretchBlt", [gdiStretchCopy](X86Cpu& c) {
        // (hdcDest, xD, yD, wD, hD, hdcSrc, xS, yS, wS, hS, rop) -> 44 bytes
        gdiStretchCopy(c.arg(0), static_cast<int32_t>(c.arg(1)), static_cast<int32_t>(c.arg(2)),
                       static_cast<int32_t>(c.arg(3)), static_cast<int32_t>(c.arg(4)),
                       c.arg(5), static_cast<int32_t>(c.arg(6)), static_cast<int32_t>(c.arg(7)),
                       static_cast<int32_t>(c.arg(8)), static_cast<int32_t>(c.arg(9)));
        c.hleReturn(1, 44);
    });
    registerApi("gdi32.dll", "GetPixel", [this, getDcSurface](X86Cpu& c) {
        DDrawSurface s; bool bu = false; const uint32_t* pal = nullptr;
        int x = static_cast<int32_t>(c.arg(1)), y = static_cast<int32_t>(c.arg(2));
        if (getDcSurface(c.arg(0), s, bu, pal) && x >= 0 && y >= 0 && x < s.width && y < s.height) {
            const uint8_t* base = mem.ptr(s.guest_pixels, s.pixel_buf_size);
            if (base) {
                int ry = bu ? (s.height - 1 - y) : y;
                const uint8_t* row = base + ry * s.pitch;
                uint32_t argb = 0;
                if (s.bpp == 1) {
                    uint8_t idx = (row[x >> 3] >> (7 - (x & 7))) & 1u;
                    argb = pal ? pal[idx] : (idx ? 0xFFFFFFFFu : 0xFF000000u);
                } else if (s.bpp == 4) {
                    uint8_t idx = (x & 1) ? (row[x >> 1] & 0x0Fu) : ((row[x >> 1] >> 4) & 0x0Fu);
                    argb = pal ? pal[idx] : pixelToArgb(s, idx);
                } else if (s.bpp == 8) argb = pal ? pal[row[x]] : pixelToArgb(s, row[x]);
                else if (s.bpp == 16) argb = pixelToArgb(s, reinterpret_cast<const uint16_t*>(row)[x]);
                else if (s.bpp == 24) argb = (row[x*3+2] << 16) | (row[x*3+1] << 8) | row[x*3+0];
                else argb = reinterpret_cast<const uint32_t*>(row)[x];
                // Convert ARGB -> COLORREF (0x00BBGGRR)
                uint32_t cr = ((argb & 0xFF) << 16) | (argb & 0xFF00) | ((argb >> 16) & 0xFF);
                c.hleReturn(cr, 12);
                return;
            }
        }
        c.hleReturn(0, 12);
    });
    registerApi("gdi32.dll", "SetPixel", [this, getDcSurface](X86Cpu& c) {
        DDrawSurface s; bool bu = false; const uint32_t* pal = nullptr;
        int x = static_cast<int32_t>(c.arg(1)), y = static_cast<int32_t>(c.arg(2));
        uint32_t cr = c.arg(3);
        if (getDcSurface(c.arg(0), s, bu, pal) && x >= 0 && y >= 0 && x < s.width && y < s.height) {
            uint8_t* base = mem.ptr(s.guest_pixels, s.pixel_buf_size);
            if (base) {
                int ry = bu ? (s.height - 1 - y) : y;
                uint8_t* row = base + ry * s.pitch;
                uint32_t argb = 0xFF000000u | ((cr & 0xFF) << 16) | (cr & 0xFF00) | ((cr >> 16) & 0xFF);
                if (s.bpp == 16) reinterpret_cast<uint16_t*>(row)[x] = static_cast<uint16_t>(argbToPixel(s, argb));
                else if (s.bpp == 32) reinterpret_cast<uint32_t*>(row)[x] = argb & 0x00FFFFFFu;
            }
        }
        c.hleReturn(cr, 16);
    });
    registerApi("gdi32.dll", "Polyline", [this, getDcSurface](X86Cpu& c) {
        uint32_t hdc = c.arg(0), lppt = c.arg(1), cpt = c.arg(2);
        DDrawSurface s; bool bu = false; const uint32_t* pal = nullptr;
        if (lppt && cpt >= 2 && getDcSurface(hdc, s, bu, pal)) {
            uint8_t* base = mem.ptr(s.guest_pixels, s.pixel_buf_size);
            auto dcit = dcs.find(hdc);
            uint32_t cr = 0x00FFFFFFu;
            if (dcit != dcs.end() && dcit->second.selected_pen) {
                auto pit = gdi_objs.find(dcit->second.selected_pen);
                if (pit != gdi_objs.end()) cr = pit->second.color;
            }
            uint32_t argb = 0xFF000000u | ((cr & 0xFF) << 16) | (cr & 0xFF00) | ((cr >> 16) & 0xFF);
            uint32_t px = argbToPixel(s, argb);
            auto plot = [&](int x, int y) {
                if (!base || x < 0 || y < 0 || x >= s.width || y >= s.height) return;
                int ry = bu ? (s.height - 1 - y) : y;
                uint8_t* row = base + ry * s.pitch;
                if (s.bpp == 16) reinterpret_cast<uint16_t*>(row)[x] = static_cast<uint16_t>(px);
                else if (s.bpp == 32) reinterpret_cast<uint32_t*>(row)[x] = argb & 0x00FFFFFFu;
                else if (s.bpp == 24) { row[x*3]=argb&0xFF; row[x*3+1]=(argb>>8)&0xFF; row[x*3+2]=(argb>>16)&0xFF; }
            };
            for (uint32_t i = 0; i + 1 < cpt; ++i) {
                int x0 = static_cast<int32_t>(mem.read32(lppt + i * 8));
                int y0 = static_cast<int32_t>(mem.read32(lppt + i * 8 + 4));
                int x1 = static_cast<int32_t>(mem.read32(lppt + (i + 1) * 8));
                int y1 = static_cast<int32_t>(mem.read32(lppt + (i + 1) * 8 + 4));
                int dx = std::abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
                int dy = -std::abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
                int err = dx + dy;
                while (true) {
                    plot(x0, y0);
                    if (x0 == x1 && y0 == y1) break;
                    int e2 = 2 * err;
                    if (e2 >= dy) { err += dy; x0 += sx; }
                    if (e2 <= dx) { err += dx; y0 += sy; }
                }
            }
        }
        c.hleReturn(1, 12);
    });
    registerApi("gdi32.dll", "TextOutA", [this, getDcSurface](X86Cpu& c) {
        // (hdc, x, y, lpString, c) -> 20 bytes
        uint32_t hdc = c.arg(0);
        int start_x = static_cast<int32_t>(c.arg(1));
        int start_y = static_cast<int32_t>(c.arg(2));
        uint32_t str_ptr = c.arg(3);
        int str_len = static_cast<int32_t>(c.arg(4));

        DDrawSurface s; bool bu = false; const uint32_t* pal = nullptr;
        auto dcit = dcs.find(hdc);
        if (dcit == dcs.end() || !str_ptr || str_len <= 0 || !font_renderer.isLoaded() || !getDcSurface(hdc, s, bu, pal)) {
            c.hleReturn(1, 20);
            return;
        }
        uint8_t* base = mem.ptr(s.guest_pixels, s.pixel_buf_size);
        const uint8_t* raw_str = mem.ptr(str_ptr, static_cast<uint32_t>(str_len));
        if (!base || !raw_str) { c.hleReturn(1, 20); return; }

        int font_h = 12;
        if (dcit->second.selected_font) {
            auto fit = gdi_objs.find(dcit->second.selected_font);
            if (fit != gdi_objs.end() && fit->second.font_height > 0) font_h = fit->second.font_height;
        }
        uint32_t cr = dcit->second.text_color;
        uint32_t fg_argb = 0xFF000000u | ((cr & 0xFF) << 16) | (cr & 0xFF00) | ((cr >> 16) & 0xFF);
        uint32_t fg_px = argbToPixel(s, fg_argb);

        // Remaster Item 11: detect currently hovered/selected trade good in MarketTrade tooltip
        // DH4PK draws Korean strings 1 character per TextOutA call, so accumulate chars on the same (hdc, y).
        if ((cr & 0x00FFFFFFu) == 0u && str_len >= 1 && str_len <= 24) {
            uint32_t top_win = mem.read32(0x0059DF88u + 0x10u);
            if (top_win && mem.isValidRange(top_win, 4) && mem.read32(top_win) == 0x0054E258u) {
                if (hdc != market_line_hdc || start_y != market_line_y ||
                    start_x < market_line_last_x || start_x > market_line_last_x + 28 ||
                    market_line_cp949.size() > 28) {
                    market_line_cp949.clear();
                    market_line_hdc = hdc;
                    market_line_y = start_y;
                }
                market_line_last_x = start_x;
                market_line_cp949.append(reinterpret_cast<const char*>(raw_str), static_cast<size_t>(str_len));
                const size_t cur_len = market_line_cp949.size();
                if (cur_len >= 2) {
                    for (int gid = 0; gid < 106; ++gid) {
                        uint32_t nptr = mem.read32(0x005B225Cu + static_cast<uint32_t>(gid) * 0x10u + 4u);
                        if (!nptr || !mem.isValidRange(nptr, static_cast<uint32_t>(cur_len + 1))) continue;
                        const uint8_t* gp = mem.ptr(nptr, static_cast<uint32_t>(cur_len + 1));
                        if (gp && gp[cur_len] == 0 &&
                            std::memcmp(gp, market_line_cp949.data(), cur_len) == 0) {
                            market_hovered_good_id = gid;
                            market_hovered_frame = frame_counter_;
                            break;
                        }
                    }
                }
            }
        }

        auto cps = decodeCp949(raw_str, static_cast<size_t>(str_len));
        int ascent = font_renderer.getAscent(font_h);
        int pen_x = start_x;
        int baseline_y = start_y + ascent;

        // Precomputed gamma-enhanced alpha LUT (gamma ~0.72) keeps 12..16px Korean Gothic strokes crisp & rich
        static const uint8_t* kAlphaLut = []() {
            static uint8_t lut[256];
            for (int i = 0; i < 256; ++i) {
                double n = static_cast<double>(i) / 255.0;
                int v = static_cast<int>(std::lround(std::pow(n, 0.72) * 255.0));
                lut[i] = static_cast<uint8_t>(v < 0 ? 0 : (v > 255 ? 255 : v));
            }
            return lut;
        }();
        const uint32_t fg_r = (fg_argb >> 16) & 0xFFu;
        const uint32_t fg_g = (fg_argb >> 8) & 0xFFu;
        const uint32_t fg_b = fg_argb & 0xFFu;
        const bool guard_ckey = s.has_src_ckey;

        for (uint32_t cp : cps) {
            const GlyphBitmap* g = font_renderer.getGlyph(cp, font_h);
            if (!g) continue;
            for (int gy = 0; gy < g->h; ++gy) {
                int dy = baseline_y + g->yoff + gy;
                if (dy < 0 || dy >= s.height) continue;
                int ry = bu ? (s.height - 1 - dy) : dy;
                uint8_t* row = base + ry * s.pitch;
                for (int gx = 0; gx < g->w; ++gx) {
                    uint8_t raw_a = g->alpha[static_cast<size_t>(gy * g->w + gx)];
                    if (raw_a < 18) continue;
                    int dx = pen_x + g->xoff + gx;
                    if (dx < 0 || dx >= s.width) continue;
                    uint32_t a = kAlphaLut[raw_a];

                    if (s.bpp == 16) {
                        uint16_t* dst = reinterpret_cast<uint16_t*>(row) + dx;
                        uint16_t bg_px = *dst;
                        if (guard_ckey && bg_px >= s.src_ckey_low && bg_px <= s.src_ckey_high) {
                            // Never fringe-blend into a transparent color-key pixel
                            if (raw_a >= 84) *dst = static_cast<uint16_t>(fg_px);
                            continue;
                        }
                        if (a >= 248) {
                            *dst = static_cast<uint16_t>(fg_px);
                        } else {
                            uint32_t bg_r = ((bg_px >> 11) & 0x1Fu) * 255u / 31u;
                            uint32_t bg_g = ((bg_px >> 5) & 0x3Fu) * 255u / 63u;
                            uint32_t bg_b = (bg_px & 0x1Fu) * 255u / 31u;
                            uint32_t inv = 255u - a;
                            uint32_t r = (fg_r * a + bg_r * inv + 127u) / 255u;
                            uint32_t gr = (fg_g * a + bg_g * inv + 127u) / 255u;
                            uint32_t b = (fg_b * a + bg_b * inv + 127u) / 255u;
                            *dst = static_cast<uint16_t>(((r >> 3) << 11) | ((gr >> 2) << 5) | (b >> 3));
                        }
                    } else if (s.bpp == 32) {
                        uint32_t* dst = reinterpret_cast<uint32_t*>(row) + dx;
                        if (a >= 248) {
                            *dst = fg_argb & 0x00FFFFFFu;
                        } else {
                            uint32_t bg = *dst;
                            uint32_t inv = 255u - a;
                            uint32_t r = (fg_r * a + ((bg >> 16) & 0xFFu) * inv + 127u) / 255u;
                            uint32_t gr = (fg_g * a + ((bg >> 8) & 0xFFu) * inv + 127u) / 255u;
                            uint32_t b = (fg_b * a + (bg & 0xFFu) * inv + 127u) / 255u;
                            *dst = (r << 16) | (gr << 8) | b;
                        }
                    } else if (s.bpp == 24) {
                        if (a >= 248) {
                            row[dx*3+0] = static_cast<uint8_t>(fg_b);
                            row[dx*3+1] = static_cast<uint8_t>(fg_g);
                            row[dx*3+2] = static_cast<uint8_t>(fg_r);
                        } else {
                            uint32_t inv = 255u - a;
                            row[dx*3+0] = static_cast<uint8_t>((fg_b * a + row[dx*3+0] * inv + 127u) / 255u);
                            row[dx*3+1] = static_cast<uint8_t>((fg_g * a + row[dx*3+1] * inv + 127u) / 255u);
                            row[dx*3+2] = static_cast<uint8_t>((fg_r * a + row[dx*3+2] * inv + 127u) / 255u);
                        }
                    } else if (s.bpp == 8) {
                        if (raw_a >= 104) row[dx] = static_cast<uint8_t>(fg_px);
                    }
                }
            }
            pen_x += g->advance;
        }
        if (dcit->second.ddraw_surface == primary_surface && primary_surface) {
            presentSurface(surfaces[primary_surface]);
        }
        c.hleReturn(1, 20);
    });
}

} // namespace dk4
