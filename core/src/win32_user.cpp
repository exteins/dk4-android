#include "dk4/win32_env.h"
#include <algorithm>
#include <cstdio>
#include <cstring>

namespace dk4 {

namespace {

// Minimal printf-style formatter for Win32 wsprintfA / wvsprintfA
std::string formatWin32Printf(const GuestMemory& mem, const std::string& fmt, uint32_t va_addr) {
    std::string out;
    uint32_t arg_ptr = va_addr;
    auto nextArg = [&]() -> uint32_t {
        uint32_t v = mem.read32(arg_ptr);
        arg_ptr += 4;
        return v;
    };

    for (size_t i = 0; i < fmt.size(); ) {
        if (fmt[i] != '%') {
            out.push_back(fmt[i++]);
            continue;
        }
        if (i + 1 < fmt.size() && fmt[i + 1] == '%') {
            out.push_back('%');
            i += 2;
            continue;
        }
        size_t start = i++;
        std::string spec = "%";
        while (i < fmt.size() && (fmt[i] == '-' || fmt[i] == '+' || fmt[i] == ' ' || fmt[i] == '#' || fmt[i] == '0')) {
            spec.push_back(fmt[i++]);
        }
        while (i < fmt.size() && fmt[i] >= '0' && fmt[i] <= '9') spec.push_back(fmt[i++]);
        if (i < fmt.size() && fmt[i] == '.') {
            spec.push_back(fmt[i++]);
            while (i < fmt.size() && fmt[i] >= '0' && fmt[i] <= '9') spec.push_back(fmt[i++]);
        }
        if (i < fmt.size() && (fmt[i] == 'l' || fmt[i] == 'h')) i++; // length modifier
        if (i >= fmt.size()) {
            out += fmt.substr(start);
            break;
        }
        char conv = fmt[i++];
        char buf[512];
        if (conv == 's' || conv == 'S') {
            uint32_t sp = nextArg();
            std::string s = sp ? mem.readCString(sp) : "(null)";
            spec.push_back('s');
            std::snprintf(buf, sizeof(buf), spec.c_str(), s.c_str());
            out += buf;
        } else if (conv == 'd' || conv == 'i') {
            spec.push_back('d');
            std::snprintf(buf, sizeof(buf), spec.c_str(), static_cast<int32_t>(nextArg()));
            out += buf;
        } else if (conv == 'u') {
            spec.push_back('u');
            std::snprintf(buf, sizeof(buf), spec.c_str(), nextArg());
            out += buf;
        } else if (conv == 'x' || conv == 'X' || conv == 'p') {
            spec.push_back(conv == 'p' ? 'X' : conv);
            std::snprintf(buf, sizeof(buf), spec.c_str(), nextArg());
            out += buf;
        } else if (conv == 'c' || conv == 'C') {
            spec.push_back('c');
            std::snprintf(buf, sizeof(buf), spec.c_str(), static_cast<int>(nextArg() & 0xFF));
            out += buf;
        } else {
            out.push_back(conv);
        }
    }
    return out;
}

} // namespace

void Win32Env::registerUserApis() {
    // --- Window Class & Creation ---
    registerApi("user32.dll", "RegisterClassA", [this](X86Cpu& c) {
        uint32_t wc_ptr = c.arg(0);
        if (!wc_ptr) { c.hleReturn(0, 4); return; }
        WindowClass wc;
        wc.style = mem.read32(wc_ptr + 0);
        wc.wndproc = mem.read32(wc_ptr + 4);
        wc.hinstance = mem.read32(wc_ptr + 16);
        wc.hicon = mem.read32(wc_ptr + 20);
        wc.hcursor = mem.read32(wc_ptr + 24);
        wc.hbr_bg = mem.read32(wc_ptr + 28);
        uint32_t name_ptr = mem.read32(wc_ptr + 36);
        wc.name = name_ptr ? toLower(mem.readCString(name_ptr)) : "default";
        wnd_classes[wc.name] = wc;
        std::printf("[USER32] RegisterClassA('%s', wndproc=0x%08X)\n", wc.name.c_str(), wc.wndproc);
        c.hleReturn(0xC001u, 4);
    });
    registerApi("user32.dll", "CreateWindowExA", [this](X86Cpu& c) {
        uint32_t ex_style = c.arg(0);
        std::string cls = c.arg(1) >= 0x10000u ? toLower(mem.readCString(c.arg(1))) : "";
        std::string title = c.arg(2) ? mem.readCString(c.arg(2)) : "";
        uint32_t style = c.arg(3);
        int32_t x = static_cast<int32_t>(c.arg(4));
        int32_t y = static_cast<int32_t>(c.arg(5));
        int32_t w = static_cast<int32_t>(c.arg(6));
        int32_t h = static_cast<int32_t>(c.arg(7));
        uint32_t hmenu = c.arg(9);
        uint32_t lpparam = c.arg(11);

        if (w <= 0 || w == static_cast<int32_t>(0x80000000u)) w = display_width;
        if (h <= 0 || h == static_cast<int32_t>(0x80000000u)) h = display_height;
        if (x == static_cast<int32_t>(0x80000000u)) x = 0;
        if (y == static_cast<int32_t>(0x80000000u)) y = 0;

        uint32_t hwnd = next_handle++;
        WindowObj win;
        win.hwnd = hwnd;
        win.class_name = cls;
        win.title = title;
        win.style = style;
        win.ex_style = ex_style;
        win.x = x; win.y = y; win.w = w; win.h = h;
        win.hmenu = hmenu;
        auto it = wnd_classes.find(cls);
        if (it != wnd_classes.end()) win.wndproc = it->second.wndproc;
        windows[hwnd] = win;
        if (main_hwnd == 0) main_hwnd = hwnd;

        std::printf("[USER32] CreateWindowExA(class='%s', title='%s', %dx%d) -> hwnd=0x%X (wndproc=0x%08X)\n",
                    cls.c_str(), title.c_str(), w, h, hwnd, win.wndproc);

        if (win.wndproc) {
            // Send WM_CREATE (0x0001) synchronously
            uint32_t cs = mem.alloc(48, 16, true);
            mem.write32(cs + 0, lpparam);
            mem.write32(cs + 16, static_cast<uint32_t>(h));
            mem.write32(cs + 20, static_cast<uint32_t>(w));
            c.callGuestStdcall(win.wndproc, {hwnd, 0x0001u, 0u, cs});
            mem.free(cs);
            // Send WM_SIZE (0x0005)
            c.callGuestStdcall(win.wndproc, {hwnd, 0x0005u, 0u, (static_cast<uint32_t>(h) << 16) | (static_cast<uint32_t>(w) & 0xFFFFu)});
            // Send WM_ACTIVATEAPP (0x001C, wParam=TRUE) so game knows it is active/focused!
            c.callGuestStdcall(win.wndproc, {hwnd, 0x001Cu, 1u, 0u});
            c.callGuestStdcall(win.wndproc, {hwnd, 0x0006u, 1u, 0u}); // WM_ACTIVATE
            c.callGuestStdcall(win.wndproc, {hwnd, 0x0007u, 0u, 0u}); // WM_SETFOCUS
        }
        c.hleReturn(hwnd, 48);
    });
    registerApi("user32.dll", "DestroyWindow", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0);
        auto it = windows.find(hwnd);
        if (it != windows.end() && it->second.wndproc) {
            c.callGuestStdcall(it->second.wndproc, {hwnd, 0x0002u, 0u, 0u}); // WM_DESTROY
        }
        windows.erase(hwnd);
        c.hleReturn(1, 4);
    });
    registerApi("user32.dll", "IsWindow", [this](X86Cpu& c) {
        c.hleReturn(windows.count(c.arg(0)) ? 1u : 0u, 4);
    });
    registerApi("user32.dll", "FindWindowA", [](X86Cpu& c) {
        c.hleReturn(0, 8); // no duplicate instance
    });
    registerApi("user32.dll", "ShowWindow", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0);
        auto it = windows.find(hwnd);
        if (it != windows.end()) {
            it->second.visible = (c.arg(1) != 0);
            if (it->second.visible) {
                it->second.needs_paint = true;
                postMessage(hwnd, 0x001Cu, 1u, 0u); // WM_ACTIVATEAPP
                postMessage(hwnd, 0x000Fu, 0u, 0u); // WM_PAINT
            }
        }
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "UpdateWindow", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0);
        auto it = windows.find(hwnd);
        if (it != windows.end() && it->second.wndproc && it->second.needs_paint) {
            it->second.needs_paint = false;
            c.callGuestStdcall(it->second.wndproc, {hwnd, 0x000Fu, 0u, 0u}); // WM_PAINT
        }
        c.hleReturn(1, 4);
    });
    registerApi("user32.dll", "BringWindowToTop", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("user32.dll", "SetFocus", [](X86Cpu& c) { c.hleReturn(c.arg(0), 4); });
    registerApi("user32.dll", "EnableWindow", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("user32.dll", "InvalidateRect", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        if (it != windows.end()) it->second.needs_paint = true;
        c.hleReturn(1, 12);
    });
    registerApi("user32.dll", "RedrawWindow", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        if (it != windows.end()) it->second.needs_paint = true;
        c.hleReturn(1, 16);
    });
    registerApi("user32.dll", "SetWindowPos", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0);
        uint32_t flags = c.arg(6);
        auto it = windows.find(hwnd);
        if (it != windows.end()) {
            if (!(flags & 2u)) { it->second.x = static_cast<int32_t>(c.arg(2)); it->second.y = static_cast<int32_t>(c.arg(3)); }
            if (!(flags & 1u)) { it->second.w = static_cast<int32_t>(c.arg(4)); it->second.h = static_cast<int32_t>(c.arg(5)); }
        }
        c.hleReturn(1, 28);
    });
    registerApi("user32.dll", "GetWindowLongA", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        int idx = static_cast<int>(c.arg(1));
        uint32_t v = 0;
        if (it != windows.end()) {
            if (idx == -16) v = it->second.style;
            else if (idx == -20) v = it->second.ex_style;
            else if (idx == -4) v = it->second.wndproc;
            else if (idx == -21) v = it->second.userdata;
        }
        c.hleReturn(v, 8);
    });
    registerApi("user32.dll", "SetWindowLongA", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        int idx = static_cast<int>(c.arg(1));
        uint32_t nv = c.arg(2);
        uint32_t old = 0;
        if (it != windows.end()) {
            if (idx == -16) { old = it->second.style; it->second.style = nv; }
            else if (idx == -20) { old = it->second.ex_style; it->second.ex_style = nv; }
            else if (idx == -4) { old = it->second.wndproc; it->second.wndproc = nv; }
            else if (idx == -21) { old = it->second.userdata; it->second.userdata = nv; }
        }
        c.hleReturn(old, 12);
    });

    // --- Rectangles & Metrics ---
    registerApi("user32.dll", "GetClientRect", [this](X86Cpu& c) {
        uint32_t rc = c.arg(1);
        int w = display_width, h = display_height;
        auto it = windows.find(c.arg(0));
        if (it != windows.end() && it->second.w > 0 && it->second.h > 0) {
            w = it->second.w; h = it->second.h;
        }
        if (rc) {
            mem.write32(rc + 0, 0); mem.write32(rc + 4, 0);
            mem.write32(rc + 8, static_cast<uint32_t>(w)); mem.write32(rc + 12, static_cast<uint32_t>(h));
        }
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "GetWindowRect", [this](X86Cpu& c) {
        uint32_t rc = c.arg(1);
        int x = 0, y = 0, w = display_width, h = display_height;
        auto it = windows.find(c.arg(0));
        if (it != windows.end()) { x = it->second.x; y = it->second.y; w = it->second.w; h = it->second.h; }
        if (rc) {
            mem.write32(rc + 0, static_cast<uint32_t>(x)); mem.write32(rc + 4, static_cast<uint32_t>(y));
            mem.write32(rc + 8, static_cast<uint32_t>(x + w)); mem.write32(rc + 12, static_cast<uint32_t>(y + h));
        }
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "SetRect", [this](X86Cpu& c) {
        uint32_t rc = c.arg(0);
        if (rc) {
            mem.write32(rc + 0, c.arg(1)); mem.write32(rc + 4, c.arg(2));
            mem.write32(rc + 8, c.arg(3)); mem.write32(rc + 12, c.arg(4));
        }
        c.hleReturn(1, 20);
    });
    registerApi("user32.dll", "AdjustWindowRectEx", [](X86Cpu& c) { c.hleReturn(1, 16); });
    registerApi("user32.dll", "ClientToScreen", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("user32.dll", "ScreenToClient", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("user32.dll", "GetSystemMetrics", [this](X86Cpu& c) {
        int idx = static_cast<int>(c.arg(0));
        uint32_t v = 0;
        if (idx == 0) v = static_cast<uint32_t>(display_width);  // SM_CXSCREEN
        else if (idx == 1) v = static_cast<uint32_t>(display_height); // SM_CYSCREEN
        else if (idx == 19) v = 1; // SM_MOUSEPRESENT
        else if (idx == 43) v = 2; // SM_CMOUSEBUTTONS
        c.hleReturn(v, 4);
    });
    registerApi("user32.dll", "SystemParametersInfoA", [](X86Cpu& c) { c.hleReturn(1, 16); });

    // --- Message Loop ---
    registerApi("user32.dll", "PeekMessageA", [this](X86Cpu& c) {
        uint32_t lpmsg = c.arg(0);
        uint32_t wremove = c.arg(4);
        if (!msg_queue.empty()) {
            WinMsg m = msg_queue.front();
            if (wremove & 1u) msg_queue.pop_front();
            if (lpmsg) {
                mem.write32(lpmsg + 0, m.hwnd);
                mem.write32(lpmsg + 4, m.msg);
                mem.write32(lpmsg + 8, m.wparam);
                mem.write32(lpmsg + 12, m.lparam);
                mem.write32(lpmsg + 16, m.time);
                mem.write32(lpmsg + 20, static_cast<uint32_t>(m.pt_x));
                mem.write32(lpmsg + 24, static_cast<uint32_t>(m.pt_y));
            }
            empty_peek_count = 0;
            c.hleReturn(1, 20);
            return;
        }
        if (quit_posted) {
            if (lpmsg) {
                mem.zeroBytes(lpmsg, 28);
                mem.write32(lpmsg + 4, 0x0012u); // WM_QUIT
                mem.write32(lpmsg + 8, quit_code);
            }
            c.hleReturn(1, 20);
            return;
        }
        // Yield cooperatively if game spins polling empty message queue
        empty_peek_count++;
        if (empty_peek_count >= 16) {
            c.yield_requested = true;
        }
        c.hleReturn(0, 20);
    });
    registerApi("user32.dll", "TranslateMessage", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("user32.dll", "TranslateAcceleratorA", [](X86Cpu& c) { c.hleReturn(0, 12); });
    registerApi("user32.dll", "DispatchMessageA", [this](X86Cpu& c) {
        uint32_t lpmsg = c.arg(0);
        uint32_t ret = 0;
        if (lpmsg) {
            uint32_t hwnd = mem.read32(lpmsg + 0);
            uint32_t msg  = mem.read32(lpmsg + 4);
            uint32_t wp   = mem.read32(lpmsg + 8);
            uint32_t lp   = mem.read32(lpmsg + 12);
            auto it = windows.find(hwnd ? hwnd : main_hwnd);
            if (it != windows.end() && it->second.wndproc) {
                ret = c.callGuestStdcall(it->second.wndproc, {it->second.hwnd, msg, wp, lp});
            }
        }
        c.hleReturn(ret, 4);
    });
    registerApi("user32.dll", "SendMessageA", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0), msg = c.arg(1), wp = c.arg(2), lp = c.arg(3);
        uint32_t ret = 0;
        auto it = windows.find(hwnd);
        if (it != windows.end() && it->second.wndproc) {
            ret = c.callGuestStdcall(it->second.wndproc, {hwnd, msg, wp, lp});
        }
        c.hleReturn(ret, 16);
    });
    registerApi("user32.dll", "DefWindowProcA", [](X86Cpu& c) {
        uint32_t msg = c.arg(1);
        if (msg == 0x0014u) { c.hleReturn(1, 16); return; } // WM_ERASEBKGND
        c.hleReturn(0, 16);
    });
    registerApi("user32.dll", "PostQuitMessage", [this](X86Cpu& c) {
        quit_posted = true;
        quit_code = c.arg(0);
        c.hleReturn(0, 4);
    });

    // --- Painting & DC ---
    registerApi("user32.dll", "GetDC", [this](X86Cpu& c) {
        uint32_t hdc = next_handle++;
        GdiDC dc;
        dc.hdc = hdc;
        dc.hwnd = c.arg(0);
        dc.ddraw_surface = primary_surface;
        dcs[hdc] = dc;
        c.hleReturn(hdc, 4);
    });
    registerApi("user32.dll", "ReleaseDC", [this](X86Cpu& c) {
        dcs.erase(c.arg(1));
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "BeginPaint", [this](X86Cpu& c) {
        uint32_t hwnd = c.arg(0), lpps = c.arg(1);
        uint32_t hdc = next_handle++;
        GdiDC dc;
        dc.hdc = hdc; dc.hwnd = hwnd; dc.ddraw_surface = primary_surface;
        dcs[hdc] = dc;
        if (lpps) {
            mem.zeroBytes(lpps, 64);
            mem.write32(lpps + 0, hdc);
            mem.write32(lpps + 4, 1);
            mem.write32(lpps + 16, static_cast<uint32_t>(display_width));
            mem.write32(lpps + 20, static_cast<uint32_t>(display_height));
        }
        c.hleReturn(hdc, 8);
    });
    registerApi("user32.dll", "EndPaint", [this](X86Cpu& c) {
        uint32_t lpps = c.arg(1);
        if (lpps) {
            uint32_t hdc = mem.read32(lpps + 0);
            presentWindowGdi(hdc);
            dcs.erase(hdc);
        }
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "FillRect", [this](X86Cpu& c) {
        uint32_t hdc = c.arg(0), lprc = c.arg(1), hbr = c.arg(2);
        auto dcit = dcs.find(hdc);
        if (dcit != dcs.end() && lprc) {
            int l = static_cast<int32_t>(mem.read32(lprc + 0));
            int t = static_cast<int32_t>(mem.read32(lprc + 4));
            int r = static_cast<int32_t>(mem.read32(lprc + 8));
            int b = static_cast<int32_t>(mem.read32(lprc + 12));
            uint32_t color = 0;
            auto bit = gdi_objs.find(hbr);
            if (bit != gdi_objs.end()) color = bit->second.color;
            if (dcit->second.ddraw_surface) {
                auto sit = surfaces.find(dcit->second.ddraw_surface);
                if (sit != surfaces.end()) {
                    uint32_t argb = 0xFF000000u | ((color & 0xFF) << 16) | (color & 0xFF00) | ((color >> 16) & 0xFF);
                    fillSurfaceRect(sit->second, l, t, r - l, b - t, argbToPixel(sit->second, argb));
                }
            }
        }
        c.hleReturn(1, 12);
    });

    // --- Input ---
    registerApi("user32.dll", "GetAsyncKeyState", [this](X86Cpu& c) {
        uint32_t vk = c.arg(0) & 0xFFu;
        uint16_t v = (key_state[vk] & 0x80) ? 0x8000u : 0u;
        if (key_edge[vk]) {
            v |= 0x0001u;
            key_edge[vk] = 0;
        }
        c.hleReturn(v, 4);
    });
    registerApi("user32.dll", "GetKeyState", [this](X86Cpu& c) {
        uint32_t vk = c.arg(0) & 0xFFu;
        uint16_t v = ((key_state[vk] & 0x80) ? 0x8000u : 0u) | (key_state[vk] & 0x01u);
        c.hleReturn(v, 4);
    });
    registerApi("user32.dll", "GetKeyboardState", [this](X86Cpu& c) {
        uint32_t p = c.arg(0);
        if (p) mem.writeBytes(p, key_state, 256);
        c.hleReturn(1, 4);
    });
    registerApi("user32.dll", "SetKeyboardState", [this](X86Cpu& c) {
        uint32_t p = c.arg(0);
        if (p) mem.readBytes(p, key_state, 256);
        c.hleReturn(1, 4);
    });
    registerApi("user32.dll", "GetCursorPos", [this](X86Cpu& c) {
        uint32_t p = c.arg(0);
        if (p) { mem.write32(p + 0, static_cast<uint32_t>(mouse_x)); mem.write32(p + 4, static_cast<uint32_t>(mouse_y)); }
        c.hleReturn(1, 4);
    });
    registerApi("user32.dll", "SetCursorPos", [this](X86Cpu& c) {
        mouse_x = static_cast<int32_t>(c.arg(0));
        mouse_y = static_cast<int32_t>(c.arg(1));
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "SwapMouseButton", [](X86Cpu& c) { c.hleReturn(0, 4); });

    // --- Cursors, Icons, Menus, Dialogs, Formatting ---
    registerApi("user32.dll", "LoadIconA", [](X86Cpu& c) { c.hleReturn(0x6001u, 8); });
    registerApi("user32.dll", "LoadCursorA", [](X86Cpu& c) { c.hleReturn(0x6002u, 8); });
    registerApi("user32.dll", "SetCursor", [](X86Cpu& c) { c.hleReturn(c.arg(0), 4); });
    registerApi("user32.dll", "LoadImageA", [this](X86Cpu& c) {
        // (hInst, name, type, cx, cy, fuLoad) -> 24 bytes
        uint32_t hinst = c.arg(0);
        uint32_t name = c.arg(1);
        uint32_t type = c.arg(2);
        uint32_t fuLoad = c.arg(5);
        if (type != 0) { // IMAGE_ICON / IMAGE_CURSOR
            c.hleReturn(0x6003u, 24);
            return;
        }
        auto loadDibBytes = [&](const uint8_t* dib, size_t dib_len, size_t bits_off_override) -> uint32_t {
            if (!dib || dib_len < 40) return 0;
            uint32_t biSize = 0; int32_t w = 0, h = 0; uint16_t bpp = 0; uint32_t clr_used = 0;
            std::memcpy(&biSize, dib + 0, 4);
            std::memcpy(&w, dib + 4, 4);
            std::memcpy(&h, dib + 8, 4);
            std::memcpy(&bpp, dib + 14, 2);
            std::memcpy(&clr_used, dib + 32, 4);
            if (biSize < 40 || w <= 0 || h == 0 || bpp == 0) return 0;
            bool top_down = (h < 0);
            if (h < 0) h = -h;
            int num_colors = 0;
            if (bpp <= 8) num_colors = (clr_used > 0 && clr_used <= 256) ? static_cast<int>(clr_used) : (1 << bpp);
            size_t pal_off = biSize;
            size_t bits_off = bits_off_override ? bits_off_override : (pal_off + static_cast<size_t>(num_colors) * 4);
            if (bits_off > dib_len) return 0;

            int pitch = ((w * bpp + 31) / 32) * 4;
            uint32_t buf_sz = static_cast<uint32_t>(pitch * h);
            uint32_t bits = mem.alloc(buf_sz ? buf_sz : 64, 16, true);
            if (!bits) return 0;
            size_t avail = std::min<size_t>(buf_sz, dib_len - bits_off);
            if (avail > 0) mem.writeBytes(bits, dib + bits_off, static_cast<uint32_t>(avail));

            uint32_t hbmp = next_handle++;
            GdiObject obj;
            obj.type = GdiObject::BITMAP;
            obj.width = w; obj.height = h; obj.bpp = bpp; obj.pitch = pitch;
            obj.top_down = top_down;
            obj.guest_bits = bits;
            for (int i = 0; i < num_colors && i < 256 && pal_off + static_cast<size_t>(i * 4 + 4) <= dib_len; ++i) {
                uint32_t q = 0;
                std::memcpy(&q, dib + pal_off + static_cast<size_t>(i * 4), 4);
                obj.palette[i] = 0xFF000000u | (q & 0x00FFFFFFu);
            }
            gdi_objs[hbmp] = obj;
            return hbmp;
        };

        if (fuLoad & 0x0010u) { // LR_LOADFROMFILE
            std::string wpath = name ? mem.readCString(name) : "";
            std::string host = resolveHostPath(wpath, false);
            if (host.empty()) {
                std::printf("[USER32] LoadImageA(file='%s') -> NOT FOUND\n", wpath.c_str());
                c.hleReturn(0, 24);
                return;
            }
            FILE* fp = std::fopen(host.c_str(), "rb");
            if (!fp) { c.hleReturn(0, 24); return; }
            std::fseek(fp, 0, SEEK_END);
            long fsz = std::ftell(fp);
            std::fseek(fp, 0, SEEK_SET);
            if (fsz < 54) { std::fclose(fp); c.hleReturn(0, 24); return; }
            std::vector<uint8_t> buf(static_cast<size_t>(fsz));
            size_t rd = std::fread(buf.data(), 1, buf.size(), fp);
            std::fclose(fp);
            if (rd < 54 || buf[0] != 'B' || buf[1] != 'M') { c.hleReturn(0, 24); return; }
            uint32_t bfOffBits = 0;
            std::memcpy(&bfOffBits, buf.data() + 10, 4);
            size_t rel_bits = (bfOffBits > 14 && bfOffBits < buf.size()) ? (bfOffBits - 14) : 0;
            uint32_t hbmp = loadDibBytes(buf.data() + 14, buf.size() - 14, rel_bits);
            std::printf("[USER32] LoadImageA(file='%s') -> hbmp=0x%X\n", wpath.c_str(), hbmp);
            c.hleReturn(hbmp, 24);
            return;
        }
        // Resource bitmap (RT_BITMAP = 2)
        if (LoadedModule* m = findModuleByHandle(hinst)) {
            std::string rname = (name >= 0x10000u) ? mem.readCString(name) : "";
            uint32_t va = 0, sz = 0;
            if (PeLoader::findResource(mem, *m, "", 2u, rname, name, va, sz)) {
                const uint8_t* p = mem.ptr(va, sz);
                uint32_t hbmp = loadDibBytes(p, sz, 0);
                if (hbmp) { c.hleReturn(hbmp, 24); return; }
            }
        }
        c.hleReturn(0, 24);
    });
    registerApi("user32.dll", "DrawIconEx", [](X86Cpu& c) { c.hleReturn(1, 36); });
    registerApi("user32.dll", "CreateMenu", [this](X86Cpu& c) { c.hleReturn(next_handle++, 0); });
    registerApi("user32.dll", "DestroyMenu", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("user32.dll", "AppendMenuA", [](X86Cpu& c) { c.hleReturn(1, 16); });
    registerApi("user32.dll", "GetMenu", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        c.hleReturn(it != windows.end() ? it->second.hmenu : 0u, 4);
    });
    registerApi("user32.dll", "SetMenu", [this](X86Cpu& c) {
        auto it = windows.find(c.arg(0));
        if (it != windows.end()) it->second.hmenu = c.arg(1);
        c.hleReturn(1, 8);
    });
    registerApi("user32.dll", "DrawMenuBar", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("user32.dll", "WinHelpA", [](X86Cpu& c) { c.hleReturn(1, 16); });

    registerApi("user32.dll", "MessageBoxA", [this](X86Cpu& c) {
        std::string text = c.arg(1) ? mem.readCString(c.arg(1)) : "";
        std::string caption = c.arg(2) ? mem.readCString(c.arg(2)) : "";
        std::printf("[MessageBoxA] '%s': %s (type=0x%X)\n", caption.c_str(), text.c_str(), c.arg(3));
        c.hleReturn(1, 16); // IDOK
    });
    registerApi("user32.dll", "DialogBoxParamA", [](X86Cpu& c) {
        std::printf("[USER32] DialogBoxParamA(template=0x%X) -> returning IDOK (1)\n", c.arg(1));
        c.hleReturn(1, 20); // IDOK
    });
    registerApi("user32.dll", "EndDialog", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("user32.dll", "GetDlgItem", [](X86Cpu& c) { c.hleReturn(0x6100u, 8); });
    registerApi("user32.dll", "SetDlgItemTextA", [](X86Cpu& c) { c.hleReturn(1, 12); });
    registerApi("user32.dll", "CheckDlgButton", [](X86Cpu& c) { c.hleReturn(1, 12); });
    registerApi("user32.dll", "CheckRadioButton", [](X86Cpu& c) { c.hleReturn(1, 16); });
    registerApi("user32.dll", "IsDlgButtonChecked", [](X86Cpu& c) { c.hleReturn(0, 8); });

    // NOTE: wsprintfA is CDECL! Caller cleans stack (arg_bytes = 0)
    registerApi("user32.dll", "wsprintfA", [this](X86Cpu& c) {
        uint32_t dst = c.arg(0);
        std::string fmt = mem.readCString(c.arg(1));
        std::string res = formatWin32Printf(mem, fmt, c.regs[ESP] + 12u);
        mem.writeCString(dst, res);
        c.hleReturn(static_cast<uint32_t>(res.size()), 0);
    });
    // NOTE: wvsprintfA is STDCALL (3 args = 12 bytes)!
    registerApi("user32.dll", "wvsprintfA", [this](X86Cpu& c) {
        uint32_t dst = c.arg(0);
        std::string fmt = mem.readCString(c.arg(1));
        uint32_t valist = c.arg(2);
        std::string res = formatWin32Printf(mem, fmt, valist);
        mem.writeCString(dst, res);
        c.hleReturn(static_cast<uint32_t>(res.size()), 12);
    });

    // =========================================================================
    // DINPUT.dll (Minimal stub returning 0 joysticks so keyboard/mouse win32 path runs)
    // =========================================================================
    registerApi("dinput.dll", "DirectInputCreateA", [this](X86Cpu& c) {
        uint32_t ppdi = c.arg(2);
        if (ppdi && di_vtable) {
            uint32_t obj = createComObject(di_vtable, next_com_id++);
            mem.write32(ppdi, obj);
            c.hleReturn(0, 16); // DI_OK
        } else {
            c.hleReturn(0x80004005u, 16);
        }
    });
}

} // namespace dk4
