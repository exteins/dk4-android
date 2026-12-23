#include "dk4/win32_env.h"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <sys/stat.h>

namespace dk4 {

void Win32Env::registerKernelApis() {
    // --- Version & System Info ---
    registerApi("kernel32.dll", "GetVersion", [](X86Cpu& c) {
        // Windows 98 / Win2000 compatible: major=4, minor=10, build=2222 -> 0x08AE0A04 (or NT 5.0: 0x08930005)
        c.hleReturn(0x08930005u, 0);
    });
    registerApi("kernel32.dll", "GetVersionExA", [this](X86Cpu& c) {
        uint32_t ptr = c.arg(0);
        if (ptr) {
            mem.write32(ptr + 4, 5);    // dwMajorVersion = 5 (Win2000)
            mem.write32(ptr + 8, 0);    // dwMinorVersion = 0
            mem.write32(ptr + 12, 2195);// dwBuildNumber
            mem.write32(ptr + 16, 2);   // VER_PLATFORM_WIN32_NT
            mem.writeCString(ptr + 20, "", 128);
        }
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "GetCommandLineA", [this](X86Cpu& c) {
        c.hleReturn(cmdline_va, 0);
    });
    registerApi("kernel32.dll", "GetStartupInfoA", [this](X86Cpu& c) {
        uint32_t ptr = c.arg(0);
        if (ptr) {
            mem.zeroBytes(ptr, 68);
            mem.write32(ptr + 0, 68);
        }
        c.hleReturn(0, 4);
    });
    registerApi("kernel32.dll", "GetEnvironmentStrings", [this](X86Cpu& c) {
        c.hleReturn(env_a_va, 0);
    });
    registerApi("kernel32.dll", "GetEnvironmentStringsW", [this](X86Cpu& c) {
        c.hleReturn(env_w_va, 0);
    });
    registerApi("kernel32.dll", "FreeEnvironmentStringsA", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("kernel32.dll", "FreeEnvironmentStringsW", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("kernel32.dll", "SetEnvironmentVariableA", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("kernel32.dll", "SetConsoleCtrlHandler", [](X86Cpu& c) { c.hleReturn(1, 8); });
    registerApi("kernel32.dll", "SetHandleCount", [](X86Cpu& c) { c.hleReturn(c.arg(0), 4); });
    registerApi("kernel32.dll", "GetStdHandle", [](X86Cpu& c) {
        uint32_t n = c.arg(0);
        if (n == 0xFFFFFFF6u) c.hleReturn(0x10, 4);
        else if (n == 0xFFFFFFF5u) c.hleReturn(0x11, 4);
        else if (n == 0xFFFFFFF4u) c.hleReturn(0x12, 4);
        else c.hleReturn(0xFFFFFFFFu, 4);
    });
    registerApi("kernel32.dll", "GetFileType", [](X86Cpu& c) {
        uint32_t h = c.arg(0);
        if (h == 0x10 || h == 0x11 || h == 0x12) c.hleReturn(2, 4); // FILE_TYPE_CHAR
        else c.hleReturn(1, 4); // FILE_TYPE_DISK
    });
    registerApi("kernel32.dll", "GetCurrentProcess", [](X86Cpu& c) { c.hleReturn(0xFFFFFFFFu, 0); });
    registerApi("kernel32.dll", "GetCurrentProcessId", [](X86Cpu& c) { c.hleReturn(0x1000u, 0); });
    registerApi("kernel32.dll", "GetCurrentThreadId", [](X86Cpu& c) { c.hleReturn(0x1004u, 0); });
    registerApi("kernel32.dll", "GetLastError", [this](X86Cpu& c) { c.hleReturn(last_error, 0); });
    registerApi("kernel32.dll", "SetLastError", [this](X86Cpu& c) { last_error = c.arg(0); c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "ExitProcess", [this](X86Cpu& c) {
        exit_code_ = c.arg(0);
        process_exited_ = true;
        c.halted = true;
        c.hleReturn(0, 4);
    });
    registerApi("kernel32.dll", "TerminateProcess", [this](X86Cpu& c) {
        exit_code_ = c.arg(1);
        process_exited_ = true;
        c.halted = true;
        c.hleReturn(1, 8);
    });
    registerApi("kernel32.dll", "OutputDebugStringA", [this](X86Cpu& c) {
        std::string s = mem.readCString(c.arg(0));
        std::printf("[ODS] %s\n", s.c_str());
        c.hleReturn(0, 4);
    });
    registerApi("kernel32.dll", "SetUnhandledExceptionFilter", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "UnhandledExceptionFilter", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("kernel32.dll", "RaiseException", [](X86Cpu& c) {
        c.raiseFault("Guest called RaiseException");
        c.hleReturn(0, 16);
    });
    registerApi("kernel32.dll", "RtlUnwind", [](X86Cpu& c) { c.hleReturn(0, 16); });

    // --- Heap & Virtual Memory ---
    registerApi("kernel32.dll", "HeapCreate", [this](X86Cpu& c) {
        uint32_t h = next_handle++;
        heaps[h] = h;
        c.hleReturn(h, 12);
    });
    registerApi("kernel32.dll", "HeapDestroy", [this](X86Cpu& c) {
        heaps.erase(c.arg(0));
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "HeapAlloc", [this](X86Cpu& c) {
        uint32_t flags = c.arg(1);
        uint32_t bytes = c.arg(2);
        bool zero = (flags & 0x08u) != 0; // HEAP_ZERO_MEMORY
        uint32_t p = mem.alloc(bytes, 16, zero);
        c.hleReturn(p, 12);
    });
    registerApi("kernel32.dll", "HeapReAlloc", [this](X86Cpu& c) {
        uint32_t flags = c.arg(1);
        uint32_t ptr = c.arg(2);
        uint32_t bytes = c.arg(3);
        uint32_t p = mem.realloc(ptr, bytes, (flags & 0x08u) != 0);
        c.hleReturn(p, 16);
    });
    registerApi("kernel32.dll", "HeapFree", [this](X86Cpu& c) {
        mem.free(c.arg(2));
        c.hleReturn(1, 12);
    });
    registerApi("kernel32.dll", "HeapSize", [this](X86Cpu& c) {
        c.hleReturn(mem.blockSize(c.arg(2)), 12);
    });
    registerApi("kernel32.dll", "VirtualAlloc", [this](X86Cpu& c) {
        uint32_t lpAddr = c.arg(0);
        uint32_t dwSize = c.arg(1);
        uint32_t flAllocType = c.arg(2);
        // If committing inside an already-reserved region, just return lpAddr
        if (lpAddr != 0 && !(flAllocType & 0x2000u) && mem.isValidRange(lpAddr, dwSize)) {
            c.hleReturn(lpAddr, 16);
            return;
        }
        uint32_t p = mem.alloc(dwSize ? dwSize : 4096, 4096, true);
        c.hleReturn(p, 16);
    });
    registerApi("kernel32.dll", "VirtualFree", [this](X86Cpu& c) {
        uint32_t lpAddr = c.arg(0);
        uint32_t dwFreeType = c.arg(2);
        if (dwFreeType & 0x8000u) mem.free(lpAddr); // MEM_RELEASE
        c.hleReturn(1, 12);
    });
    registerApi("kernel32.dll", "IsBadReadPtr", [this](X86Cpu& c) {
        c.hleReturn(mem.isValidRange(c.arg(0), c.arg(1)) ? 0u : 1u, 8);
    });
    registerApi("kernel32.dll", "IsBadWritePtr", [this](X86Cpu& c) {
        c.hleReturn(mem.isValidRange(c.arg(0), c.arg(1)) ? 0u : 1u, 8);
    });
    registerApi("kernel32.dll", "IsBadCodePtr", [this](X86Cpu& c) {
        uint32_t p = c.arg(0);
        bool ok = mem.isValidRange(p, 1) || (p >= HLE_TRAMPOLINE_BASE && p < HLE_TRAMPOLINE_END);
        c.hleReturn(ok ? 0u : 1u, 4);
    });

    // --- TLS & Sync (single-threaded) ---
    registerApi("kernel32.dll", "TlsAlloc", [this](X86Cpu& c) {
        uint32_t idx = next_tls_index++;
        tls_slots[idx] = 0;
        c.hleReturn(idx, 0);
    });
    registerApi("kernel32.dll", "TlsFree", [this](X86Cpu& c) {
        tls_slots.erase(c.arg(0));
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "TlsGetValue", [this](X86Cpu& c) {
        auto it = tls_slots.find(c.arg(0));
        c.hleReturn(it != tls_slots.end() ? it->second : 0u, 4);
    });
    registerApi("kernel32.dll", "TlsSetValue", [this](X86Cpu& c) {
        tls_slots[c.arg(0)] = c.arg(1);
        c.hleReturn(1, 8);
    });
    registerApi("kernel32.dll", "InitializeCriticalSection", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "DeleteCriticalSection", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "EnterCriticalSection", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "LeaveCriticalSection", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "CreateMutexA", [this](X86Cpu& c) {
        std::string nm = c.arg(2) ? mem.readCString(c.arg(2)) : "";
        for (const auto& kv : mutexes) {
            if (!nm.empty() && kv.second == nm) {
                last_error = 183; // ERROR_ALREADY_EXISTS
                c.hleReturn(kv.first, 12);
                return;
            }
        }
        uint32_t h = next_handle++;
        mutexes[h] = nm;
        last_error = 0;
        c.hleReturn(h, 12);
    });
    registerApi("kernel32.dll", "OpenMutexA", [this](X86Cpu& c) {
        std::string nm = c.arg(2) ? mem.readCString(c.arg(2)) : "";
        for (const auto& kv : mutexes) {
            if (!nm.empty() && kv.second == nm) {
                c.hleReturn(kv.first, 12);
                return;
            }
        }
        last_error = 2; // ERROR_FILE_NOT_FOUND
        c.hleReturn(0, 12);
    });

    // --- Modules & Resources ---
    registerApi("kernel32.dll", "GetModuleHandleA", [this](X86Cpu& c) {
        uint32_t name_ptr = c.arg(0);
        if (name_ptr == 0) {
            c.hleReturn(main_mod_ ? main_mod_->image_base : 0x00400000u, 4);
            return;
        }
        std::string nm = toLower(mem.readCString(name_ptr));
        if (nm.find('.') == std::string::npos) nm += ".dll";
        for (const auto& m : modules) {
            if (m.name == nm) { c.hleReturn(m.image_base, 4); return; }
        }
        auto it = fake_dll_handles.find(nm);
        if (it != fake_dll_handles.end()) { c.hleReturn(it->second, 4); return; }
        c.hleReturn(0, 4);
    });
    registerApi("kernel32.dll", "GetModuleFileNameA", [this](X86Cpu& c) {
        uint32_t hmod = c.arg(0);
        uint32_t buf = c.arg(1);
        uint32_t sz = c.arg(2);
        std::string path = "C:\\DH4PK\\DH4PK.exe";
        if (LoadedModule* m = findModuleByHandle(hmod)) {
            path = "C:\\DH4PK\\" + m->name;
        }
        mem.writeCString(buf, path, sz);
        c.hleReturn(static_cast<uint32_t>(std::min<size_t>(path.size(), sz > 0 ? sz - 1 : 0)), 12);
    });
    registerApi("kernel32.dll", "LoadLibraryA", [this](X86Cpu& c) {
        std::string name = mem.readCString(c.arg(0));
        uint32_t h = loadGuestDll(name);
        c.hleReturn(h, 4);
    });
    registerApi("kernel32.dll", "FreeLibrary", [](X86Cpu& c) { c.hleReturn(1, 4); });
    registerApi("kernel32.dll", "GetProcAddress", [this](X86Cpu& c) {
        uint32_t hmod = c.arg(0);
        uint32_t proc = c.arg(1);
        bool is_ord = (proc < 0x10000u);
        std::string fn = is_ord ? ("#" + std::to_string(proc)) : mem.readCString(proc);

        // 1. Real loaded guest module (e.g. World0.dll, World1.dll)
        if (LoadedModule* m = findModuleByHandle(hmod)) {
            if (is_ord) {
                auto it = m->exports_by_ordinal.find(static_cast<uint16_t>(proc));
                c.hleReturn(it != m->exports_by_ordinal.end() ? it->second : 0u, 8);
            } else {
                auto it = m->exports_by_name.find(fn);
                c.hleReturn(it != m->exports_by_name.end() ? it->second : 0u, 8);
            }
            return;
        }
        // 2. Fake HLE DLL handle
        for (const auto& kv : fake_dll_handles) {
            if (kv.second == hmod) {
                // Only return DirectDrawCreate / DirectDrawCreateEx / known APIs
                uint32_t stub = resolveImport(kv.first, fn, is_ord ? static_cast<uint16_t>(proc) : 0);
                c.hleReturn(stub, 8);
                return;
            }
        }
        c.hleReturn(0, 8);
    });
    registerApi("kernel32.dll", "FindResourceA", [this](X86Cpu& c) {
        uint32_t hmod = c.arg(0);
        uint32_t name = c.arg(1);
        uint32_t type = c.arg(2);
        LoadedModule* m = findModuleByHandle(hmod);
        if (!m) { c.hleReturn(0, 12); return; }
        std::string tname = (type >= 0x10000u) ? mem.readCString(type) : "";
        std::string rname = (name >= 0x10000u) ? mem.readCString(name) : "";
        uint32_t va = 0, sz = 0;
        if (PeLoader::findResource(mem, *m, tname, type, rname, name, va, sz)) {
            // Encode handle pointing to a tiny {va, sz} struct in guest memory or return va directly
            c.hleReturn(va, 12);
        } else {
            c.hleReturn(0, 12);
        }
    });
    registerApi("kernel32.dll", "LoadResource", [](X86Cpu& c) {
        c.hleReturn(c.arg(1), 8); // HRSRC == VA
    });
    registerApi("kernel32.dll", "LockResource", [](X86Cpu& c) {
        c.hleReturn(c.arg(0), 4);
    });

    // --- File I/O & Virtual Filesystem ---
    registerApi("kernel32.dll", "CreateFileA", [this](X86Cpu& c) {
        std::string win_path = mem.readCString(c.arg(0));
        uint32_t access = c.arg(1);
        uint32_t disp = c.arg(4);
        bool want_write = (access & 0x40000000u) != 0; // GENERIC_WRITE
        bool create_new = (disp == 1 || disp == 2 || disp == 4); // CREATE_NEW, CREATE_ALWAYS, OPEN_ALWAYS

        std::string host = resolveHostPath(win_path, want_write || create_new);
        if (host.empty()) {
            last_error = 2; // ERROR_FILE_NOT_FOUND
            c.hleReturn(0xFFFFFFFFu, 28);
            return;
        }
        const char* mode = "rb";
        if (want_write) {
            if (disp == 2) mode = "w+b"; // CREATE_ALWAYS
            else {
                struct stat st{};
                if (stat(host.c_str(), &st) == 0) mode = "r+b";
                else if (create_new) mode = "w+b";
                else { last_error = 2; c.hleReturn(0xFFFFFFFFu, 28); return; }
            }
        }
        FILE* fp = std::fopen(host.c_str(), mode);
        if (!fp) {
            last_error = 2;
            c.hleReturn(0xFFFFFFFFu, 28);
            return;
        }
        std::fseek(fp, 0, SEEK_END);
        uint32_t sz = static_cast<uint32_t>(std::ftell(fp));
        std::fseek(fp, 0, SEEK_SET);

        uint32_t h = next_handle++;
        files[h] = FileObj{fp, host, sz};
        last_error = 0;
        c.hleReturn(h, 28);
    });
    registerApi("kernel32.dll", "ReadFile", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        uint32_t buf = c.arg(1);
        uint32_t n = c.arg(2);
        uint32_t out_read = c.arg(3);
        auto it = files.find(h);
        if (it == files.end() || !it->second.fp) { c.hleReturn(0, 20); return; }
        uint8_t* dst = mem.ptr(buf, n);
        if (!dst && n > 0) { c.hleReturn(0, 20); return; }
        size_t got = (n > 0) ? std::fread(dst, 1, n, it->second.fp) : 0;
        if (out_read) mem.write32(out_read, static_cast<uint32_t>(got));
        c.hleReturn(1, 20);
    });
    registerApi("kernel32.dll", "WriteFile", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        uint32_t buf = c.arg(1);
        uint32_t n = c.arg(2);
        uint32_t out_written = c.arg(3);
        if (h == 0x11 || h == 0x12) {
            if (out_written) mem.write32(out_written, n);
            c.hleReturn(1, 20);
            return;
        }
        auto it = files.find(h);
        if (it == files.end() || !it->second.fp) { c.hleReturn(0, 20); return; }
        const uint8_t* src = mem.ptr(buf, n);
        if (!src && n > 0) { c.hleReturn(0, 20); return; }
        size_t wrote = (n > 0) ? std::fwrite(src, 1, n, it->second.fp) : 0;
        std::fflush(it->second.fp);
        if (out_written) mem.write32(out_written, static_cast<uint32_t>(wrote));
        c.hleReturn(1, 20);
    });
    registerApi("kernel32.dll", "SetFilePointer", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        int32_t dist = static_cast<int32_t>(c.arg(1));
        uint32_t high_ptr = c.arg(2);
        uint32_t method = c.arg(3);
        auto it = files.find(h);
        if (it == files.end() || !it->second.fp) { c.hleReturn(0xFFFFFFFFu, 16); return; }
        int origin = (method == 1) ? SEEK_CUR : (method == 2 ? SEEK_END : SEEK_SET);
        if (std::fseek(it->second.fp, dist, origin) != 0) { c.hleReturn(0xFFFFFFFFu, 16); return; }
        long pos = std::ftell(it->second.fp);
        if (high_ptr) mem.write32(high_ptr, 0);
        c.hleReturn(static_cast<uint32_t>(pos), 16);
    });
    registerApi("kernel32.dll", "GetFileSize", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        uint32_t high_ptr = c.arg(1);
        auto it = files.find(h);
        if (it == files.end() || !it->second.fp) { c.hleReturn(0xFFFFFFFFu, 8); return; }
        long cur = std::ftell(it->second.fp);
        std::fseek(it->second.fp, 0, SEEK_END);
        long sz = std::ftell(it->second.fp);
        std::fseek(it->second.fp, cur, SEEK_SET);
        if (high_ptr) mem.write32(high_ptr, 0);
        c.hleReturn(static_cast<uint32_t>(sz), 8);
    });
    registerApi("kernel32.dll", "GetFileTime", [this](X86Cpu& c) {
        uint32_t ft1 = c.arg(1), ft2 = c.arg(2), ft3 = c.arg(3);
        if (ft1) mem.write64(ft1, 126000000000000000ull);
        if (ft2) mem.write64(ft2, 126000000000000000ull);
        if (ft3) mem.write64(ft3, 126000000000000000ull);
        c.hleReturn(1, 16);
    });
    registerApi("kernel32.dll", "CreateFileMappingA", [this](X86Cpu& c) {
        uint32_t hfile = c.arg(0);
        uint32_t max_lo = c.arg(4);
        uint32_t sz = max_lo;
        if (sz == 0) {
            auto it = files.find(hfile);
            if (it != files.end() && it->second.fp) {
                long cur = std::ftell(it->second.fp);
                std::fseek(it->second.fp, 0, SEEK_END);
                sz = static_cast<uint32_t>(std::ftell(it->second.fp));
                std::fseek(it->second.fp, cur, SEEK_SET);
            }
        }
        uint32_t h = next_handle++;
        file_mappings[h] = FileMappingObj{hfile, sz, c.arg(5) ? mem.readCString(c.arg(5)) : ""};
        c.hleReturn(h, 24);
    });
    registerApi("kernel32.dll", "MapViewOfFile", [this](X86Cpu& c) {
        uint32_t hmap = c.arg(0);
        uint32_t off_lo = c.arg(3);
        uint32_t bytes = c.arg(4);
        auto it = file_mappings.find(hmap);
        if (it == file_mappings.end()) { c.hleReturn(0, 20); return; }
        uint32_t sz = bytes ? bytes : (it->second.size > off_lo ? it->second.size - off_lo : 0);
        if (sz == 0) { c.hleReturn(0, 20); return; }
        uint32_t p = mem.alloc(sz, 4096, true);
        if (!p) { c.hleReturn(0, 20); return; }
        auto fit = files.find(it->second.file_handle);
        if (fit != files.end() && fit->second.fp) {
            long cur = std::ftell(fit->second.fp);
            std::fseek(fit->second.fp, static_cast<long>(off_lo), SEEK_SET);
            size_t nread = std::fread(mem.ptr(p, sz), 1, sz, fit->second.fp);
            (void)nread;
            std::fseek(fit->second.fp, cur, SEEK_SET);
        }
        mapped_views[p] = MappedViewObj{p, sz, hmap};
        c.hleReturn(p, 20);
    });
    registerApi("kernel32.dll", "UnmapViewOfFile", [this](X86Cpu& c) {
        uint32_t p = c.arg(0);
        if (mapped_views.erase(p)) mem.free(p);
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "CloseHandle", [this](X86Cpu& c) {
        uint32_t h = c.arg(0);
        auto fit = files.find(h);
        if (fit != files.end()) {
            if (fit->second.fp) std::fclose(fit->second.fp);
            files.erase(fit);
        }
        file_mappings.erase(h);
        mutexes.erase(h);
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "GetFullPathNameA", [this](X86Cpu& c) {
        std::string in = mem.readCString(c.arg(0));
        uint32_t nbuf = c.arg(1);
        uint32_t lpbuf = c.arg(2);
        uint32_t lppart = c.arg(3);
        std::string full = (in.size() >= 2 && in[1] == ':') ? in : ("C:\\DH4PK\\" + in);
        mem.writeCString(lpbuf, full, nbuf);
        if (lppart) {
            auto sl = full.find_last_of("\\/");
            uint32_t part_va = (sl == std::string::npos) ? lpbuf : (lpbuf + static_cast<uint32_t>(sl + 1));
            mem.write32(lppart, part_va);
        }
        c.hleReturn(static_cast<uint32_t>(full.size()), 16);
    });
    registerApi("kernel32.dll", "GetLogicalDrives", [](X86Cpu& c) {
        // C: (bit 2) and D: (bit 3, virtual CD-ROM)
        c.hleReturn((1u << 2) | (1u << 3), 0);
    });
    registerApi("kernel32.dll", "GetDriveTypeA", [this](X86Cpu& c) {
        std::string root = c.arg(0) ? toLower(mem.readCString(c.arg(0))) : "c:\\";
        if (!root.empty() && root[0] == 'd') c.hleReturn(5, 4); // DRIVE_CDROM
        else c.hleReturn(3, 4); // DRIVE_FIXED
    });
    registerApi("kernel32.dll", "GetVolumeInformationA", [this](X86Cpu& c) {
        uint32_t vol_buf = c.arg(1), vol_sz = c.arg(2);
        uint32_t serial_ptr = c.arg(3), maxcomp_ptr = c.arg(4), flags_ptr = c.arg(5);
        uint32_t fs_buf = c.arg(6), fs_sz = c.arg(7);
        if (vol_buf && vol_sz) mem.writeCString(vol_buf, "DH4PK", vol_sz);
        if (serial_ptr) mem.write32(serial_ptr, 0x19990401u);
        if (maxcomp_ptr) mem.write32(maxcomp_ptr, 255);
        if (flags_ptr) mem.write32(flags_ptr, 0);
        if (fs_buf && fs_sz) mem.writeCString(fs_buf, "CDFS", fs_sz);
        c.hleReturn(1, 32);
    });

    // --- Time ---
    registerApi("kernel32.dll", "GetTickCount", [this](X86Cpu& c) {
        c.hleReturn(getTickCount(), 0);
    });
    registerApi("kernel32.dll", "Sleep", [this](X86Cpu& c) {
        uint32_t ms = c.arg(0);
        advanceTimeMs(ms > 0 ? ms : 1);
        c.yield_requested = true;
        c.hleReturn(0, 4);
    });
    auto writeSysTime = [this](uint32_t ptr, bool local) {
        if (!ptr) return;
        std::time_t now = std::time(nullptr);
        std::tm tm_v{};
        if (local) localtime_r(&now, &tm_v);
        else gmtime_r(&now, &tm_v);
        mem.write16(ptr + 0, static_cast<uint16_t>(tm_v.tm_year + 1900));
        mem.write16(ptr + 2, static_cast<uint16_t>(tm_v.tm_mon + 1));
        mem.write16(ptr + 4, static_cast<uint16_t>(tm_v.tm_wday));
        mem.write16(ptr + 6, static_cast<uint16_t>(tm_v.tm_mday));
        mem.write16(ptr + 8, static_cast<uint16_t>(tm_v.tm_hour));
        mem.write16(ptr + 10, static_cast<uint16_t>(tm_v.tm_min));
        mem.write16(ptr + 12, static_cast<uint16_t>(tm_v.tm_sec));
        mem.write16(ptr + 14, 0);
    };
    registerApi("kernel32.dll", "GetLocalTime", [writeSysTime](X86Cpu& c) { writeSysTime(c.arg(0), true); c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "GetSystemTime", [writeSysTime](X86Cpu& c) { writeSysTime(c.arg(0), false); c.hleReturn(0, 4); });
    registerApi("kernel32.dll", "GetTimeZoneInformation", [this](X86Cpu& c) {
        uint32_t ptr = c.arg(0);
        if (ptr) {
            mem.zeroBytes(ptr, 172);
            mem.write32(ptr + 0, static_cast<uint32_t>(-540)); // KST (UTC+9)
        }
        c.hleReturn(1, 4);
    });
    registerApi("kernel32.dll", "MulDiv", [](X86Cpu& c) {
        int64_t num = static_cast<int32_t>(c.arg(0));
        int64_t mul = static_cast<int32_t>(c.arg(1));
        int64_t den = static_cast<int32_t>(c.arg(2));
        if (den == 0) { c.hleReturn(0xFFFFFFFFu, 12); return; }
        int64_t prod = num * mul;
        int64_t res = (prod >= 0) ? ((prod + den / 2) / den) : ((prod - den / 2) / den);
        c.hleReturn(static_cast<uint32_t>(static_cast<int32_t>(res)), 12);
    });

    // --- Strings & Locale (CP949 Korean) ---
    registerApi("kernel32.dll", "lstrlenA", [this](X86Cpu& c) {
        c.hleReturn(static_cast<uint32_t>(mem.readCString(c.arg(0)).size()), 4);
    });
    registerApi("kernel32.dll", "lstrcpyA", [this](X86Cpu& c) {
        std::string s = mem.readCString(c.arg(1));
        mem.writeCString(c.arg(0), s);
        c.hleReturn(c.arg(0), 8);
    });
    registerApi("kernel32.dll", "lstrcatA", [this](X86Cpu& c) {
        std::string a = mem.readCString(c.arg(0));
        std::string b = mem.readCString(c.arg(1));
        mem.writeCString(c.arg(0), a + b);
        c.hleReturn(c.arg(0), 8);
    });
    registerApi("kernel32.dll", "lstrcmpA", [this](X86Cpu& c) {
        std::string a = mem.readCString(c.arg(0));
        std::string b = mem.readCString(c.arg(1));
        int cmp = std::strcmp(a.c_str(), b.c_str());
        c.hleReturn(static_cast<uint32_t>(cmp), 8);
    });
    registerApi("kernel32.dll", "GetACP", [](X86Cpu& c) { c.hleReturn(949, 0); });
    registerApi("kernel32.dll", "GetOEMCP", [](X86Cpu& c) { c.hleReturn(949, 0); });
    registerApi("kernel32.dll", "GetCPInfo", [this](X86Cpu& c) {
        uint32_t cp = c.arg(0), ptr = c.arg(1);
        if (ptr) {
            mem.zeroBytes(ptr, 20);
            bool dbcs = (cp == 949 || cp == 932 || cp == 0 || cp == 1);
            mem.write32(ptr + 0, dbcs ? 2u : 1u);
            mem.write8(ptr + 4, '?');
            if (dbcs) {
                mem.write8(ptr + 6, 0x81);
                mem.write8(ptr + 7, 0xFE);
            }
        }
        c.hleReturn(1, 8);
    });
    registerApi("kernel32.dll", "MultiByteToWideChar", [this](X86Cpu& c) {
        uint32_t src = c.arg(2);
        int32_t srclen = static_cast<int32_t>(c.arg(3));
        uint32_t dst = c.arg(4);
        int32_t dstlen = static_cast<int32_t>(c.arg(5));
        if (!src) { c.hleReturn(0, 24); return; }
        std::string s = (srclen < 0) ? (mem.readCString(src) + '\0') : std::string(reinterpret_cast<const char*>(mem.ptr(src, srclen)), static_cast<size_t>(srclen));
        if (dstlen == 0 || !dst) {
            c.hleReturn(static_cast<uint32_t>(s.size()), 24);
            return;
        }
        int n = std::min<int>(static_cast<int>(s.size()), dstlen);
        for (int i = 0; i < n; ++i) mem.write16(dst + static_cast<uint32_t>(i * 2), static_cast<uint8_t>(s[static_cast<size_t>(i)]));
        c.hleReturn(static_cast<uint32_t>(n), 24);
    });
    registerApi("kernel32.dll", "WideCharToMultiByte", [this](X86Cpu& c) {
        uint32_t src = c.arg(2);
        int32_t srclen = static_cast<int32_t>(c.arg(3));
        uint32_t dst = c.arg(4);
        int32_t dstlen = static_cast<int32_t>(c.arg(5));
        if (!src) { c.hleReturn(0, 32); return; }
        std::vector<uint8_t> out;
        if (srclen < 0) {
            for (uint32_t i = 0; i < 4096; ++i) {
                uint16_t ch = mem.read16(src + i * 2);
                out.push_back(static_cast<uint8_t>(ch & 0xFF));
                if (ch == 0) break;
            }
        } else {
            for (int32_t i = 0; i < srclen; ++i) {
                out.push_back(static_cast<uint8_t>(mem.read16(src + static_cast<uint32_t>(i * 2)) & 0xFF));
            }
        }
        if (dstlen == 0 || !dst) { c.hleReturn(static_cast<uint32_t>(out.size()), 32); return; }
        int n = std::min<int>(static_cast<int>(out.size()), dstlen);
        if (n > 0) mem.writeBytes(dst, out.data(), static_cast<uint32_t>(n));
        c.hleReturn(static_cast<uint32_t>(n), 32);
    });
    registerApi("kernel32.dll", "GetStringTypeA", [this](X86Cpu& c) {
        // (Locale, dwInfoType, lpSrcStr, cchSrc, lpCharType)
        uint32_t src = c.arg(2);
        int32_t cch = static_cast<int32_t>(c.arg(3));
        uint32_t out = c.arg(4);
        if (cch < 0) cch = static_cast<int32_t>(mem.readCString(src).size()) + 1;
        for (int32_t i = 0; i < cch; ++i) {
            uint8_t ch = mem.read8(src + static_cast<uint32_t>(i));
            uint16_t t = 0;
            if (std::isupper(ch)) t |= 0x0001 | 0x0100;
            if (std::islower(ch)) t |= 0x0002 | 0x0100;
            if (std::isdigit(ch)) t |= 0x0004;
            if (std::isspace(ch)) t |= 0x0008;
            if (std::ispunct(ch)) t |= 0x0010;
            if (std::iscntrl(ch)) t |= 0x0020;
            if (ch == ' ' || ch == '\t') t |= 0x0040;
            if (std::isxdigit(ch)) t |= 0x0080;
            if (out) mem.write16(out + static_cast<uint32_t>(i * 2), t);
        }
        c.hleReturn(1, 20);
    });
    registerApi("kernel32.dll", "GetStringTypeW", [this](X86Cpu& c) {
        // (dwInfoType, lpSrcStr, cchSrc, lpCharType) -> 4 args (16 bytes)!
        uint32_t src = c.arg(1);
        int32_t cch = static_cast<int32_t>(c.arg(2));
        uint32_t out = c.arg(3);
        if (cch < 0) cch = static_cast<int32_t>(mem.readWString(src).size()) + 1;
        for (int32_t i = 0; i < cch; ++i) {
            uint16_t ch = mem.read16(src + static_cast<uint32_t>(i * 2));
            uint16_t t = 0;
            if (ch < 128) {
                uint8_t b = static_cast<uint8_t>(ch);
                if (std::isupper(b)) t |= 0x0001 | 0x0100;
                if (std::islower(b)) t |= 0x0002 | 0x0100;
                if (std::isdigit(b)) t |= 0x0004;
                if (std::isspace(b)) t |= 0x0008;
                if (std::ispunct(b)) t |= 0x0010;
                if (std::iscntrl(b)) t |= 0x0020;
                if (b == ' ' || b == '\t') t |= 0x0040;
                if (std::isxdigit(b)) t |= 0x0080;
            }
            if (out) mem.write16(out + static_cast<uint32_t>(i * 2), t);
        }
        c.hleReturn(1, 16);
    });
    registerApi("kernel32.dll", "LCMapStringA", [this](X86Cpu& c) {
        // (Locale, dwMapFlags, lpSrcStr, cchSrc, lpDestStr, cchDest) -> 24 bytes
        uint32_t flags = c.arg(1), src = c.arg(2);
        int32_t srclen = static_cast<int32_t>(c.arg(3));
        uint32_t dst = c.arg(4);
        int32_t dstlen = static_cast<int32_t>(c.arg(5));
        if (srclen < 0) srclen = static_cast<int32_t>(mem.readCString(src).size()) + 1;
        if (dstlen == 0 || !dst) { c.hleReturn(static_cast<uint32_t>(srclen), 24); return; }
        int n = std::min(srclen, dstlen);
        for (int i = 0; i < n; ++i) {
            uint8_t ch = mem.read8(src + static_cast<uint32_t>(i));
            if (flags & 0x100u) ch = static_cast<uint8_t>(std::tolower(ch));
            else if (flags & 0x200u) ch = static_cast<uint8_t>(std::toupper(ch));
            mem.write8(dst + static_cast<uint32_t>(i), ch);
        }
        c.hleReturn(static_cast<uint32_t>(n), 24);
    });
    registerApi("kernel32.dll", "LCMapStringW", [this](X86Cpu& c) {
        uint32_t flags = c.arg(1), src = c.arg(2);
        int32_t srclen = static_cast<int32_t>(c.arg(3));
        uint32_t dst = c.arg(4);
        int32_t dstlen = static_cast<int32_t>(c.arg(5));
        if (srclen < 0) srclen = static_cast<int32_t>(mem.readWString(src).size()) + 1;
        if (dstlen == 0 || !dst) { c.hleReturn(static_cast<uint32_t>(srclen), 24); return; }
        int n = std::min(srclen, dstlen);
        for (int i = 0; i < n; ++i) {
            uint16_t ch = mem.read16(src + static_cast<uint32_t>(i * 2));
            if (ch < 128) {
                if (flags & 0x100u) ch = static_cast<uint16_t>(std::tolower(ch));
                else if (flags & 0x200u) ch = static_cast<uint16_t>(std::toupper(ch));
            }
            mem.write16(dst + static_cast<uint32_t>(i * 2), ch);
        }
        c.hleReturn(static_cast<uint32_t>(n), 24);
    });
    registerApi("kernel32.dll", "CompareStringA", [this](X86Cpu& c) {
        // (Locale, dwCmpFlags, lpString1, cchCount1, lpString2, cchCount2) -> 1=LT, 2=EQ, 3=GT
        std::string s1 = mem.readCString(c.arg(2));
        std::string s2 = mem.readCString(c.arg(4));
        if (c.arg(1) & 1u) { s1 = toLower(s1); s2 = toLower(s2); }
        int cmp = std::strcmp(s1.c_str(), s2.c_str());
        c.hleReturn(cmp < 0 ? 1u : (cmp > 0 ? 3u : 2u), 24);
    });
    registerApi("kernel32.dll", "CompareStringW", [this](X86Cpu& c) {
        std::u16string s1 = mem.readWString(c.arg(2));
        std::u16string s2 = mem.readWString(c.arg(4));
        int cmp = (s1 < s2) ? -1 : (s1 > s2 ? 1 : 0);
        c.hleReturn(cmp < 0 ? 1u : (cmp > 0 ? 3u : 2u), 24);
    });

    // =========================================================================
    // advapi32.dll / DH4REG32.dll (Registry backed by DH4PK.ini)
    // =========================================================================
    registerApi("advapi32.dll", "RegOpenKeyExA", [this](X86Cpu& c) {
        std::string sub = c.arg(1) ? toLower(mem.readCString(c.arg(1))) : "";
        uint32_t phk = c.arg(4);
        uint32_t hk = next_handle++;
        open_reg_keys[hk] = sub;
        if (phk) mem.write32(phk, hk);
        c.hleReturn(0, 20); // ERROR_SUCCESS
    });
    registerApi("advapi32.dll", "RegCreateKeyExA", [this](X86Cpu& c) {
        std::string sub = c.arg(1) ? toLower(mem.readCString(c.arg(1))) : "";
        uint32_t phk = c.arg(7);
        uint32_t pdisp = c.arg(8);
        uint32_t hk = next_handle++;
        open_reg_keys[hk] = sub;
        if (phk) mem.write32(phk, hk);
        if (pdisp) mem.write32(pdisp, 2); // REG_OPENED_EXISTING_KEY
        c.hleReturn(0, 36);
    });
    registerApi("advapi32.dll", "RegCloseKey", [this](X86Cpu& c) {
        open_reg_keys.erase(c.arg(0));
        c.hleReturn(0, 4);
    });
    registerApi("advapi32.dll", "RegDeleteValueA", [this](X86Cpu& c) {
        std::string nm = c.arg(1) ? toLower(mem.readCString(c.arg(1))) : "";
        reg_dwords.erase(nm);
        reg_strings.erase(nm);
        c.hleReturn(0, 8);
    });
    registerApi("advapi32.dll", "RegQueryValueExA", [this](X86Cpu& c) {
        std::string nm = c.arg(1) ? toLower(mem.readCString(c.arg(1))) : "";
        uint32_t lptype = c.arg(3);
        uint32_t lpdata = c.arg(4);
        uint32_t lpcb = c.arg(5);

        auto dit = reg_dwords.find(nm);
        if (dit != reg_dwords.end()) {
            if (lptype) mem.write32(lptype, 4); // REG_DWORD
            if (lpdata) mem.write32(lpdata, dit->second);
            if (lpcb) mem.write32(lpcb, 4);
            c.hleReturn(0, 24);
            return;
        }
        auto sit = reg_strings.find(nm);
        if (sit != reg_strings.end()) {
            uint32_t needed = static_cast<uint32_t>(sit->second.size() + 1);
            if (lptype) mem.write32(lptype, 1); // REG_SZ
            if (lpdata && lpcb) {
                uint32_t cap = mem.read32(lpcb);
                mem.writeCString(lpdata, sit->second, cap);
            }
            if (lpcb) mem.write32(lpcb, needed);
            c.hleReturn(0, 24);
            return;
        }
        c.hleReturn(2, 24); // ERROR_FILE_NOT_FOUND
    });
    registerApi("advapi32.dll", "RegSetValueExA", [this](X86Cpu& c) {
        std::string nm = c.arg(1) ? toLower(mem.readCString(c.arg(1))) : "";
        uint32_t type = c.arg(3);
        uint32_t lpdata = c.arg(4);
        if (type == 4 && lpdata) {
            reg_dwords[nm] = mem.read32(lpdata);
        } else if ((type == 1 || type == 2) && lpdata) {
            reg_strings[nm] = mem.readCString(lpdata);
        }
        c.hleReturn(0, 24);
    });

    // =========================================================================
    // version.dll, imm32.dll, ole32.dll
    // =========================================================================
    registerApi("version.dll", "GetFileVersionInfoSizeA", [this](X86Cpu& c) {
        if (c.arg(1)) mem.write32(c.arg(1), 0);
        c.hleReturn(0, 8);
    });
    registerApi("version.dll", "GetFileVersionInfoA", [](X86Cpu& c) { c.hleReturn(0, 16); });
    registerApi("version.dll", "VerQueryValueA", [](X86Cpu& c) { c.hleReturn(0, 16); });

    registerApi("imm32.dll", "ImmAssociateContext", [](X86Cpu& c) { c.hleReturn(0, 8); });

    registerApi("ole32.dll", "CoInitialize", [](X86Cpu& c) { c.hleReturn(0, 4); }); // S_OK
    registerApi("ole32.dll", "CoUninitialize", [](X86Cpu& c) { c.hleReturn(0, 0); });
    registerApi("ole32.dll", "CoCreateInstance", [this](X86Cpu& c) {
        uint32_t rclsid = c.arg(0);
        uint32_t riid = c.arg(3);
        uint32_t ppv = c.arg(4);
        uint32_t clsid_d1 = rclsid ? mem.read32(rclsid) : 0;
        uint32_t iid_d1 = riid ? mem.read32(riid) : 0;
        std::printf("[OLE32] CoCreateInstance(clsid=0x%08X, iid=0x%08X)\n", clsid_d1, iid_d1);
        // CLSID_DirectMusic (636B9F10-0C7D-11D1-95B2-0020AFDC7421) is probed by Microsoft's GetDXVersion()
        // to verify DirectX 6.1/7.0 presence; return a minimal COM object so DX7 check succeeds!
        if (clsid_d1 == 0x636B9F10u) {
            uint32_t obj = createComObject(di_vtable, next_com_id++);
            if (ppv) mem.write32(ppv, obj);
            c.hleReturn(0, 20); // S_OK
            return;
        }
        if (ppv) mem.write32(ppv, 0);
        c.hleReturn(0x80040154u, 20);
    });
}

} // namespace dk4
