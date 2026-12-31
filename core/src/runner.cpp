#include "dk4/runner.h"
#include "dk4/png_writer.h"
#include <algorithm>
#include <cstring>

namespace dk4 {

namespace {

bool matchBytes(const GuestMemory& mem, uint32_t addr, const uint8_t* sig, size_t len) {
    const uint8_t* p = mem.ptr(addr, static_cast<uint32_t>(len));
    return p != nullptr && std::memcmp(p, sig, len) == 0;
}

} // namespace

Dk4Runner::Dk4Runner()
    : mem_(), cpu_(mem_), env_(mem_, cpu_) {}

bool Dk4Runner::loadGame(const std::string& game_dir, const std::string& exe_name) {
    mem_.reset();
    cpu_.reset();
    env_.reset();
    reached_winmain_ = false;
    last_error_.clear();

    env_.setGameDir(game_dir);
    if (!env_.loadMainExe(exe_name, last_error_)) {
        return false;
    }

    // Hook DH4PK.exe WinMain entry address and self-remove once triggered
    cpu_.addEipHook(DH4PK_WINMAIN_VA, [this](X86Cpu& c) -> bool {
        reached_winmain_ = true;
        c.removeEipHook(DH4PK_WINMAIN_VA);
        return false;
    });

    // =========================================================================
    // Tier 3 Native Accelerators (exact DH4PK.exe opcode-verified hot loops)
    // =========================================================================

    // 1) KoeiLZDecompress @ 0x00520410 (thiscall: ECX=decoder, [ESP+4]=dst, [ESP+8]=len, ret 8)
    static const uint8_t kSigKoeiLz[] = {0x53, 0x8B, 0x5C, 0x24, 0x0C, 0x55, 0x89, 0xCD};
    if (matchBytes(mem_, 0x00520410u, kSigKoeiLz, sizeof(kSigKoeiLz))) {
        cpu_.addEipHook(0x00520410u, [this](X86Cpu& c) -> bool {
            uint32_t self = c.regs[ECX];
            uint32_t dst = mem_.read32(c.regs[ESP] + 4u);
            int32_t len = static_cast<int32_t>(mem_.read32(c.regs[ESP] + 8u));
            if (len <= 0 || !mem_.isValidRange(self, 0x930u) || !mem_.isValidRange(dst, static_cast<uint32_t>(len))) {
                return false; // fallback to guest
            }
            uint8_t* ram = mem_.raw();
            uint8_t bit_buf = ram[self + 0x11Cu];
            uint32_t bit_cnt = mem_.read32(self + 0x120u);
            uint32_t buf_ptr = 0;
            int32_t buf_rem = 0;
            mem_.write32(self + 0x92Cu, 0u);

            auto readByte = [&]() -> int {
                if (buf_rem <= 0) {
                    // Sync state before calling guest buffer refill 0x00402FE0(self + 0x128, 0x800)
                    ram[self + 0x11Cu] = bit_buf;
                    mem_.write32(self + 0x120u, bit_cnt);
                    mem_.write32(self + 0x928u, buf_ptr);
                    mem_.write32(self + 0x92Cu, 0u);
                    int32_t n = static_cast<int32_t>(c.callGuestThiscall(0x00402FE0u, self, {self + 0x128u, 0x800u}));
                    buf_rem = n;
                    mem_.write32(self + 0x92Cu, static_cast<uint32_t>(n));
                    if (n <= 0) return -1;
                    buf_ptr = self + 0x128u;
                    mem_.write32(self + 0x928u, buf_ptr);
                }
                buf_rem--;
                uint8_t b = ram[buf_ptr++];
                return static_cast<int>(b);
            };

            auto readBits = [&](int n) -> int32_t {
                uint32_t out = 0;
                while (n-- > 0) {
                    if (bit_cnt == 0) {
                        int b = readByte();
                        if (b < 0) return -1;
                        bit_buf = static_cast<uint8_t>(b);
                        bit_cnt = 8;
                    }
                    bit_cnt--;
                    out = (out << 1) | (bit_buf >> 7);
                    bit_buf <<= 1;
                }
                return static_cast<int32_t>(out);
            };

            auto readGamma = [&]() -> int32_t {
                int32_t b = readBits(1);
                if (b < 0) return -1;
                int bits = 0;
                uint32_t base = 0;
                while (true) {
                    bits++;
                    base = (base << 1) + static_cast<uint32_t>(b);
                    if (b == 0) break;
                    b = readBits(1);
                    if (b < 0) return -1;
                }
                int32_t extra = readBits(bits);
                if (extra < 0) return -1;
                return static_cast<int32_t>(base + static_cast<uint32_t>(extra));
            };

            const uint8_t* lit_tbl = ram + self + 0x1Cu;
            uint8_t* outp = ram + dst;
            int32_t rem = len;
            while (rem > 0) {
                int32_t code = readGamma();
                if (code < 0) break;
                if (code < 0x100) {
                    *outp++ = lit_tbl[code];
                    rem--;
                } else {
                    int32_t cnt = readGamma() + 3;
                    if (cnt > rem) cnt = rem;
                    if (cnt > 0) {
                        uint8_t* srcp = outp - code + 0x100;
                        rem -= cnt;
                        while (cnt-- > 0) *outp++ = *srcp++;
                    }
                }
            }

            ram[self + 0x11Cu] = bit_buf;
            mem_.write32(self + 0x120u, bit_cnt);
            mem_.write32(self + 0x928u, buf_ptr);
            mem_.write32(self + 0x92Cu, static_cast<uint32_t>(buf_rem));
            c.hleReturn(0u, 8u);
            return true;
        });
    }

    // 2) FadeAddClamp inner loop @ 0x004E8F5B -> exit @ 0x004E9058
    static const uint8_t kSigFadeAdd[] = {0x33, 0xC0, 0x3B, 0xF0, 0x0F, 0x8E, 0x87, 0x00};
    if (matchBytes(mem_, 0x004E8F5Bu, kSigFadeAdd, sizeof(kSigFadeAdd))) {
        cpu_.addEipHook(0x004E8F5Bu, [this](X86Cpu& c) -> bool {
            uint32_t self = c.regs[ECX];
            uint32_t esp = c.regs[ESP];
            uint32_t count = mem_.read32(self + 0x24u);
            uint32_t srcR_va = c.regs[EDX];
            uint32_t srcG_va = mem_.read32(esp + 0x2Cu);
            uint32_t srcB_va = c.regs[EBX];
            uint32_t dstR_va = c.regs[EBP];
            uint32_t dstG_va = c.regs[EDI];
            uint32_t dstB_va = mem_.read32(esp + 0x24u);
            if (!mem_.isValidRange(srcR_va, count) || !mem_.isValidRange(srcG_va, count) || !mem_.isValidRange(srcB_va, count) ||
                !mem_.isValidRange(dstR_va, count) || !mem_.isValidRange(dstG_va, count) || !mem_.isValidRange(dstB_va, count)) {
                return false;
            }
            uint8_t* ram = mem_.raw();
            const uint8_t* sR = ram + srcR_va;
            const uint8_t* sG = ram + srcG_va;
            const uint8_t* sB = ram + srcB_va;
            uint8_t* dR = ram + dstR_va;
            uint8_t* dG = ram + dstG_va;
            uint8_t* dB = ram + dstB_va;
            int32_t deltaR = static_cast<int32_t>(mem_.read32(esp + 0x28u));
            int32_t deltaG = static_cast<int32_t>(mem_.read32(esp + 0x20u));
            int32_t deltaB = static_cast<int32_t>(mem_.read32(esp + 0x18u));
            int32_t sign = static_cast<int32_t>(c.regs[ESI]);

            if (sign > 0) {
                uint32_t maxR = mem_.read32(self + 0x3Cu);
                uint32_t maxG = mem_.read32(self + 0x40u);
                uint32_t maxB = mem_.read32(self + 0x44u);
                for (uint32_t i = 0; i < count; ++i) {
                    uint32_t r = sR[i] + static_cast<uint32_t>(deltaR); dR[i] = static_cast<uint8_t>(r > maxR ? maxR : r);
                    uint32_t g = sG[i] + static_cast<uint32_t>(deltaG); dG[i] = static_cast<uint8_t>(g > maxG ? maxG : g);
                    uint32_t b = sB[i] + static_cast<uint32_t>(deltaB); dB[i] = static_cast<uint8_t>(b > maxB ? maxB : b);
                }
            } else {
                for (uint32_t i = 0; i < count; ++i) {
                    int32_t r = static_cast<int32_t>(sR[i]) + deltaR; dR[i] = static_cast<uint8_t>(r < 0 ? 0 : r);
                    int32_t g = static_cast<int32_t>(sG[i]) + deltaG; dG[i] = static_cast<uint8_t>(g < 0 ? 0 : g);
                    int32_t b = static_cast<int32_t>(sB[i]) + deltaB; dB[i] = static_cast<uint8_t>(b < 0 ? 0 : b);
                }
            }
            c.eip = 0x004E9058u;
            return true;
        });
    }

    // 3) PlanarRgb16Pack inner loop @ 0x004E9165 -> Unlock @ 0x004E92C1
    static const uint8_t kSigRgb16Pack[] = {0x8B, 0x5E, 0x20, 0xC7, 0x44, 0x24, 0x10, 0x00};
    if (matchBytes(mem_, 0x004E9165u, kSigRgb16Pack, sizeof(kSigRgb16Pack))) {
        cpu_.addEipHook(0x004E9165u, [this](X86Cpu& c) -> bool {
            uint32_t self = c.regs[ESI];
            uint32_t esp = c.regs[ESP];
            int32_t w = static_cast<int32_t>(c.regs[EAX]);
            int32_t h = static_cast<int32_t>(mem_.read32(self + 0x20u));
            if (w <= 0 || h <= 0) { c.eip = 0x004E92C1u; return true; }
            uint32_t count = static_cast<uint32_t>(w) * static_cast<uint32_t>(h);
            uint32_t srcR_va = c.regs[EDX];
            uint32_t srcG_va = c.regs[EDI];
            uint32_t srcB_va = c.regs[EBP];
            uint32_t dst_va = mem_.read32(esp + 0x48u);
            uint32_t pitch = mem_.read32(esp + 0x18u);
            if (!mem_.isValidRange(srcR_va, count) || !mem_.isValidRange(srcG_va, count) || !mem_.isValidRange(srcB_va, count) ||
                !mem_.isValidRange(dst_va, pitch * static_cast<uint32_t>(h))) {
                return false;
            }
            uint8_t* ram = mem_.raw();
            const uint8_t* sR = ram + srcR_va;
            const uint8_t* sG = ram + srcG_va;
            const uint8_t* sB = ram + srcB_va;
            uint32_t shR = mem_.read32(self + 0x30u) & 31u;
            uint32_t shG = mem_.read32(self + 0x34u) & 31u;
            uint32_t shB = mem_.read32(self + 0x38u) & 31u;

            for (int32_t y = 0; y < h; ++y) {
                uint16_t* row = reinterpret_cast<uint16_t*>(ram + dst_va + static_cast<uint32_t>(y) * pitch);
                for (int32_t x = 0; x < w; ++x) {
                    row[x] = static_cast<uint16_t>((static_cast<uint32_t>(*sR++) << shR) |
                                                   (static_cast<uint32_t>(*sG++) << shG) |
                                                   (static_cast<uint32_t>(*sB++) << shB));
                }
            }
            c.eip = 0x004E92C1u;
            return true;
        });
    }

    // 4) PlanarRgb16Unpack inner loop @ 0x004E8B26 -> Unlock @ 0x004E8CB1
    static const uint8_t kSigRgb16Unpack[] = {0x8B, 0x56, 0x20, 0xC7, 0x44, 0x24, 0x10, 0x00};
    if (matchBytes(mem_, 0x004E8B26u, kSigRgb16Unpack, sizeof(kSigRgb16Unpack))) {
        cpu_.addEipHook(0x004E8B26u, [this](X86Cpu& c) -> bool {
            uint32_t self = c.regs[ESI];
            uint32_t esp = c.regs[ESP];
            int32_t w = static_cast<int32_t>(c.regs[ECX]);
            int32_t h = static_cast<int32_t>(mem_.read32(self + 0x20u));
            if (w <= 0 || h <= 0) { c.eip = 0x004E8CB1u; return true; }
            uint32_t count = static_cast<uint32_t>(w) * static_cast<uint32_t>(h);
            uint32_t dstR_va = c.regs[EBX];
            uint32_t dstG_va = c.regs[EBP];
            uint32_t dstB_va = c.regs[EDI];
            uint32_t src_va = mem_.read32(esp + 0x54u);
            uint32_t pitch = mem_.read32(esp + 0x18u);
            if (!mem_.isValidRange(dstR_va, count) || !mem_.isValidRange(dstG_va, count) || !mem_.isValidRange(dstB_va, count) ||
                !mem_.isValidRange(src_va, pitch * static_cast<uint32_t>(h))) {
                return false;
            }
            uint8_t* ram = mem_.raw();
            uint8_t* dR = ram + dstR_va;
            uint8_t* dG = ram + dstG_va;
            uint8_t* dB = ram + dstB_va;
            uint32_t maskR = mem_.read32(esp + 0x24u);
            uint32_t maskG = mem_.read32(esp + 0x2Cu);
            uint32_t maskB = mem_.read32(esp + 0x28u);
            uint32_t shR = mem_.read32(self + 0x30u) & 31u;
            uint32_t shG = mem_.read32(self + 0x34u) & 31u;
            uint32_t shB = mem_.read32(self + 0x38u) & 31u;
            uint32_t max_v = mem_.read32(self + 0x28u);

            for (int32_t y = 0; y < h; ++y) {
                const uint16_t* row = reinterpret_cast<const uint16_t*>(ram + src_va + static_cast<uint32_t>(y) * pitch);
                for (int32_t x = 0; x < w; ++x) {
                    uint32_t px = row[x];
                    uint32_t r = (px & maskR) >> shR;
                    uint32_t g = (px & maskG) >> shG;
                    uint32_t b = (px & maskB) >> shB;
                    if (r > max_v) max_v = r;
                    if (g > max_v) max_v = g;
                    if (b > max_v) max_v = b;
                    *dR++ = static_cast<uint8_t>(r);
                    *dG++ = static_cast<uint8_t>(g);
                    *dB++ = static_cast<uint8_t>(b);
                }
            }
            mem_.write32(self + 0x28u, max_v);
            c.regs[EBX] = dstR_va + count;
            c.regs[EBP] = dstG_va + count;
            c.regs[EDI] = dstB_va + count;
            c.eip = 0x004E8CB1u;
            return true;
        });
    }

    installRemasterHooks();
    return true;
}

void Dk4Runner::stepFrame(uint32_t max_insns) {
    if (cpu_.faulted || env_.processExited()) return;
    tickRemasterMacro();
    tickPhase4Modifiers();
    env_.empty_peek_count = 0;
    cpu_.run(max_insns);
    // Advance virtual clock scaled by speed_mult (1x / 2x / 4x)
    int mult = env_.speed_mult > 0 ? env_.speed_mult : 1;
    env_.advanceTimeMs(static_cast<uint32_t>(16 * mult));
}

void Dk4Runner::sendMouseMove(int x, int y) {
    env_.setMousePos(x, y);
}

void Dk4Runner::sendMouseButton(int button, bool down) {
    if (button == 0 && down && isInOcean() && !isSubMenuOpen() &&
        env_.mouse_x >= 532 && env_.mouse_x <= 564 &&
        env_.mouse_y >= 428 && env_.mouse_y <= 460) {
        ++ocean_search_seq_;
    }
    env_.setMouseButton(button, down);
}

void Dk4Runner::sendKey(uint8_t vk, bool down) {
    env_.setKeyState(vk, down);
}

bool Dk4Runner::isSubMenuOpen() const {
    if (cpu_.faulted || env_.processExited() || !reached_winmain_) return false;
    uint32_t top_win = mem_.read32(0x0059DF88u + 0x10u);
    uint32_t root_win = mem_.read32(0x0059DF88u + 0x14u);
    return root_win != 0u && top_win != 0u && top_win != root_win;
}

bool Dk4Runner::isOceanBaseScreen() const {
    if (isSubMenuOpen()) return false;
    int fw = env_.fbWidth();
    int fh = env_.fbHeight();
    const auto& fb = env_.fbArgb();
    if (fw != 640 || fh != 480 || fb.size() < 640u * 480u) return false;
    // Check black background corner of ship-sail box (524, 248) and green sail oval (596, 214)
    uint32_t box_px = fb[248 * 640 + 524];
    int br = (box_px >> 16) & 0xFF, bg = (box_px >> 8) & 0xFF, bb = box_px & 0xFF;
    if (br > 20 || bg > 20 || bb > 20) return false;
    uint32_t oval_px = fb[214 * 640 + 596];
    int or_ = (oval_px >> 16) & 0xFF, og = (oval_px >> 8) & 0xFF, ob = oval_px & 0xFF;
    return og > or_ + 4 && og > ob + 10 && og >= 80;
}

bool Dk4Runner::dumpFramebufferPng(const std::string& path) const {
    return writePngArgb(path, env_.fbWidth(), env_.fbHeight(), env_.fbArgb());
}

StepStats Dk4Runner::stats() const {
    StepStats s;
    s.total_insns = cpu_.insn_count;
    s.frames = env_.frameCounter();
    s.reached_winmain = reached_winmain_;
    s.faulted = cpu_.faulted;
    s.exited = env_.processExited();
    return s;
}

} // namespace dk4
