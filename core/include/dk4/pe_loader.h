#pragma once
#include "dk4/memory.h"
#include <cstdint>
#include <functional>
#include <string>
#include <unordered_map>
#include <vector>

namespace dk4 {

struct PeExport {
    std::string name;
    uint16_t ordinal = 0;
    uint32_t va = 0;
};

struct LoadedModule {
    std::string name;         // lowercase basename, e.g. "dh4pk.exe" or "world0.dll"
    std::string full_path;    // host path
    uint32_t image_base = 0;
    uint32_t image_size = 0;
    uint32_t entry_point = 0; // VA
    uint32_t rsrc_rva = 0;
    uint32_t rsrc_size = 0;
    uint32_t timestamp = 0;
    bool is_dll = false;
    std::unordered_map<std::string, uint32_t> exports_by_name;
    std::unordered_map<uint16_t, uint32_t> exports_by_ordinal;
};

using ImportResolver = std::function<uint32_t(const std::string& dll_lower, const std::string& func_name, uint16_t ordinal)>;

class PeLoader {
public:
    // Load main EXE at its preferred ImageBase (or DLL at preferred or relocated base).
    static bool loadPeFile(
        const std::string& host_path,
        GuestMemory& mem,
        const ImportResolver& resolve_import,
        LoadedModule& out_mod,
        bool is_dll,
        std::string& out_error);

    // Find a resource inside a loaded module's .rsrc section.
    // type_id / name_id can be integer IDs (< 0x10000) or string names.
    static bool findResource(
        const GuestMemory& mem,
        const LoadedModule& mod,
        const std::string& type_name, uint32_t type_id,
        const std::string& res_name, uint32_t res_id,
        uint32_t& out_data_va, uint32_t& out_data_size);
};

} // namespace dk4
