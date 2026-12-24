#pragma once
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

namespace dk4 {

// Guest virtual address space layout (128 MB flat RAM):
// 0x00000000 .. 0x0000FFFF : Unmapped null guard page (faults on access)
// 0x00020000 .. 0x0002FFFF : TEB (0x00020000) + PEB (0x00021000) + Process strings/env
// 0x00100000 .. 0x002FFFFF : Guest stack (2 MB, ESP starts at 0x002FFF00)
// 0x00400000 .. 0x00FFFFFF : Main PE image (DH4PK.exe)
// 0x01000000 .. 0x01FFFFFF : Guest loaded DLLs (World0.dll, World1.dll, etc., relocated)
// 0x02000000 .. 0x07F00000 : Guest heap, VirtualAlloc, FileMappings, Surfaces, COM objects (95 MB)
// 0xF0000000 .. 0xF0FFFFFF : HLE Stub Trampoline Region (not backed by RAM; intercepted on execute)

constexpr uint32_t GUEST_RAM_SIZE          = 128u * 1024u * 1024u; // 128 MB
constexpr uint32_t GUEST_NULL_GUARD        = 0x00001000u;
constexpr uint32_t GUEST_TEB_BASE          = 0x00020000u;
constexpr uint32_t GUEST_PEB_BASE          = 0x00021000u;
constexpr uint32_t GUEST_ENV_BASE          = 0x00022000u;
constexpr uint32_t GUEST_STACK_BASE        = 0x00100000u;
constexpr uint32_t GUEST_STACK_SIZE        = 0x00200000u;
constexpr uint32_t GUEST_STACK_TOP         = 0x002FFF00u;
constexpr uint32_t GUEST_DLL_BASE          = 0x01000000u;
constexpr uint32_t GUEST_HEAP_BASE         = 0x02000000u;
constexpr uint32_t GUEST_HEAP_END          = 0x07F00000u;
constexpr uint32_t HLE_TRAMPOLINE_BASE     = 0xF0000000u;
constexpr uint32_t HLE_TRAMPOLINE_END      = 0xF1000000u;
constexpr uint32_t HLE_CALLBACK_RET        = 0xF0FFFF00u;
constexpr uint32_t HLE_EXIT_SENTINEL       = 0xF0FFFF04u;

class GuestMemory {
public:
    GuestMemory();

    void reset();

    uint8_t* raw() { return ram_.data(); }
    const uint8_t* raw() const { return ram_.data(); }
    uint32_t size() const { return GUEST_RAM_SIZE; }

    bool isValidRange(uint32_t addr, uint32_t len) const {
        if (addr < GUEST_NULL_GUARD) return false;
        if (len > GUEST_RAM_SIZE) return false;
        return addr <= GUEST_RAM_SIZE - len;
    }

    uint8_t* ptr(uint32_t addr, uint32_t len = 1) {
        if (!isValidRange(addr, len)) return nullptr;
        return ram_.data() + addr;
    }

    const uint8_t* ptr(uint32_t addr, uint32_t len = 1) const {
        if (!isValidRange(addr, len)) return nullptr;
        return ram_.data() + addr;
    }

    inline uint8_t read8(uint32_t addr, bool* ok = nullptr) const {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr < GUEST_RAM_SIZE, 1)) {
            if (ok) *ok = true;
            return ram_[addr];
        }
        if (ok) *ok = false;
        return 0;
    }

    inline uint16_t read16(uint32_t addr, bool* ok = nullptr) const {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 2 <= GUEST_RAM_SIZE, 1)) {
            if (ok) *ok = true;
            uint16_t v;
            std::memcpy(&v, ram_.data() + addr, 2);
            return v;
        }
        if (ok) *ok = false;
        return 0;
    }

    inline uint32_t read32(uint32_t addr, bool* ok = nullptr) const {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 4 <= GUEST_RAM_SIZE, 1)) {
            if (ok) *ok = true;
            uint32_t v;
            std::memcpy(&v, ram_.data() + addr, 4);
            return v;
        }
        if (ok) *ok = false;
        return 0;
    }

    inline uint64_t read64(uint32_t addr, bool* ok = nullptr) const {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 8 <= GUEST_RAM_SIZE, 1)) {
            if (ok) *ok = true;
            uint64_t v;
            std::memcpy(&v, ram_.data() + addr, 8);
            return v;
        }
        if (ok) *ok = false;
        return 0;
    }

    inline bool write8(uint32_t addr, uint8_t v) {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr < GUEST_RAM_SIZE, 1)) {
            ram_[addr] = v;
            return true;
        }
        return false;
    }

    inline bool write16(uint32_t addr, uint16_t v) {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 2 <= GUEST_RAM_SIZE, 1)) {
            std::memcpy(ram_.data() + addr, &v, 2);
            return true;
        }
        return false;
    }

    inline bool write32(uint32_t addr, uint32_t v) {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 4 <= GUEST_RAM_SIZE, 1)) {
            std::memcpy(ram_.data() + addr, &v, 4);
            return true;
        }
        return false;
    }

    inline bool write64(uint32_t addr, uint64_t v) {
        if (__builtin_expect(addr >= GUEST_NULL_GUARD && addr + 8 <= GUEST_RAM_SIZE, 1)) {
            std::memcpy(ram_.data() + addr, &v, 8);
            return true;
        }
        return false;
    }

    bool readBytes(uint32_t addr, void* dst, uint32_t len) const;
    bool writeBytes(uint32_t addr, const void* src, uint32_t len);
    bool zeroBytes(uint32_t addr, uint32_t len);

    std::string readCString(uint32_t addr, uint32_t max_len = 4096) const;
    std::u16string readWString(uint32_t addr, uint32_t max_chars = 2048) const;
    bool writeCString(uint32_t addr, const std::string& s, uint32_t max_buf = 0);

    // Free-list guest heap allocator in [GUEST_HEAP_BASE, GUEST_HEAP_END)
    uint32_t alloc(uint32_t size, uint32_t align = 16, bool zero = true);
    uint32_t realloc(uint32_t ptr, uint32_t new_size, bool zero = false);
    bool free(uint32_t ptr);
    uint32_t blockSize(uint32_t ptr) const;

    // Guest DLL region bump allocator in [GUEST_DLL_BASE, GUEST_HEAP_BASE)
    uint32_t allocDllSpace(uint32_t size, uint32_t align = 0x10000);

    // Static env string bump allocator in [GUEST_ENV_BASE, 0x00080000)
    uint32_t allocStaticString(const std::string& s);
    uint32_t allocStaticWString(const std::u16string& s);
    uint32_t allocStaticBytes(const void* data, uint32_t len, uint32_t align = 4);

private:
    friend class Dk4Runner;

    struct Block {
        uint32_t addr;
        uint32_t size;
        bool used;
    };

    std::vector<uint8_t> ram_;
    std::vector<Block> blocks_;
    uint32_t dll_cursor_ = GUEST_DLL_BASE;
    uint32_t env_cursor_ = GUEST_ENV_BASE;
};

} // namespace dk4
