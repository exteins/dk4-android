#include "dk4/pe_loader.h"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <vector>

namespace dk4 {

namespace {

inline uint16_t rd16(const std::vector<uint8_t>& d, size_t off) {
    uint16_t v = 0;
    if (off + 2 <= d.size()) std::memcpy(&v, d.data() + off, 2);
    return v;
}

inline uint32_t rd32(const std::vector<uint8_t>& d, size_t off) {
    uint32_t v = 0;
    if (off + 4 <= d.size()) std::memcpy(&v, d.data() + off, 4);
    return v;
}

std::string toLowerStr(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}

std::string baseName(const std::string& path) {
    size_t pos = path.find_last_of("/\\");
    return (pos == std::string::npos) ? path : path.substr(pos + 1);
}

} // namespace

bool PeLoader::loadPeFile(
    const std::string& host_path,
    GuestMemory& mem,
    const ImportResolver& resolve_import,
    LoadedModule& out_mod,
    bool is_dll,
    std::string& out_error) {

    std::ifstream f(host_path, std::ios::binary | std::ios::ate);
    if (!f) {
        out_error = "Cannot open PE file: " + host_path;
        return false;
    }
    auto file_size = static_cast<size_t>(f.tellg());
    f.seekg(0, std::ios::beg);
    std::vector<uint8_t> data(file_size);
    if (!f.read(reinterpret_cast<char*>(data.data()), static_cast<std::streamsize>(file_size))) {
        out_error = "Failed reading PE file: " + host_path;
        return false;
    }

    if (file_size < 0x100 || data[0] != 'M' || data[1] != 'Z') {
        out_error = "Not a valid MZ executable: " + host_path;
        return false;
    }
    uint32_t pe_off = rd32(data, 0x3C);
    if (pe_off + 24 + 96 > file_size || std::memcmp(data.data() + pe_off, "PE\0\0", 4) != 0) {
        out_error = "Invalid PE signature: " + host_path;
        return false;
    }

    uint16_t machine = rd16(data, pe_off + 4);
    if (machine != 0x014C) {
        out_error = "Unsupported PE machine (expected i386 0x014C)";
        return false;
    }
    uint16_t num_sections = rd16(data, pe_off + 6);
    uint32_t timestamp = rd32(data, pe_off + 8);
    uint16_t opt_hdr_size = rd16(data, pe_off + 20);
    size_t opt_off = pe_off + 24;
    if (rd16(data, opt_off) != 0x010B) {
        out_error = "Not a PE32 (0x010B) optional header";
        return false;
    }

    uint32_t entry_rva = rd32(data, opt_off + 16);
    uint32_t preferred_base = rd32(data, opt_off + 28);
    uint32_t size_of_image = rd32(data, opt_off + 56);
    uint32_t size_of_headers = rd32(data, opt_off + 60);
    uint32_t num_rva_sizes = rd32(data, opt_off + 92);

    auto getDir = [&](uint32_t idx, uint32_t& rva, uint32_t& sz) {
        if (idx < num_rva_sizes && opt_off + 96 + idx * 8 + 8 <= file_size) {
            rva = rd32(data, opt_off + 96 + idx * 8);
            sz = rd32(data, opt_off + 96 + idx * 8 + 4);
        } else {
            rva = 0; sz = 0;
        }
    };

    uint32_t exp_rva = 0, exp_sz = 0;
    uint32_t imp_rva = 0, imp_sz = 0;
    uint32_t res_rva = 0, res_sz = 0;
    uint32_t rel_rva = 0, rel_sz = 0;
    getDir(0, exp_rva, exp_sz);
    getDir(1, imp_rva, imp_sz);
    getDir(2, res_rva, res_sz);
    getDir(5, rel_rva, rel_sz);

    // Choose load address
    uint32_t load_base = preferred_base;
    if (is_dll || !mem.isValidRange(preferred_base, size_of_image)) {
        load_base = mem.allocDllSpace(size_of_image, 0x10000);
        if (load_base == 0) {
            out_error = "Out of guest DLL address space for " + host_path;
            return false;
        }
    } else {
        mem.zeroBytes(load_base, size_of_image);
    }

    // Copy PE headers
    uint32_t hdr_copy = std::min<uint32_t>(size_of_headers, static_cast<uint32_t>(file_size));
    if (!mem.writeBytes(load_base, data.data(), hdr_copy)) {
        out_error = "Failed writing PE headers to guest RAM";
        return false;
    }

    // Map sections
    size_t sec_off = opt_off + opt_hdr_size;
    for (uint16_t i = 0; i < num_sections; ++i) {
        size_t s = sec_off + i * 40;
        if (s + 40 > file_size) break;
        uint32_t vsize = rd32(data, s + 8);
        uint32_t vaddr = rd32(data, s + 12);
        uint32_t rsize = rd32(data, s + 16);
        uint32_t rptr  = rd32(data, s + 20);
        uint32_t zero_len = std::max(vsize, rsize);
        if (zero_len > 0) mem.zeroBytes(load_base + vaddr, zero_len);
        if (rsize > 0 && rptr < file_size) {
            uint32_t avail = std::min<uint32_t>(rsize, static_cast<uint32_t>(file_size - rptr));
            mem.writeBytes(load_base + vaddr, data.data() + rptr, avail);
        }
    }

    // Apply base relocations if relocated
    int32_t delta = static_cast<int32_t>(load_base - preferred_base);
    if (delta != 0 && rel_rva != 0 && rel_sz != 0) {
        uint32_t p = load_base + rel_rva;
        uint32_t end = p + rel_sz;
        while (p + 8 <= end) {
            uint32_t page_rva = mem.read32(p);
            uint32_t block_sz = mem.read32(p + 4);
            if (block_sz < 8) break;
            uint32_t count = (block_sz - 8) / 2;
            for (uint32_t i = 0; i < count; ++i) {
                uint16_t entry = mem.read16(p + 8 + i * 2);
                uint16_t type = entry >> 12;
                uint16_t off = entry & 0x0FFF;
                if (type == 3) { // IMAGE_REL_BASED_HIGHLOW
                    uint32_t target = load_base + page_rva + off;
                    uint32_t val = mem.read32(target);
                    mem.write32(target, static_cast<uint32_t>(static_cast<int32_t>(val) + delta));
                }
            }
            p += block_sz;
        }
    }

    // Patch Import Address Table (IAT)
    if (imp_rva != 0) {
        uint32_t desc = load_base + imp_rva;
        while (true) {
            uint32_t orig_thunk = mem.read32(desc + 0);
            uint32_t name_rva   = mem.read32(desc + 12);
            uint32_t first_thunk = mem.read32(desc + 16);
            if (orig_thunk == 0 && name_rva == 0 && first_thunk == 0) break;

            std::string dll_lower = toLowerStr(mem.readCString(load_base + name_rva));
            uint32_t ilt = load_base + (orig_thunk ? orig_thunk : first_thunk);
            uint32_t iat = load_base + first_thunk;

            while (true) {
                uint32_t thunk = mem.read32(ilt);
                if (thunk == 0) break;
                uint32_t stub = 0;
                if (thunk & 0x80000000u) {
                    uint16_t ord = static_cast<uint16_t>(thunk & 0xFFFFu);
                    stub = resolve_import(dll_lower, "#" + std::to_string(ord), ord);
                } else {
                    std::string fn = mem.readCString(load_base + thunk + 2);
                    stub = resolve_import(dll_lower, fn, 0);
                }
                mem.write32(iat, stub);
                ilt += 4;
                iat += 4;
            }
            desc += 20;
        }
    }

    out_mod = LoadedModule{};
    out_mod.name = toLowerStr(baseName(host_path));
    out_mod.full_path = host_path;
    out_mod.image_base = load_base;
    out_mod.image_size = size_of_image;
    out_mod.entry_point = entry_rva ? (load_base + entry_rva) : 0;
    out_mod.rsrc_rva = res_rva;
    out_mod.rsrc_size = res_sz;
    out_mod.timestamp = timestamp;
    out_mod.is_dll = is_dll;

    // Parse Export Table (for guest DLLs like World0.dll / World1.dll)
    if (exp_rva != 0) {
        uint32_t ebase = load_base + exp_rva;
        uint32_t ord_base = mem.read32(ebase + 16);
        uint32_t num_funcs = mem.read32(ebase + 20);
        uint32_t num_names = mem.read32(ebase + 24);
        uint32_t addr_funcs = load_base + mem.read32(ebase + 28);
        uint32_t addr_names = load_base + mem.read32(ebase + 32);
        uint32_t addr_ords  = load_base + mem.read32(ebase + 36);

        for (uint32_t i = 0; i < num_funcs; ++i) {
            uint32_t frva = mem.read32(addr_funcs + i * 4);
            if (frva != 0) {
                out_mod.exports_by_ordinal[static_cast<uint16_t>(ord_base + i)] = load_base + frva;
            }
        }
        for (uint32_t i = 0; i < num_names; ++i) {
            uint32_t nrva = mem.read32(addr_names + i * 4);
            uint16_t oidx = mem.read16(addr_ords + i * 2);
            uint32_t frva = mem.read32(addr_funcs + oidx * 4);
            std::string fn = mem.readCString(load_base + nrva);
            out_mod.exports_by_name[fn] = load_base + frva;
        }
    }

    return true;
}

bool PeLoader::findResource(
    const GuestMemory& mem,
    const LoadedModule& mod,
    const std::string& type_name, uint32_t type_id,
    const std::string& res_name, uint32_t res_id,
    uint32_t& out_data_va, uint32_t& out_data_size) {

    if (mod.rsrc_rva == 0) return false;
    uint32_t rsrc_base = mod.image_base + mod.rsrc_rva;

    auto readResName = [&](uint32_t name_off) -> std::string {
        uint32_t p = rsrc_base + (name_off & 0x7FFFFFFFu);
        uint16_t len = mem.read16(p);
        std::string s;
        for (uint16_t i = 0; i < len; ++i) {
            uint16_t ch = mem.read16(p + 2 + i * 2);
            s.push_back(static_cast<char>(ch & 0xFF));
        }
        return toLowerStr(s);
    };

    auto lookupDir = [&](uint32_t dir_off, const std::string& want_name, uint32_t want_id, bool pick_first, uint32_t& out_off, bool& is_dir) -> bool {
        uint32_t d = rsrc_base + dir_off;
        uint16_t n_named = mem.read16(d + 12);
        uint16_t n_id = mem.read16(d + 14);
        uint32_t total = static_cast<uint32_t>(n_named) + static_cast<uint32_t>(n_id);
        std::string want_low = toLowerStr(want_name);

        for (uint32_t i = 0; i < total; ++i) {
            uint32_t e = d + 16 + i * 8;
            uint32_t id_or_name = mem.read32(e);
            uint32_t data_or_sub = mem.read32(e + 4);
            bool match = false;
            if (pick_first) {
                match = true;
            } else if (!want_low.empty()) {
                if (id_or_name & 0x80000000u) {
                    match = (readResName(id_or_name) == want_low);
                }
            } else {
                if (!(id_or_name & 0x80000000u)) {
                    match = (id_or_name == want_id);
                }
            }
            if (match) {
                is_dir = (data_or_sub & 0x80000000u) != 0;
                out_off = data_or_sub & 0x7FFFFFFFu;
                return true;
            }
        }
        return false;
    };

    uint32_t off1 = 0, off2 = 0, off3 = 0;
    bool is_dir1 = false, is_dir2 = false, is_dir3 = false;
    if (!lookupDir(0, type_name, type_id, false, off1, is_dir1) || !is_dir1) return false;
    if (!lookupDir(off1, res_name, res_id, false, off2, is_dir2) || !is_dir2) return false;
    if (!lookupDir(off2, "", 0, true, off3, is_dir3) || is_dir3) return false;

    uint32_t entry = rsrc_base + off3;
    uint32_t data_rva = mem.read32(entry + 0);
    uint32_t data_sz  = mem.read32(entry + 4);
    out_data_va = mod.image_base + data_rva;
    out_data_size = data_sz;
    return true;
}

} // namespace dk4
