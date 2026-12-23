#pragma once
#include "dk4/memory.h"
#include <cstdint>
#include <functional>
#include <string>
#include <unordered_map>
#include <vector>

namespace dk4 {

enum Reg32 : uint8_t {
    EAX = 0, ECX = 1, EDX = 2, EBX = 3,
    ESP = 4, EBP = 5, ESI = 6, EDI = 7
};

constexpr uint32_t FLAG_CF = 0x0001u;
constexpr uint32_t FLAG_PF = 0x0004u;
constexpr uint32_t FLAG_AF = 0x0010u;
constexpr uint32_t FLAG_ZF = 0x0040u;
constexpr uint32_t FLAG_SF = 0x0080u;
constexpr uint32_t FLAG_DF = 0x0400u;
constexpr uint32_t FLAG_OF = 0x0800u;

struct X87State {
    double st[8] = {0};
    int top = 0;
    uint16_t cw = 0x037F;
    uint16_t sw = 0x0000;
    uint16_t tw = 0xFFFF;

    void reset() {
        for (int i = 0; i < 8; ++i) st[i] = 0.0;
        top = 0;
        cw = 0x037F;
        sw = 0;
        tw = 0xFFFF;
    }

    inline double& reg(int i) { return st[(top + i) & 7]; }
    inline double reg(int i) const { return st[(top + i) & 7]; }
    inline void push(double v) {
        top = (top - 1) & 7;
        st[top] = v;
        sw = (sw & ~0x3800u) | ((top & 7) << 11);
    }
    inline double pop() {
        double v = st[top];
        top = (top + 1) & 7;
        sw = (sw & ~0x3800u) | ((top & 7) << 11);
        return v;
    }
};

class X86Cpu {
public:
    using HleCallback = std::function<void(X86Cpu&, uint32_t stub_addr)>;
    using EipHook = std::function<bool(X86Cpu&)>; // return true if hook handled instruction/return

    explicit X86Cpu(GuestMemory& mem);

    void reset();

    GuestMemory& mem() { return mem_; }
    const GuestMemory& mem() const { return mem_; }

    uint32_t regs[8] = {0};
    uint32_t eip = 0;
    uint32_t eflags = 0x00000202u;
    uint32_t fs_base = GUEST_TEB_BASE;
    X87State fpu;

    uint64_t insn_count = 0;
    bool halted = false;
    bool yield_requested = false;
    bool faulted = false;
    std::string fault_msg;

    void setHleCallback(HleCallback cb) { hle_cb_ = std::move(cb); }
    void addEipHook(uint32_t addr, EipHook hook) { eip_hooks_[addr] = std::move(hook); }
    void removeEipHook(uint32_t addr) { eip_hooks_.erase(addr); }

    // Execute up to max_insns instructions, stopping early on yield, halt, or fault.
    uint32_t run(uint32_t max_insns);

    // Execute a single instruction (or HLE stub if eip is in HLE region).
    bool step();

    // Call a guest stdcall function synchronously (for WndProc, DllMain, Enum callbacks, etc.)
    uint32_t callGuestStdcall(uint32_t func_addr, const std::vector<uint32_t>& args, uint32_t max_insns = 5000000);
    uint32_t callGuestCdecl(uint32_t func_addr, const std::vector<uint32_t>& args, uint32_t max_insns = 5000000);

    // Stack helpers
    void push32(uint32_t v);
    uint32_t pop32();
    uint32_t arg(uint32_t index) const; // [ESP + 4 + index*4] at function entry (before popping retaddr)

    // Return from HLE stub: sets EAX, pops retaddr into EIP, pops arg_bytes for stdcall (0 for cdecl)
    void hleReturn(uint32_t ret_val, uint32_t arg_bytes);

    void raiseFault(const std::string& msg);

private:
    GuestMemory& mem_;
    HleCallback hle_cb_;
    std::unordered_map<uint32_t, EipHook> eip_hooks_;

    // Register accessors
    uint8_t getReg8(uint8_t r) const;
    void setReg8(uint8_t r, uint8_t v);
    uint16_t getReg16(uint8_t r) const;
    void setReg16(uint8_t r, uint16_t v);

    // Instruction fetch helpers
    uint8_t fetch8();
    uint16_t fetch16();
    uint32_t fetch32();

    // Memory access with fault checking
    uint8_t r8(uint32_t addr);
    uint16_t r16(uint32_t addr);
    uint32_t r32(uint32_t addr);
    uint64_t r64(uint32_t addr);
    void w8(uint32_t addr, uint8_t v);
    void w16(uint32_t addr, uint16_t v);
    void w32(uint32_t addr, uint32_t v);
    void w64(uint32_t addr, uint64_t v);

    // ModR/M decoding
    struct ModRM {
        uint8_t mod;
        uint8_t reg;
        uint8_t rm;
        bool is_mem;
        uint32_t addr;
    };
    ModRM decodeModRM(uint32_t seg_base, bool addr16);

    uint8_t readRM8(const ModRM& m);
    void writeRM8(const ModRM& m, uint8_t v);
    uint16_t readRM16(const ModRM& m);
    void writeRM16(const ModRM& m, uint16_t v);
    uint32_t readRM32(const ModRM& m);
    void writeRM32(const ModRM& m, uint32_t v);

    // Flag & ALU helpers
    bool evalCond(uint8_t cc) const;
    void setFlag(uint32_t mask, bool v);
    bool getFlag(uint32_t mask) const { return (eflags & mask) != 0; }
    static bool parity8(uint8_t v);
    void setZSP8(uint8_t v);
    void setZSP16(uint16_t v);
    void setZSP32(uint32_t v);

    uint8_t aluAdd8(uint8_t a, uint8_t b, bool cf = false);
    uint16_t aluAdd16(uint16_t a, uint16_t b, bool cf = false);
    uint32_t aluAdd32(uint32_t a, uint32_t b, bool cf = false);
    uint8_t aluSub8(uint8_t a, uint8_t b, bool cf = false);
    uint16_t aluSub16(uint16_t a, uint16_t b, bool cf = false);
    uint32_t aluSub32(uint32_t a, uint32_t b, bool cf = false);
    uint8_t aluLogic8(uint8_t res);
    uint16_t aluLogic16(uint16_t res);
    uint32_t aluLogic32(uint32_t res);

    uint8_t aluShift8(uint8_t op, uint8_t val, uint8_t cnt);
    uint16_t aluShift16(uint8_t op, uint16_t val, uint8_t cnt);
    uint32_t aluShift32(uint8_t op, uint32_t val, uint8_t cnt);

    void exec0F(bool op16, bool addr16, uint32_t seg_base);
    void execFPU(uint8_t esc, uint32_t seg_base, bool addr16);
    void fpuCompare(double a, double b, bool set_eflags = false);
};

} // namespace dk4
