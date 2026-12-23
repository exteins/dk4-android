#include "dk4/win32_env.h"
#include <algorithm>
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
constexpr uint32_t DDBLTFAST_SRCCOLORKEY = 0x00000010u;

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
        bool is555 = (s.g_mask == 0x03E0u);
        uint32_t r = is555 ? (((raw >> 10) & 0x1F) * 255 / 31) : (((raw >> 11) & 0x1F) * 255 / 31);
        uint32_t g = is555 ? (((raw >> 5) & 0x1F) * 255 / 31)  : (((raw >> 5) & 0x3F) * 255 / 63);
        uint32_t b = (raw & 0x1F) * 255 / 31;
        return 0xFF000000u | (r << 16) | (g << 8) | b;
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
        // Reject Direct3D texture interfaces if 3dRendering=0, accept Surface interfaces
        if (d1 == 0x2CDCD9E0u || d1 == 0x93281502u) { // IDirect3DTexture / 2
            if (ppv) mem.write32(ppv, 0);
            c.hleReturn(DDERR_NOINTERFACE, 12);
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
    // IDirect3DViewport3, IDirect3DDevice3, IDirect3D3 minimal stubs (for 2D fallback init)
    // =========================================================================
    auto d3dOk = [&](const char* name, uint32_t arg_bytes) {
        return registerComStub(name, [arg_bytes](X86Cpu& c) { c.hleReturn(DD_OK, arg_bytes); });
    };
    d3dvp3_vtable = allocVtable({
        d3dOk("ID3DVP3::QI", 12), d3dOk("ID3DVP3::AddRef", 4), d3dOk("ID3DVP3::Rel", 4),
        d3dOk("ID3DVP3::Init", 8), d3dOk("ID3DVP3::GetVP", 8), d3dOk("ID3DVP3::SetVP", 8),
        d3dOk("ID3DVP3::Transform", 20), d3dOk("ID3DVP3::LightElem", 12),
        d3dOk("ID3DVP3::SetBg", 8), d3dOk("ID3DVP3::GetBg", 12),
        d3dOk("ID3DVP3::SetBgD", 8), d3dOk("ID3DVP3::GetBgD", 12), d3dOk("ID3DVP3::Clear", 16),
        d3dOk("ID3DVP3::AddLight", 8), d3dOk("ID3DVP3::DelLight", 8), d3dOk("ID3DVP3::NextLight", 16),
        d3dOk("ID3DVP3::GetVP2", 8), d3dOk("ID3DVP3::SetVP2", 8),
        d3dOk("ID3DVP3::SetBgD2", 8), d3dOk("ID3DVP3::GetBgD2", 12), d3dOk("ID3DVP3::Clear2", 28)
    });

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
    d3ddev3_vtable = allocVtable({
        d3dOk("ID3DDev3::QI", 12), d3dOk("ID3DDev3::AddRef", 4), d3dOk("ID3DDev3::Rel", 4),
        d3ddev_getcaps, d3dOk("ID3DDev3::GetStats", 8),
        d3dOk("ID3DDev3::AddVP", 8), d3dOk("ID3DDev3::DelVP", 8), d3dOk("ID3DDev3::NextVP", 16),
        d3ddev_enumtex, d3dOk("ID3DDev3::BeginScene", 4), d3dOk("ID3DDev3::EndScene", 4),
        d3dOk("ID3DDev3::GetD3D", 8), d3dOk("ID3DDev3::SetCurVP", 8), d3dOk("ID3DDev3::GetCurVP", 8),
        d3dOk("ID3DDev3::SetRT", 12), d3dOk("ID3DDev3::GetRT", 8),
        d3dOk("ID3DDev3::Begin", 16), d3dOk("ID3DDev3::BeginIdx", 24),
        d3dOk("ID3DDev3::Vertex", 8), d3dOk("ID3DDev3::Index", 8), d3dOk("ID3DDev3::End", 8),
        d3dOk("ID3DDev3::GetRS", 12), d3dOk("ID3DDev3::SetRS", 12),
        d3dOk("ID3DDev3::GetLS", 12), d3dOk("ID3DDev3::SetLS", 12),
        d3dOk("ID3DDev3::SetTr", 12), d3dOk("ID3DDev3::GetTr", 12), d3dOk("ID3DDev3::MulTr", 12),
        d3dOk("ID3DDev3::DrawPrim", 24), d3dOk("ID3DDev3::DrawIdxPrim", 32),
        d3dOk("ID3DDev3::SetClip", 8), d3dOk("ID3DDev3::GetClip", 8),
        d3dOk("ID3DDev3::DrawPrimS", 24), d3dOk("ID3DDev3::DrawIdxPrimS", 32),
        d3dOk("ID3DDev3::DrawPrimVB", 24), d3dOk("ID3DDev3::DrawIdxPrimVB", 24),
        d3dOk("ID3DDev3::CompSphere", 20),
        d3dOk("ID3DDev3::GetTex", 12), d3dOk("ID3DDev3::SetTex", 12),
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
        if (c.arg(1)) mem.write32(c.arg(1), obj);
        c.hleReturn(DD_OK, 12);
    });
    uint32_t d3d3_createdev = registerComStub("ID3D3::CreateDevice", [this](X86Cpu& c) {
        uint32_t obj = createComObject(d3ddev3_vtable, next_com_id++);
        if (c.arg(3)) mem.write32(c.arg(3), obj);
        std::printf("[D3D3] CreateDevice -> 0x%08X\n", obj);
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
        if (!dbase || !sbase || dw <= 0 || dh <= 0 || sw <= 0 || sh <= 0) return;

        for (int y = 0; y < dh; ++y) {
            int ty = dy + y;
            if (ty < 0 || ty >= dst.height) continue;
            int cy = sy + (y * sh) / dh;
            if (cy < 0 || cy >= src.height) continue;
            int drow_idx = d_bu ? (dst.height - 1 - ty) : ty;
            int srow_idx = s_bu ? (src.height - 1 - cy) : cy;
            uint8_t* drow = dbase + drow_idx * dst.pitch;
            const uint8_t* srow = sbase + srow_idx * src.pitch;

            for (int x = 0; x < dw; ++x) {
                int tx = dx + x;
                if (tx < 0 || tx >= dst.width) continue;
                int cx = sx + (x * sw) / dw;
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

        auto cps = decodeCp949(raw_str, static_cast<size_t>(str_len));
        int ascent = font_renderer.getAscent(font_h);
        int pen_x = start_x;
        int baseline_y = start_y + ascent;

        for (uint32_t cp : cps) {
            const GlyphBitmap* g = font_renderer.getGlyph(cp, font_h);
            if (!g) continue;
            for (int gy = 0; gy < g->h; ++gy) {
                int dy = baseline_y + g->yoff + gy;
                if (dy < 0 || dy >= s.height) continue;
                int ry = bu ? (s.height - 1 - dy) : dy;
                uint8_t* row = base + ry * s.pitch;
                for (int gx = 0; gx < g->w; ++gx) {
                    uint8_t a = g->alpha[static_cast<size_t>(gy * g->w + gx)];
                    if (a < 96) continue; // crisp 90s pixel threshold
                    int dx = pen_x + g->xoff + gx;
                    if (dx < 0 || dx >= s.width) continue;
                    if (s.bpp == 16) reinterpret_cast<uint16_t*>(row)[dx] = static_cast<uint16_t>(fg_px);
                    else if (s.bpp == 32) reinterpret_cast<uint32_t*>(row)[dx] = fg_argb & 0x00FFFFFFu;
                    else if (s.bpp == 24) {
                        row[dx*3+0] = static_cast<uint8_t>(fg_argb & 0xFF);
                        row[dx*3+1] = static_cast<uint8_t>((fg_argb >> 8) & 0xFF);
                        row[dx*3+2] = static_cast<uint8_t>((fg_argb >> 16) & 0xFF);
                    } else if (s.bpp == 8) {
                        row[dx] = static_cast<uint8_t>(fg_px);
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
