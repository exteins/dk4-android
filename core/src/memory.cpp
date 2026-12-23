#include "dk4/memory.h"
#include <algorithm>
#include <cstring>

namespace dk4 {

GuestMemory::GuestMemory() : ram_(GUEST_RAM_SIZE, 0) {
    reset();
}

void GuestMemory::reset() {
    std::fill(ram_.begin(), ram_.end(), 0);
    blocks_.clear();
    blocks_.push_back({GUEST_HEAP_BASE, GUEST_HEAP_END - GUEST_HEAP_BASE, false});
    dll_cursor_ = GUEST_DLL_BASE;
    env_cursor_ = GUEST_ENV_BASE;

    // Initialize minimal TEB at GUEST_TEB_BASE
    // fs:[0x00] = SEH chain head (-1 = end of chain)
    // fs:[0x04] = Stack top
    // fs:[0x08] = Stack limit
    // fs:[0x18] = Self linear address (TEB)
    // fs:[0x20] = Process ID
    // fs:[0x24] = Thread ID
    // fs:[0x30] = PEB pointer
    write32(GUEST_TEB_BASE + 0x00, 0xFFFFFFFFu);
    write32(GUEST_TEB_BASE + 0x04, GUEST_STACK_BASE + GUEST_STACK_SIZE);
    write32(GUEST_TEB_BASE + 0x08, GUEST_STACK_BASE);
    write32(GUEST_TEB_BASE + 0x18, GUEST_TEB_BASE);
    write32(GUEST_TEB_BASE + 0x20, 0x1000u);
    write32(GUEST_TEB_BASE + 0x24, 0x1004u);
    write32(GUEST_TEB_BASE + 0x30, GUEST_PEB_BASE);
}

bool GuestMemory::readBytes(uint32_t addr, void* dst, uint32_t len) const {
    if (len == 0) return true;
    if (!isValidRange(addr, len)) return false;
    std::memcpy(dst, ram_.data() + addr, len);
    return true;
}

bool GuestMemory::writeBytes(uint32_t addr, const void* src, uint32_t len) {
    if (len == 0) return true;
    if (!isValidRange(addr, len)) return false;
    std::memcpy(ram_.data() + addr, src, len);
    return true;
}

bool GuestMemory::zeroBytes(uint32_t addr, uint32_t len) {
    if (len == 0) return true;
    if (!isValidRange(addr, len)) return false;
    std::memset(ram_.data() + addr, 0, len);
    return true;
}

std::string GuestMemory::readCString(uint32_t addr, uint32_t max_len) const {
    if (addr < GUEST_NULL_GUARD || addr >= GUEST_RAM_SIZE) return {};
    std::string out;
    uint32_t limit = std::min(max_len, GUEST_RAM_SIZE - addr);
    out.reserve(64);
    for (uint32_t i = 0; i < limit; ++i) {
        uint8_t c = ram_[addr + i];
        if (c == 0) break;
        out.push_back(static_cast<char>(c));
    }
    return out;
}

std::u16string GuestMemory::readWString(uint32_t addr, uint32_t max_chars) const {
    if (addr < GUEST_NULL_GUARD || addr + 2 > GUEST_RAM_SIZE) return {};
    std::u16string out;
    uint32_t limit = std::min(max_chars, (GUEST_RAM_SIZE - addr) / 2);
    for (uint32_t i = 0; i < limit; ++i) {
        uint16_t c = read16(addr + i * 2);
        if (c == 0) break;
        out.push_back(static_cast<char16_t>(c));
    }
    return out;
}

bool GuestMemory::writeCString(uint32_t addr, const std::string& s, uint32_t max_buf) {
    uint32_t copy_len = static_cast<uint32_t>(s.size());
    if (max_buf > 0) {
        if (copy_len >= max_buf) copy_len = max_buf - 1;
    }
    if (!isValidRange(addr, copy_len + 1)) return false;
    if (copy_len > 0) std::memcpy(ram_.data() + addr, s.data(), copy_len);
    ram_[addr + copy_len] = 0;
    return true;
}

uint32_t GuestMemory::alloc(uint32_t size, uint32_t align, bool zero) {
    if (size == 0) size = 16;
    if (align < 16) align = 16;
    size = (size + 15u) & ~15u;

    for (size_t i = 0; i < blocks_.size(); ++i) {
        if (blocks_[i].used) continue;
        uint32_t b_addr = blocks_[i].addr;
        uint32_t b_size = blocks_[i].size;
        uint32_t aligned = (b_addr + align - 1) & ~(align - 1);
        uint32_t pad = aligned - b_addr;
        if (pad > b_size || b_size - pad < size) continue;

        uint32_t tail = b_size - pad - size;
        if (pad > 0) {
            blocks_[i].size = pad;
            blocks_.insert(blocks_.begin() + static_cast<ptrdiff_t>(i + 1), {aligned, size, true});
            if (tail > 0) {
                blocks_.insert(blocks_.begin() + static_cast<ptrdiff_t>(i + 2), {aligned + size, tail, false});
            }
        } else {
            blocks_[i].size = size;
            blocks_[i].used = true;
            if (tail > 0) {
                blocks_.insert(blocks_.begin() + static_cast<ptrdiff_t>(i + 1), {aligned + size, tail, false});
            }
        }
        if (zero) {
            std::memset(ram_.data() + aligned, 0, size);
        }
        return aligned;
    }
    return 0;
}

uint32_t GuestMemory::realloc(uint32_t ptr, uint32_t new_size, bool zero) {
    if (ptr == 0) return alloc(new_size, 16, zero);
    if (new_size == 0) {
        free(ptr);
        return 0;
    }
    uint32_t old_size = blockSize(ptr);
    if (old_size == 0) return alloc(new_size, 16, zero);
    if (new_size <= old_size) return ptr;

    uint32_t np = alloc(new_size, 16, zero);
    if (!np) return 0;
    std::memcpy(ram_.data() + np, ram_.data() + ptr, old_size);
    free(ptr);
    return np;
}

bool GuestMemory::free(uint32_t ptr) {
    if (ptr == 0) return true;
    for (size_t i = 0; i < blocks_.size(); ++i) {
        if (blocks_[i].addr == ptr && blocks_[i].used) {
            blocks_[i].used = false;
            // Coalesce with next free block
            if (i + 1 < blocks_.size() && !blocks_[i + 1].used) {
                blocks_[i].size += blocks_[i + 1].size;
                blocks_.erase(blocks_.begin() + static_cast<ptrdiff_t>(i + 1));
            }
            // Coalesce with previous free block
            if (i > 0 && !blocks_[i - 1].used) {
                blocks_[i - 1].size += blocks_[i].size;
                blocks_.erase(blocks_.begin() + static_cast<ptrdiff_t>(i));
            }
            return true;
        }
    }
    return false;
}

uint32_t GuestMemory::blockSize(uint32_t ptr) const {
    for (const auto& b : blocks_) {
        if (b.addr == ptr && b.used) return b.size;
    }
    return 0;
}

uint32_t GuestMemory::allocDllSpace(uint32_t size, uint32_t align) {
    uint32_t aligned = (dll_cursor_ + align - 1) & ~(align - 1);
    if (aligned + size > GUEST_HEAP_BASE) return 0;
    dll_cursor_ = aligned + size;
    std::memset(ram_.data() + aligned, 0, size);
    return aligned;
}

uint32_t GuestMemory::allocStaticBytes(const void* data, uint32_t len, uint32_t align) {
    uint32_t aligned = (env_cursor_ + align - 1) & ~(align - 1);
    if (aligned + len > GUEST_STACK_BASE) return 0;
    if (data && len > 0) std::memcpy(ram_.data() + aligned, data, len);
    env_cursor_ = aligned + len;
    return aligned;
}

uint32_t GuestMemory::allocStaticString(const std::string& s) {
    return allocStaticBytes(s.c_str(), static_cast<uint32_t>(s.size() + 1), 4);
}

uint32_t GuestMemory::allocStaticWString(const std::u16string& s) {
    std::vector<uint16_t> buf(s.size() + 1, 0);
    for (size_t i = 0; i < s.size(); ++i) buf[i] = static_cast<uint16_t>(s[i]);
    return allocStaticBytes(buf.data(), static_cast<uint32_t>(buf.size() * 2), 4);
}

} // namespace dk4
