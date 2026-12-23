#include "dk4/x86_cpu.h"
#include <cmath>
#include <cstdio>
#include <cstring>

namespace dk4 {

X86Cpu::X86Cpu(GuestMemory& mem) : mem_(mem) {
    reset();
}

void X86Cpu::reset() {
    for (int i = 0; i < 8; ++i) regs[i] = 0;
    regs[ESP] = GUEST_STACK_TOP;
    eip = 0;
    eflags = 0x00000202u;
    fs_base = GUEST_TEB_BASE;
    fpu.reset();
    insn_count = 0;
    halted = false;
    yield_requested = false;
    faulted = false;
    fault_msg.clear();
}

void X86Cpu::raiseFault(const std::string& msg) {
    if (!faulted) {
        faulted = true;
        fault_msg = msg;
    }
}

uint8_t X86Cpu::getReg8(uint8_t r) const {
    if (r < 4) return static_cast<uint8_t>(regs[r] & 0xFFu);
    return static_cast<uint8_t>((regs[r - 4] >> 8) & 0xFFu);
}

void X86Cpu::setReg8(uint8_t r, uint8_t v) {
    if (r < 4) regs[r] = (regs[r] & 0xFFFFFF00u) | v;
    else regs[r - 4] = (regs[r - 4] & 0xFFFF00FFu) | (static_cast<uint32_t>(v) << 8);
}

uint16_t X86Cpu::getReg16(uint8_t r) const {
    return static_cast<uint16_t>(regs[r] & 0xFFFFu);
}

void X86Cpu::setReg16(uint8_t r, uint16_t v) {
    regs[r] = (regs[r] & 0xFFFF0000u) | v;
}

uint8_t X86Cpu::fetch8() {
    bool ok = false;
    uint8_t v = mem_.read8(eip, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Instruction fetch fault at EIP=0x%08X", eip);
        raiseFault(buf);
        return 0;
    }
    eip += 1;
    return v;
}

uint16_t X86Cpu::fetch16() {
    bool ok = false;
    uint16_t v = mem_.read16(eip, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Instruction fetch16 fault at EIP=0x%08X", eip);
        raiseFault(buf);
        return 0;
    }
    eip += 2;
    return v;
}

uint32_t X86Cpu::fetch32() {
    bool ok = false;
    uint32_t v = mem_.read32(eip, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Instruction fetch32 fault at EIP=0x%08X", eip);
        raiseFault(buf);
        return 0;
    }
    eip += 4;
    return v;
}

uint8_t X86Cpu::r8(uint32_t addr) {
    bool ok = false;
    uint8_t v = mem_.read8(addr, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Read8 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
    return v;
}

uint16_t X86Cpu::r16(uint32_t addr) {
    bool ok = false;
    uint16_t v = mem_.read16(addr, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Read16 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
    return v;
}

uint32_t X86Cpu::r32(uint32_t addr) {
    bool ok = false;
    uint32_t v = mem_.read32(addr, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Read32 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
    return v;
}

uint64_t X86Cpu::r64(uint32_t addr) {
    bool ok = false;
    uint64_t v = mem_.read64(addr, &ok);
    if (!ok) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Read64 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
    return v;
}

void X86Cpu::w8(uint32_t addr, uint8_t v) {
    if (!mem_.write8(addr, v)) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Write8 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
}

void X86Cpu::w16(uint32_t addr, uint16_t v) {
    if (!mem_.write16(addr, v)) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Write16 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
}

void X86Cpu::w32(uint32_t addr, uint32_t v) {
    if (!mem_.write32(addr, v)) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Write32 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
}

void X86Cpu::w64(uint32_t addr, uint64_t v) {
    if (!mem_.write64(addr, v)) {
        char buf[128];
        std::snprintf(buf, sizeof(buf), "Write64 fault at 0x%08X (EIP=0x%08X)", addr, eip);
        raiseFault(buf);
    }
}

void X86Cpu::push32(uint32_t v) {
    regs[ESP] -= 4;
    w32(regs[ESP], v);
}

uint32_t X86Cpu::pop32() {
    uint32_t v = r32(regs[ESP]);
    regs[ESP] += 4;
    return v;
}

uint32_t X86Cpu::arg(uint32_t index) const {
    return mem_.read32(regs[ESP] + 4u + index * 4u);
}

void X86Cpu::hleReturn(uint32_t ret_val, uint32_t arg_bytes) {
    regs[EAX] = ret_val;
    uint32_t ret_addr = pop32();
    regs[ESP] += arg_bytes;
    eip = ret_addr;
}

X86Cpu::ModRM X86Cpu::decodeModRM(uint32_t seg_base, bool addr16) {
    uint8_t b = fetch8();
    ModRM m;
    m.mod = (b >> 6) & 3;
    m.reg = (b >> 3) & 7;
    m.rm  = b & 7;
    if (m.mod == 3) {
        m.is_mem = false;
        m.addr = 0;
        return m;
    }
    m.is_mem = true;
    uint32_t ea = 0;
    if (!addr16) {
        if (m.rm == 4) {
            uint8_t sib = fetch8();
            uint8_t scale = (sib >> 6) & 3;
            uint8_t index = (sib >> 3) & 7;
            uint8_t base  = sib & 7;
            if (base == 5 && m.mod == 0) {
                ea = fetch32();
            } else {
                ea = regs[base];
            }
            if (index != 4) {
                ea += regs[index] << scale;
            }
            if (m.mod == 1) ea += static_cast<uint32_t>(static_cast<int32_t>(static_cast<int8_t>(fetch8())));
            else if (m.mod == 2) ea += fetch32();
        } else if (m.rm == 5 && m.mod == 0) {
            ea = fetch32();
        } else {
            ea = regs[m.rm];
            if (m.mod == 1) ea += static_cast<uint32_t>(static_cast<int32_t>(static_cast<int8_t>(fetch8())));
            else if (m.mod == 2) ea += fetch32();
        }
    } else {
        uint16_t ea16 = 0;
        switch (m.rm) {
            case 0: ea16 = getReg16(EBX) + getReg16(ESI); break;
            case 1: ea16 = getReg16(EBX) + getReg16(EDI); break;
            case 2: ea16 = getReg16(EBP) + getReg16(ESI); break;
            case 3: ea16 = getReg16(EBP) + getReg16(EDI); break;
            case 4: ea16 = getReg16(ESI); break;
            case 5: ea16 = getReg16(EDI); break;
            case 6: ea16 = (m.mod == 0) ? fetch16() : getReg16(EBP); break;
            case 7: ea16 = getReg16(EBX); break;
        }
        if (m.mod == 1) ea16 = static_cast<uint16_t>(ea16 + static_cast<int8_t>(fetch8()));
        else if (m.mod == 2) ea16 = static_cast<uint16_t>(ea16 + fetch16());
        ea = ea16;
    }
    m.addr = seg_base + ea;
    return m;
}

uint8_t X86Cpu::readRM8(const ModRM& m) { return m.is_mem ? r8(m.addr) : getReg8(m.rm); }
void X86Cpu::writeRM8(const ModRM& m, uint8_t v) { if (m.is_mem) w8(m.addr, v); else setReg8(m.rm, v); }
uint16_t X86Cpu::readRM16(const ModRM& m) { return m.is_mem ? r16(m.addr) : getReg16(m.rm); }
void X86Cpu::writeRM16(const ModRM& m, uint16_t v) { if (m.is_mem) w16(m.addr, v); else setReg16(m.rm, v); }
uint32_t X86Cpu::readRM32(const ModRM& m) { return m.is_mem ? r32(m.addr) : regs[m.rm]; }
void X86Cpu::writeRM32(const ModRM& m, uint32_t v) { if (m.is_mem) w32(m.addr, v); else regs[m.rm] = v; }

void X86Cpu::setFlag(uint32_t mask, bool v) {
    if (v) eflags |= mask;
    else eflags &= ~mask;
}

bool X86Cpu::parity8(uint8_t v) {
    v ^= v >> 4;
    v ^= v >> 2;
    v ^= v >> 1;
    return (v & 1) == 0;
}

void X86Cpu::setZSP8(uint8_t v) {
    setFlag(FLAG_ZF, v == 0);
    setFlag(FLAG_SF, (v & 0x80u) != 0);
    setFlag(FLAG_PF, parity8(v));
}

void X86Cpu::setZSP16(uint16_t v) {
    setFlag(FLAG_ZF, v == 0);
    setFlag(FLAG_SF, (v & 0x8000u) != 0);
    setFlag(FLAG_PF, parity8(static_cast<uint8_t>(v)));
}

void X86Cpu::setZSP32(uint32_t v) {
    setFlag(FLAG_ZF, v == 0);
    setFlag(FLAG_SF, (v & 0x80000000u) != 0);
    setFlag(FLAG_PF, parity8(static_cast<uint8_t>(v)));
}

bool X86Cpu::evalCond(uint8_t cc) const {
    bool cf = getFlag(FLAG_CF);
    bool zf = getFlag(FLAG_ZF);
    bool sf = getFlag(FLAG_SF);
    bool of = getFlag(FLAG_OF);
    bool pf = getFlag(FLAG_PF);
    switch (cc & 0xF) {
        case 0x0: return of;
        case 0x1: return !of;
        case 0x2: return cf;
        case 0x3: return !cf;
        case 0x4: return zf;
        case 0x5: return !zf;
        case 0x6: return cf || zf;
        case 0x7: return !cf && !zf;
        case 0x8: return sf;
        case 0x9: return !sf;
        case 0xA: return pf;
        case 0xB: return !pf;
        case 0xC: return sf != of;
        case 0xD: return sf == of;
        case 0xE: return zf || (sf != of);
        case 0xF: return !zf && (sf == of);
    }
    return false;
}

uint8_t X86Cpu::aluAdd8(uint8_t a, uint8_t b, bool cf) {
    uint32_t c = cf ? 1u : 0u;
    uint32_t r = static_cast<uint32_t>(a) + b + c;
    uint8_t res = static_cast<uint8_t>(r);
    setFlag(FLAG_CF, r > 0xFFu);
    setFlag(FLAG_OF, ((~(a ^ b) & (a ^ res)) & 0x80u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP8(res);
    return res;
}

uint16_t X86Cpu::aluAdd16(uint16_t a, uint16_t b, bool cf) {
    uint32_t c = cf ? 1u : 0u;
    uint32_t r = static_cast<uint32_t>(a) + b + c;
    uint16_t res = static_cast<uint16_t>(r);
    setFlag(FLAG_CF, r > 0xFFFFu);
    setFlag(FLAG_OF, ((~(a ^ b) & (a ^ res)) & 0x8000u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP16(res);
    return res;
}

uint32_t X86Cpu::aluAdd32(uint32_t a, uint32_t b, bool cf) {
    uint64_t c = cf ? 1u : 0u;
    uint64_t r = static_cast<uint64_t>(a) + b + c;
    uint32_t res = static_cast<uint32_t>(r);
    setFlag(FLAG_CF, r > 0xFFFFFFFFull);
    setFlag(FLAG_OF, ((~(a ^ b) & (a ^ res)) & 0x80000000u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP32(res);
    return res;
}

uint8_t X86Cpu::aluSub8(uint8_t a, uint8_t b, bool cf) {
    uint32_t c = cf ? 1u : 0u;
    uint32_t r = static_cast<uint32_t>(a) - b - c;
    uint8_t res = static_cast<uint8_t>(r);
    setFlag(FLAG_CF, static_cast<uint32_t>(a) < static_cast<uint32_t>(b) + c);
    setFlag(FLAG_OF, (((a ^ b) & (a ^ res)) & 0x80u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP8(res);
    return res;
}

uint16_t X86Cpu::aluSub16(uint16_t a, uint16_t b, bool cf) {
    uint32_t c = cf ? 1u : 0u;
    uint32_t r = static_cast<uint32_t>(a) - b - c;
    uint16_t res = static_cast<uint16_t>(r);
    setFlag(FLAG_CF, static_cast<uint32_t>(a) < static_cast<uint32_t>(b) + c);
    setFlag(FLAG_OF, (((a ^ b) & (a ^ res)) & 0x8000u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP16(res);
    return res;
}

uint32_t X86Cpu::aluSub32(uint32_t a, uint32_t b, bool cf) {
    uint64_t c = cf ? 1u : 0u;
    uint64_t r = static_cast<uint64_t>(a) - b - c;
    uint32_t res = static_cast<uint32_t>(r);
    setFlag(FLAG_CF, static_cast<uint64_t>(a) < static_cast<uint64_t>(b) + c);
    setFlag(FLAG_OF, (((a ^ b) & (a ^ res)) & 0x80000000u) != 0);
    setFlag(FLAG_AF, ((a ^ b ^ res) & 0x10u) != 0);
    setZSP32(res);
    return res;
}

uint8_t X86Cpu::aluLogic8(uint8_t res) {
    setFlag(FLAG_CF, false);
    setFlag(FLAG_OF, false);
    setZSP8(res);
    return res;
}

uint16_t X86Cpu::aluLogic16(uint16_t res) {
    setFlag(FLAG_CF, false);
    setFlag(FLAG_OF, false);
    setZSP16(res);
    return res;
}

uint32_t X86Cpu::aluLogic32(uint32_t res) {
    setFlag(FLAG_CF, false);
    setFlag(FLAG_OF, false);
    setZSP32(res);
    return res;
}

uint8_t X86Cpu::aluShift8(uint8_t op, uint8_t val, uint8_t cnt) {
    cnt &= 0x1Fu;
    if (cnt == 0) return val;
    uint8_t res = val;
    switch (op) {
        case 0: { // ROL
            uint8_t c = cnt & 7;
            res = c ? static_cast<uint8_t>((val << c) | (val >> (8 - c))) : val;
            setFlag(FLAG_CF, (res & 1u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 7) ^ (res & 1u)) != 0);
            break;
        }
        case 1: { // ROR
            uint8_t c = cnt & 7;
            res = c ? static_cast<uint8_t>((val >> c) | (val << (8 - c))) : val;
            setFlag(FLAG_CF, (res & 0x80u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 7) ^ (res >> 6)) & 1u) != 0);
            break;
        }
        case 2: { // RCL
            uint8_t c = cnt % 9;
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < c; ++i) {
                bool new_cf = (tmp & 0x80u) != 0;
                tmp = ((tmp << 1) | (cf ? 1u : 0u)) & 0xFFu;
                cf = new_cf;
            }
            res = static_cast<uint8_t>(tmp);
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 7) ^ (cf ? 1u : 0u)) != 0);
            break;
        }
        case 3: { // RCR
            uint8_t c = cnt % 9;
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < c; ++i) {
                bool new_cf = (tmp & 1u) != 0;
                tmp = (tmp >> 1) | (cf ? 0x80u : 0u);
                cf = new_cf;
            }
            res = static_cast<uint8_t>(tmp);
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 7) ^ (res >> 6)) & 1u) != 0);
            break;
        }
        case 4: case 6: { // SHL/SAL
            bool cf = (cnt <= 8) ? (((val >> (8 - cnt)) & 1u) != 0) : false;
            res = (cnt < 8) ? static_cast<uint8_t>(val << cnt) : 0;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 7) ^ (cf ? 1u : 0u)) != 0);
            setZSP8(res);
            break;
        }
        case 5: { // SHR
            bool cf = (cnt <= 8) ? (((val >> (cnt - 1)) & 1u) != 0) : false;
            res = (cnt < 8) ? static_cast<uint8_t>(val >> cnt) : 0;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (val & 0x80u) != 0);
            setZSP8(res);
            break;
        }
        case 7: { // SAR
            int8_t sv = static_cast<int8_t>(val);
            bool cf = (cnt < 8) ? (((sv >> (cnt - 1)) & 1) != 0) : (sv < 0);
            res = static_cast<uint8_t>((cnt < 8) ? (sv >> cnt) : (sv < 0 ? -1 : 0));
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, false);
            setZSP8(res);
            break;
        }
    }
    return res;
}

uint16_t X86Cpu::aluShift16(uint8_t op, uint16_t val, uint8_t cnt) {
    cnt &= 0x1Fu;
    if (cnt == 0) return val;
    uint16_t res = val;
    switch (op) {
        case 0: {
            uint8_t c = cnt & 15;
            res = c ? static_cast<uint16_t>((val << c) | (val >> (16 - c))) : val;
            setFlag(FLAG_CF, (res & 1u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 15) ^ (res & 1u)) != 0);
            break;
        }
        case 1: {
            uint8_t c = cnt & 15;
            res = c ? static_cast<uint16_t>((val >> c) | (val << (16 - c))) : val;
            setFlag(FLAG_CF, (res & 0x8000u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 15) ^ (res >> 14)) & 1u) != 0);
            break;
        }
        case 2: {
            uint8_t c = cnt % 17;
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < c; ++i) {
                bool new_cf = (tmp & 0x8000u) != 0;
                tmp = ((tmp << 1) | (cf ? 1u : 0u)) & 0xFFFFu;
                cf = new_cf;
            }
            res = static_cast<uint16_t>(tmp);
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 15) ^ (cf ? 1u : 0u)) != 0);
            break;
        }
        case 3: {
            uint8_t c = cnt % 17;
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < c; ++i) {
                bool new_cf = (tmp & 1u) != 0;
                tmp = (tmp >> 1) | (cf ? 0x8000u : 0u);
                cf = new_cf;
            }
            res = static_cast<uint16_t>(tmp);
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 15) ^ (res >> 14)) & 1u) != 0);
            break;
        }
        case 4: case 6: {
            bool cf = (cnt <= 16) ? (((val >> (16 - cnt)) & 1u) != 0) : false;
            res = (cnt < 16) ? static_cast<uint16_t>(val << cnt) : 0;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 15) ^ (cf ? 1u : 0u)) != 0);
            setZSP16(res);
            break;
        }
        case 5: {
            bool cf = (cnt <= 16) ? (((val >> (cnt - 1)) & 1u) != 0) : false;
            res = (cnt < 16) ? static_cast<uint16_t>(val >> cnt) : 0;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (val & 0x8000u) != 0);
            setZSP16(res);
            break;
        }
        case 7: {
            int16_t sv = static_cast<int16_t>(val);
            bool cf = (cnt < 16) ? (((sv >> (cnt - 1)) & 1) != 0) : (sv < 0);
            res = static_cast<uint16_t>((cnt < 16) ? (sv >> cnt) : (sv < 0 ? -1 : 0));
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, false);
            setZSP16(res);
            break;
        }
    }
    return res;
}

uint32_t X86Cpu::aluShift32(uint8_t op, uint32_t val, uint8_t cnt) {
    cnt &= 0x1Fu;
    if (cnt == 0) return val;
    uint32_t res = val;
    switch (op) {
        case 0: {
            res = (val << cnt) | (val >> (32 - cnt));
            setFlag(FLAG_CF, (res & 1u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 31) ^ (res & 1u)) != 0);
            break;
        }
        case 1: {
            res = (val >> cnt) | (val << (32 - cnt));
            setFlag(FLAG_CF, (res & 0x80000000u) != 0);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 31) ^ (res >> 30)) & 1u) != 0);
            break;
        }
        case 2: {
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < cnt; ++i) {
                bool new_cf = (tmp & 0x80000000u) != 0;
                tmp = (tmp << 1) | (cf ? 1u : 0u);
                cf = new_cf;
            }
            res = tmp;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 31) ^ (cf ? 1u : 0u)) != 0);
            break;
        }
        case 3: {
            uint32_t tmp = val;
            bool cf = getFlag(FLAG_CF);
            for (uint8_t i = 0; i < cnt; ++i) {
                bool new_cf = (tmp & 1u) != 0;
                tmp = (tmp >> 1) | (cf ? 0x80000000u : 0u);
                cf = new_cf;
            }
            res = tmp;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (((res >> 31) ^ (res >> 30)) & 1u) != 0);
            break;
        }
        case 4: case 6: {
            bool cf = ((val >> (32 - cnt)) & 1u) != 0;
            res = val << cnt;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, ((res >> 31) ^ (cf ? 1u : 0u)) != 0);
            setZSP32(res);
            break;
        }
        case 5: {
            bool cf = ((val >> (cnt - 1)) & 1u) != 0;
            res = val >> cnt;
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, (val & 0x80000000u) != 0);
            setZSP32(res);
            break;
        }
        case 7: {
            int32_t sv = static_cast<int32_t>(val);
            bool cf = ((sv >> (cnt - 1)) & 1) != 0;
            res = static_cast<uint32_t>(sv >> cnt);
            setFlag(FLAG_CF, cf);
            if (cnt == 1) setFlag(FLAG_OF, false);
            setZSP32(res);
            break;
        }
    }
    return res;
}

uint32_t X86Cpu::run(uint32_t max_insns) {
    yield_requested = false;
    uint32_t ran = 0;
    while (ran < max_insns && !halted && !faulted && !yield_requested) {
        if (!step()) break;
        ++ran;
    }
    return ran;
}

uint32_t X86Cpu::callGuestStdcall(uint32_t func_addr, const std::vector<uint32_t>& args, uint32_t max_insns) {
    if (func_addr == 0 || faulted) return 0;
    // Save caller volatile/non-volatile state around nested callback
    uint32_t saved_eip = eip;
    uint32_t saved_eflags = eflags;
    uint32_t saved_regs[8];
    std::memcpy(saved_regs, regs, sizeof(regs));
    bool saved_yield = yield_requested;

    // Push args right-to-left, then sentinel return address
    for (int i = static_cast<int>(args.size()) - 1; i >= 0; --i) {
        push32(args[static_cast<size_t>(i)]);
    }
    push32(HLE_CALLBACK_RET);
    eip = func_addr;
    yield_requested = false;

    uint32_t ran = 0;
    while (ran < max_insns && !faulted && !halted && eip != HLE_CALLBACK_RET) {
        if (!step()) break;
        ++ran;
    }

    uint32_t ret = regs[EAX];
    std::memcpy(regs, saved_regs, sizeof(regs));
    eip = saved_eip;
    eflags = saved_eflags;
    yield_requested = saved_yield;
    return ret;
}

uint32_t X86Cpu::callGuestCdecl(uint32_t func_addr, const std::vector<uint32_t>& args, uint32_t max_insns) {
    // Since callGuestStdcall restores ESP from saved_regs, cdecl behaves identically for callers!
    return callGuestStdcall(func_addr, args, max_insns);
}

bool X86Cpu::step() {
    if (faulted || halted) return false;

    // Check EIP hooks (e.g., WinMain milestone or Tier 3 hooks)
    if (!eip_hooks_.empty()) {
        auto it = eip_hooks_.find(eip);
        if (it != eip_hooks_.end()) {
            if (it->second(*this)) {
                ++insn_count;
                return !faulted;
            }
        }
    }

    // Check HLE trampoline region
    if (eip >= HLE_TRAMPOLINE_BASE && eip < HLE_TRAMPOLINE_END) {
        if (eip == HLE_CALLBACK_RET || eip == HLE_EXIT_SENTINEL) {
            return false;
        }
        if (hle_cb_) {
            uint32_t stub = eip;
            ++insn_count;
            hle_cb_(*this, stub);
            return !faulted;
        }
        raiseFault("No HLE callback registered");
        return false;
    }

    uint32_t start_eip = eip;
    ++insn_count;

    bool op16 = false;
    bool addr16 = false;
    uint8_t rep = 0; // 0=none, 0xF2=REPNE, 0xF3=REP/REPE
    uint32_t seg_base = 0;

    // Decode prefixes
    uint8_t op = 0;
    for (int p = 0; p < 15; ++p) {
        op = fetch8();
        if (faulted) return false;
        if (op == 0x66) { op16 = true; continue; }
        if (op == 0x67) { addr16 = true; continue; }
        if (op == 0xF2 || op == 0xF3) { rep = op; continue; }
        if (op == 0x64) { seg_base = fs_base; continue; }
        if (op == 0x65 || op == 0x26 || op == 0x2E || op == 0x36 || op == 0x3E || op == 0xF0) { continue; }
        break;
    }

    auto aluOp8 = [&](uint8_t alu, uint8_t a, uint8_t b) -> uint8_t {
        switch (alu) {
            case 0: return aluAdd8(a, b, false);
            case 1: return aluLogic8(a | b);
            case 2: return aluAdd8(a, b, getFlag(FLAG_CF));
            case 3: return aluSub8(a, b, getFlag(FLAG_CF));
            case 4: return aluLogic8(a & b);
            case 5: return aluSub8(a, b, false);
            case 6: return aluLogic8(a ^ b);
            case 7: aluSub8(a, b, false); return a;
        }
        return a;
    };
    auto aluOp16 = [&](uint8_t alu, uint16_t a, uint16_t b) -> uint16_t {
        switch (alu) {
            case 0: return aluAdd16(a, b, false);
            case 1: return aluLogic16(a | b);
            case 2: return aluAdd16(a, b, getFlag(FLAG_CF));
            case 3: return aluSub16(a, b, getFlag(FLAG_CF));
            case 4: return aluLogic16(a & b);
            case 5: return aluSub16(a, b, false);
            case 6: return aluLogic16(a ^ b);
            case 7: aluSub16(a, b, false); return a;
        }
        return a;
    };
    auto aluOp32 = [&](uint8_t alu, uint32_t a, uint32_t b) -> uint32_t {
        switch (alu) {
            case 0: return aluAdd32(a, b, false);
            case 1: return aluLogic32(a | b);
            case 2: return aluAdd32(a, b, getFlag(FLAG_CF));
            case 3: return aluSub32(a, b, getFlag(FLAG_CF));
            case 4: return aluLogic32(a & b);
            case 5: return aluSub32(a, b, false);
            case 6: return aluLogic32(a ^ b);
            case 7: aluSub32(a, b, false); return a;
        }
        return a;
    };

    // Group 0x00..0x3F: standard ALU ops (ADD, OR, ADC, SBB, AND, SUB, XOR, CMP)
    if (op < 0x40 && (op & 7) < 6) {
        uint8_t alu = (op >> 3) & 7;
        uint8_t mode = op & 7;
        if (mode == 0) { // r/m8, r8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t res = aluOp8(alu, readRM8(m), getReg8(m.reg));
            if (alu != 7) writeRM8(m, res);
            return !faulted;
        } else if (mode == 1) { // r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                uint16_t res = aluOp16(alu, readRM16(m), getReg16(m.reg));
                if (alu != 7) writeRM16(m, res);
            } else {
                uint32_t res = aluOp32(alu, readRM32(m), regs[m.reg]);
                if (alu != 7) writeRM32(m, res);
            }
            return !faulted;
        } else if (mode == 2) { // r8, r/m8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t res = aluOp8(alu, getReg8(m.reg), readRM8(m));
            if (alu != 7) setReg8(m.reg, res);
            return !faulted;
        } else if (mode == 3) { // r, r/m
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                uint16_t res = aluOp16(alu, getReg16(m.reg), readRM16(m));
                if (alu != 7) setReg16(m.reg, res);
            } else {
                uint32_t res = aluOp32(alu, regs[m.reg], readRM32(m));
                if (alu != 7) regs[m.reg] = res;
            }
            return !faulted;
        } else if (mode == 4) { // AL, imm8
            uint8_t imm = fetch8();
            uint8_t res = aluOp8(alu, getReg8(0), imm);
            if (alu != 7) setReg8(0, res);
            return !faulted;
        } else { // EAX/AX, imm
            if (op16) {
                uint16_t imm = fetch16();
                uint16_t res = aluOp16(alu, getReg16(EAX), imm);
                if (alu != 7) setReg16(EAX, res);
            } else {
                uint32_t imm = fetch32();
                uint32_t res = aluOp32(alu, regs[EAX], imm);
                if (alu != 7) regs[EAX] = res;
            }
            return !faulted;
        }
    }

    switch (op) {
        case 0x0F:
            exec0F(op16, addr16, seg_base);
            return !faulted;

        // INC r16/r32
        case 0x40: case 0x41: case 0x42: case 0x43:
        case 0x44: case 0x45: case 0x46: case 0x47: {
            uint8_t r = op - 0x40;
            bool old_cf = getFlag(FLAG_CF);
            if (op16) setReg16(r, aluAdd16(getReg16(r), 1));
            else regs[r] = aluAdd32(regs[r], 1);
            setFlag(FLAG_CF, old_cf);
            return !faulted;
        }
        // DEC r16/r32
        case 0x48: case 0x49: case 0x4A: case 0x4B:
        case 0x4C: case 0x4D: case 0x4E: case 0x4F: {
            uint8_t r = op - 0x48;
            bool old_cf = getFlag(FLAG_CF);
            if (op16) setReg16(r, aluSub16(getReg16(r), 1));
            else regs[r] = aluSub32(regs[r], 1);
            setFlag(FLAG_CF, old_cf);
            return !faulted;
        }
        // PUSH r
        case 0x50: case 0x51: case 0x52: case 0x53:
        case 0x54: case 0x55: case 0x56: case 0x57: {
            uint8_t r = op - 0x50;
            if (op16) { regs[ESP] -= 2; w16(regs[ESP], getReg16(r)); }
            else push32(regs[r]);
            return !faulted;
        }
        // POP r
        case 0x58: case 0x59: case 0x5A: case 0x5B:
        case 0x5C: case 0x5D: case 0x5E: case 0x5F: {
            uint8_t r = op - 0x58;
            if (op16) { uint16_t v = r16(regs[ESP]); regs[ESP] += 2; setReg16(r, v); }
            else regs[r] = pop32();
            return !faulted;
        }
        case 0x60: { // PUSHAD
            uint32_t old_esp = regs[ESP];
            push32(regs[EAX]); push32(regs[ECX]); push32(regs[EDX]); push32(regs[EBX]);
            push32(old_esp);   push32(regs[EBP]); push32(regs[ESI]); push32(regs[EDI]);
            return !faulted;
        }
        case 0x61: { // POPAD
            regs[EDI] = pop32(); regs[ESI] = pop32(); regs[EBP] = pop32();
            (void)pop32(); // skip ESP
            regs[EBX] = pop32(); regs[EDX] = pop32(); regs[ECX] = pop32(); regs[EAX] = pop32();
            return !faulted;
        }
        case 0x68: { // PUSH imm32/imm16
            if (op16) { uint16_t v = fetch16(); regs[ESP] -= 2; w16(regs[ESP], v); }
            else push32(fetch32());
            return !faulted;
        }
        case 0x6A: { // PUSH imm8 (sign-extended)
            int8_t imm = static_cast<int8_t>(fetch8());
            if (op16) { regs[ESP] -= 2; w16(regs[ESP], static_cast<uint16_t>(static_cast<int16_t>(imm))); }
            else push32(static_cast<uint32_t>(static_cast<int32_t>(imm)));
            return !faulted;
        }
        case 0x69: case 0x6B: { // IMUL r, r/m, imm
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                int16_t a = static_cast<int16_t>(readRM16(m));
                int16_t b = (op == 0x69) ? static_cast<int16_t>(fetch16()) : static_cast<int16_t>(static_cast<int8_t>(fetch8()));
                int32_t prod = static_cast<int32_t>(a) * b;
                setReg16(m.reg, static_cast<uint16_t>(prod));
                bool ov = (prod != static_cast<int16_t>(prod));
                setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
            } else {
                int32_t a = static_cast<int32_t>(readRM32(m));
                int32_t b = (op == 0x69) ? static_cast<int32_t>(fetch32()) : static_cast<int32_t>(static_cast<int8_t>(fetch8()));
                int64_t prod = static_cast<int64_t>(a) * b;
                regs[m.reg] = static_cast<uint32_t>(prod);
                bool ov = (prod != static_cast<int32_t>(prod));
                setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
            }
            return !faulted;
        }

        // Jcc rel8 (0x70..0x7F)
        case 0x70: case 0x71: case 0x72: case 0x73:
        case 0x74: case 0x75: case 0x76: case 0x77:
        case 0x78: case 0x79: case 0x7A: case 0x7B:
        case 0x7C: case 0x7D: case 0x7E: case 0x7F: {
            int8_t rel = static_cast<int8_t>(fetch8());
            if (evalCond(op & 0xF)) eip = static_cast<uint32_t>(static_cast<int32_t>(eip) + rel);
            return !faulted;
        }

        // Group 1 ALU r/m, imm
        case 0x80: case 0x82: {
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t imm = fetch8();
            uint8_t res = aluOp8(m.reg, readRM8(m), imm);
            if (m.reg != 7) writeRM8(m, res);
            return !faulted;
        }
        case 0x81: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                uint16_t imm = fetch16();
                uint16_t res = aluOp16(m.reg, readRM16(m), imm);
                if (m.reg != 7) writeRM16(m, res);
            } else {
                uint32_t imm = fetch32();
                uint32_t res = aluOp32(m.reg, readRM32(m), imm);
                if (m.reg != 7) writeRM32(m, res);
            }
            return !faulted;
        }
        case 0x83: {
            ModRM m = decodeModRM(seg_base, addr16);
            int8_t imm8 = static_cast<int8_t>(fetch8());
            if (op16) {
                uint16_t imm = static_cast<uint16_t>(static_cast<int16_t>(imm8));
                uint16_t res = aluOp16(m.reg, readRM16(m), imm);
                if (m.reg != 7) writeRM16(m, res);
            } else {
                uint32_t imm = static_cast<uint32_t>(static_cast<int32_t>(imm8));
                uint32_t res = aluOp32(m.reg, readRM32(m), imm);
                if (m.reg != 7) writeRM32(m, res);
            }
            return !faulted;
        }

        case 0x84: { // TEST r/m8, r8
            ModRM m = decodeModRM(seg_base, addr16);
            aluLogic8(readRM8(m) & getReg8(m.reg));
            return !faulted;
        }
        case 0x85: { // TEST r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) aluLogic16(readRM16(m) & getReg16(m.reg));
            else aluLogic32(readRM32(m) & regs[m.reg]);
            return !faulted;
        }
        case 0x86: { // XCHG r/m8, r8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t a = readRM8(m), b = getReg8(m.reg);
            writeRM8(m, b); setReg8(m.reg, a);
            return !faulted;
        }
        case 0x87: { // XCHG r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) { uint16_t a = readRM16(m), b = getReg16(m.reg); writeRM16(m, b); setReg16(m.reg, a); }
            else { uint32_t a = readRM32(m), b = regs[m.reg]; writeRM32(m, b); regs[m.reg] = a; }
            return !faulted;
        }
        case 0x88: { ModRM m = decodeModRM(seg_base, addr16); writeRM8(m, getReg8(m.reg)); return !faulted; }
        case 0x89: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) writeRM16(m, getReg16(m.reg)); else writeRM32(m, regs[m.reg]);
            return !faulted;
        }
        case 0x8A: { ModRM m = decodeModRM(seg_base, addr16); setReg8(m.reg, readRM8(m)); return !faulted; }
        case 0x8B: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) setReg16(m.reg, readRM16(m)); else regs[m.reg] = readRM32(m);
            return !faulted;
        }
        case 0x8C: { // MOV r/m16, Sreg
            ModRM m = decodeModRM(seg_base, addr16);
            writeRM16(m, 0x23);
            return !faulted;
        }
        case 0x8D: { // LEA r, m
            ModRM m = decodeModRM(0, addr16);
            if (op16) setReg16(m.reg, static_cast<uint16_t>(m.addr));
            else regs[m.reg] = m.addr;
            return !faulted;
        }
        case 0x8E: { // MOV Sreg, r/m16 (no-op in flat model)
            (void)decodeModRM(seg_base, addr16);
            return !faulted;
        }
        case 0x8F: { // POP r/m
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) { uint16_t v = r16(regs[ESP]); regs[ESP] += 2; writeRM16(m, v); }
            else writeRM32(m, pop32());
            return !faulted;
        }

        // NOP & XCHG EAX, r
        case 0x90: return true;
        case 0x91: case 0x92: case 0x93: case 0x94: case 0x95: case 0x96: case 0x97: {
            uint8_t r = op - 0x90;
            if (op16) { uint16_t t = getReg16(EAX); setReg16(EAX, getReg16(r)); setReg16(r, t); }
            else { uint32_t t = regs[EAX]; regs[EAX] = regs[r]; regs[r] = t; }
            return true;
        }
        case 0x98: { // CBW / CWDE
            if (op16) setReg16(EAX, static_cast<uint16_t>(static_cast<int16_t>(static_cast<int8_t>(getReg8(0)))));
            else regs[EAX] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(getReg16(EAX))));
            return true;
        }
        case 0x99: { // CWD / CDQ
            if (op16) setReg16(EDX, (getReg16(EAX) & 0x8000u) ? 0xFFFFu : 0u);
            else regs[EDX] = (regs[EAX] & 0x80000000u) ? 0xFFFFFFFFu : 0u;
            return true;
        }
        case 0x9B: return true; // FWAIT
        case 0x9C: { // PUSHFD/PUSHF
            if (op16) { regs[ESP] -= 2; w16(regs[ESP], static_cast<uint16_t>(eflags)); }
            else push32(eflags);
            return !faulted;
        }
        case 0x9D: { // POPFD/POPF
            if (op16) { uint16_t f = r16(regs[ESP]); regs[ESP] += 2; eflags = (eflags & 0xFFFF0000u) | (f & 0x0FD5u) | 0x2u; }
            else { uint32_t f = pop32(); eflags = (f & 0x00240FD5u) | 0x202u; }
            return !faulted;
        }
        case 0x9E: { // SAHF
            uint8_t ah = getReg8(4);
            eflags = (eflags & 0xFFFFFF00u) | (ah & 0xD5u) | 0x2u;
            return true;
        }
        case 0x9F: { // LAHF
            setReg8(4, static_cast<uint8_t>((eflags & 0xD5u) | 0x2u));
            return true;
        }

        // MOV AL/EAX, moffs / moffs, AL/EAX
        case 0xA0: { uint32_t a = seg_base + (addr16 ? fetch16() : fetch32()); setReg8(0, r8(a)); return !faulted; }
        case 0xA1: {
            uint32_t a = seg_base + (addr16 ? fetch16() : fetch32());
            if (op16) setReg16(EAX, r16(a)); else regs[EAX] = r32(a);
            return !faulted;
        }
        case 0xA2: { uint32_t a = seg_base + (addr16 ? fetch16() : fetch32()); w8(a, getReg8(0)); return !faulted; }
        case 0xA3: {
            uint32_t a = seg_base + (addr16 ? fetch16() : fetch32());
            if (op16) w16(a, getReg16(EAX)); else w32(a, regs[EAX]);
            return !faulted;
        }

        // String instructions (fast-path for REP MOVS / REP STOS!)
        case 0xA4: { // MOVSB
            int32_t dir = getFlag(FLAG_DF) ? -1 : 1;
            if (rep) {
                uint32_t cnt = regs[ECX];
                if (cnt > 0 && dir > 0 && seg_base == 0 &&
                    mem_.isValidRange(regs[ESI], cnt) && mem_.isValidRange(regs[EDI], cnt)) {
                    std::memmove(mem_.ptr(regs[EDI], cnt), mem_.ptr(regs[ESI], cnt), cnt);
                    regs[ESI] += cnt; regs[EDI] += cnt; regs[ECX] = 0;
                    return true;
                }
                while (regs[ECX] > 0 && !faulted) {
                    w8(regs[EDI], r8(seg_base + regs[ESI]));
                    regs[ESI] += dir; regs[EDI] += dir; regs[ECX]--;
                }
            } else {
                w8(regs[EDI], r8(seg_base + regs[ESI]));
                regs[ESI] += dir; regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xA5: { // MOVSW / MOVSD
            int32_t step_sz = op16 ? 2 : 4;
            int32_t dir = getFlag(FLAG_DF) ? -step_sz : step_sz;
            if (rep) {
                uint32_t cnt = regs[ECX];
                uint32_t bytes = cnt * static_cast<uint32_t>(step_sz);
                if (cnt > 0 && dir > 0 && seg_base == 0 && bytes / static_cast<uint32_t>(step_sz) == cnt &&
                    mem_.isValidRange(regs[ESI], bytes) && mem_.isValidRange(regs[EDI], bytes)) {
                    std::memmove(mem_.ptr(regs[EDI], bytes), mem_.ptr(regs[ESI], bytes), bytes);
                    regs[ESI] += bytes; regs[EDI] += bytes; regs[ECX] = 0;
                    return true;
                }
                while (regs[ECX] > 0 && !faulted) {
                    if (op16) w16(regs[EDI], r16(seg_base + regs[ESI]));
                    else w32(regs[EDI], r32(seg_base + regs[ESI]));
                    regs[ESI] += dir; regs[EDI] += dir; regs[ECX]--;
                }
            } else {
                if (op16) w16(regs[EDI], r16(seg_base + regs[ESI]));
                else w32(regs[EDI], r32(seg_base + regs[ESI]));
                regs[ESI] += dir; regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xA6: { // CMPSB
            int32_t dir = getFlag(FLAG_DF) ? -1 : 1;
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    aluSub8(r8(seg_base + regs[ESI]), r8(regs[EDI]));
                    regs[ESI] += dir; regs[EDI] += dir; regs[ECX]--;
                    if (rep == 0xF3 && !getFlag(FLAG_ZF)) break;
                    if (rep == 0xF2 && getFlag(FLAG_ZF)) break;
                }
            } else {
                aluSub8(r8(seg_base + regs[ESI]), r8(regs[EDI]));
                regs[ESI] += dir; regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xA7: { // CMPSW / CMPSD
            int32_t step_sz = op16 ? 2 : 4;
            int32_t dir = getFlag(FLAG_DF) ? -step_sz : step_sz;
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    if (op16) aluSub16(r16(seg_base + regs[ESI]), r16(regs[EDI]));
                    else aluSub32(r32(seg_base + regs[ESI]), r32(regs[EDI]));
                    regs[ESI] += dir; regs[EDI] += dir; regs[ECX]--;
                    if (rep == 0xF3 && !getFlag(FLAG_ZF)) break;
                    if (rep == 0xF2 && getFlag(FLAG_ZF)) break;
                }
            } else {
                if (op16) aluSub16(r16(seg_base + regs[ESI]), r16(regs[EDI]));
                else aluSub32(r32(seg_base + regs[ESI]), r32(regs[EDI]));
                regs[ESI] += dir; regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xA8: { aluLogic8(getReg8(0) & fetch8()); return !faulted; }
        case 0xA9: {
            if (op16) aluLogic16(getReg16(EAX) & fetch16());
            else aluLogic32(regs[EAX] & fetch32());
            return !faulted;
        }
        case 0xAA: { // STOSB
            int32_t dir = getFlag(FLAG_DF) ? -1 : 1;
            uint8_t al = getReg8(0);
            if (rep) {
                uint32_t cnt = regs[ECX];
                if (cnt > 0 && dir > 0 && mem_.isValidRange(regs[EDI], cnt)) {
                    std::memset(mem_.ptr(regs[EDI], cnt), al, cnt);
                    regs[EDI] += cnt; regs[ECX] = 0;
                    return true;
                }
                while (regs[ECX] > 0 && !faulted) {
                    w8(regs[EDI], al); regs[EDI] += dir; regs[ECX]--;
                }
            } else {
                w8(regs[EDI], al); regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xAB: { // STOSW / STOSD
            int32_t step_sz = op16 ? 2 : 4;
            int32_t dir = getFlag(FLAG_DF) ? -step_sz : step_sz;
            if (rep) {
                uint32_t cnt = regs[ECX];
                uint32_t bytes = cnt * static_cast<uint32_t>(step_sz);
                if (!op16 && cnt > 0 && dir > 0 && bytes / 4 == cnt && mem_.isValidRange(regs[EDI], bytes)) {
                    uint32_t* dst = reinterpret_cast<uint32_t*>(mem_.ptr(regs[EDI], bytes));
                    uint32_t val = regs[EAX];
                    for (uint32_t i = 0; i < cnt; ++i) dst[i] = val;
                    regs[EDI] += bytes; regs[ECX] = 0;
                    return true;
                }
                while (regs[ECX] > 0 && !faulted) {
                    if (op16) w16(regs[EDI], getReg16(EAX)); else w32(regs[EDI], regs[EAX]);
                    regs[EDI] += dir; regs[ECX]--;
                }
            } else {
                if (op16) w16(regs[EDI], getReg16(EAX)); else w32(regs[EDI], regs[EAX]);
                regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xAC: { // LODSB
            int32_t dir = getFlag(FLAG_DF) ? -1 : 1;
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    setReg8(0, r8(seg_base + regs[ESI])); regs[ESI] += dir; regs[ECX]--;
                }
            } else {
                setReg8(0, r8(seg_base + regs[ESI])); regs[ESI] += dir;
            }
            return !faulted;
        }
        case 0xAD: { // LODSW / LODSD
            int32_t step_sz = op16 ? 2 : 4;
            int32_t dir = getFlag(FLAG_DF) ? -step_sz : step_sz;
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    if (op16) setReg16(EAX, r16(seg_base + regs[ESI])); else regs[EAX] = r32(seg_base + regs[ESI]);
                    regs[ESI] += dir; regs[ECX]--;
                }
            } else {
                if (op16) setReg16(EAX, r16(seg_base + regs[ESI])); else regs[EAX] = r32(seg_base + regs[ESI]);
                regs[ESI] += dir;
            }
            return !faulted;
        }
        case 0xAE: { // SCASB
            int32_t dir = getFlag(FLAG_DF) ? -1 : 1;
            uint8_t al = getReg8(0);
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    aluSub8(al, r8(regs[EDI]));
                    regs[EDI] += dir; regs[ECX]--;
                    if (rep == 0xF3 && !getFlag(FLAG_ZF)) break;
                    if (rep == 0xF2 && getFlag(FLAG_ZF)) break;
                }
            } else {
                aluSub8(al, r8(regs[EDI])); regs[EDI] += dir;
            }
            return !faulted;
        }
        case 0xAF: { // SCASW / SCASD
            int32_t step_sz = op16 ? 2 : 4;
            int32_t dir = getFlag(FLAG_DF) ? -step_sz : step_sz;
            if (rep) {
                while (regs[ECX] > 0 && !faulted) {
                    if (op16) aluSub16(getReg16(EAX), r16(regs[EDI]));
                    else aluSub32(regs[EAX], r32(regs[EDI]));
                    regs[EDI] += dir; regs[ECX]--;
                    if (rep == 0xF3 && !getFlag(FLAG_ZF)) break;
                    if (rep == 0xF2 && getFlag(FLAG_ZF)) break;
                }
            } else {
                if (op16) aluSub16(getReg16(EAX), r16(regs[EDI]));
                else aluSub32(regs[EAX], r32(regs[EDI]));
                regs[EDI] += dir;
            }
            return !faulted;
        }

        // MOV r8, imm8 (0xB0..0xB7)
        case 0xB0: case 0xB1: case 0xB2: case 0xB3:
        case 0xB4: case 0xB5: case 0xB6: case 0xB7:
            setReg8(op - 0xB0, fetch8());
            return !faulted;

        // MOV r, imm (0xB8..0xBF)
        case 0xB8: case 0xB9: case 0xBA: case 0xBB:
        case 0xBC: case 0xBD: case 0xBE: case 0xBF:
            if (op16) setReg16(op - 0xB8, fetch16());
            else regs[op - 0xB8] = fetch32();
            return !faulted;

        // Shift/Rotate groups
        case 0xC0: { ModRM m = decodeModRM(seg_base, addr16); uint8_t c = fetch8(); writeRM8(m, aluShift8(m.reg, readRM8(m), c)); return !faulted; }
        case 0xC1: {
            ModRM m = decodeModRM(seg_base, addr16); uint8_t c = fetch8();
            if (op16) writeRM16(m, aluShift16(m.reg, readRM16(m), c));
            else writeRM32(m, aluShift32(m.reg, readRM32(m), c));
            return !faulted;
        }
        case 0xD0: { ModRM m = decodeModRM(seg_base, addr16); writeRM8(m, aluShift8(m.reg, readRM8(m), 1)); return !faulted; }
        case 0xD1: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) writeRM16(m, aluShift16(m.reg, readRM16(m), 1));
            else writeRM32(m, aluShift32(m.reg, readRM32(m), 1));
            return !faulted;
        }
        case 0xD2: { ModRM m = decodeModRM(seg_base, addr16); writeRM8(m, aluShift8(m.reg, readRM8(m), getReg8(1))); return !faulted; }
        case 0xD3: {
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t cl = getReg8(1);
            if (op16) writeRM16(m, aluShift16(m.reg, readRM16(m), cl));
            else writeRM32(m, aluShift32(m.reg, readRM32(m), cl));
            return !faulted;
        }

        // RET
        case 0xC2: { uint16_t imm = fetch16(); uint32_t ret = pop32(); regs[ESP] += imm; eip = ret; return !faulted; }
        case 0xC3: { eip = pop32(); return !faulted; }

        // MOV r/m, imm
        case 0xC6: { ModRM m = decodeModRM(seg_base, addr16); writeRM8(m, fetch8()); return !faulted; }
        case 0xC7: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) writeRM16(m, fetch16()); else writeRM32(m, fetch32());
            return !faulted;
        }

        case 0xC8: { // ENTER
            uint16_t sz = fetch16();
            uint8_t nest = fetch8() & 31;
            push32(regs[EBP]);
            uint32_t frame_temp = regs[ESP];
            if (nest > 0) {
                for (uint8_t i = 1; i < nest; ++i) {
                    regs[EBP] -= 4;
                    push32(r32(regs[EBP]));
                }
                push32(frame_temp);
            }
            regs[EBP] = frame_temp;
            regs[ESP] -= sz;
            return !faulted;
        }
        case 0xC9: { // LEAVE
            regs[ESP] = regs[EBP];
            regs[EBP] = pop32();
            return !faulted;
        }

        case 0xCC: { // INT3
            char buf[96];
            std::snprintf(buf, sizeof(buf), "INT3 breakpoint hit at EIP=0x%08X", start_eip);
            raiseFault(buf);
            return false;
        }
        case 0xCD: { // INT imm8
            uint8_t vec = fetch8();
            char buf[96];
            std::snprintf(buf, sizeof(buf), "Unhandled INT 0x%02X at EIP=0x%08X", vec, start_eip);
            raiseFault(buf);
            return false;
        }
        case 0xD7: { // XLAT
            setReg8(0, r8(seg_base + regs[EBX] + getReg8(0)));
            return !faulted;
        }

        // x87 FPU (0xD8..0xDF)
        case 0xD8: case 0xD9: case 0xDA: case 0xDB:
        case 0xDC: case 0xDD: case 0xDE: case 0xDF:
            execFPU(op, seg_base, addr16);
            return !faulted;

        // LOOP / JECXZ
        case 0xE0: { int8_t rel = static_cast<int8_t>(fetch8()); if (--regs[ECX] != 0 && !getFlag(FLAG_ZF)) eip += rel; return !faulted; }
        case 0xE1: { int8_t rel = static_cast<int8_t>(fetch8()); if (--regs[ECX] != 0 && getFlag(FLAG_ZF)) eip += rel; return !faulted; }
        case 0xE2: { int8_t rel = static_cast<int8_t>(fetch8()); if (--regs[ECX] != 0) eip += rel; return !faulted; }
        case 0xE3: { int8_t rel = static_cast<int8_t>(fetch8()); if ((addr16 ? getReg16(ECX) : regs[ECX]) == 0) eip += rel; return !faulted; }

        // CALL / JMP
        case 0xE8: { int32_t rel = static_cast<int32_t>(fetch32()); push32(eip); eip = static_cast<uint32_t>(static_cast<int32_t>(eip) + rel); return !faulted; }
        case 0xE9: { int32_t rel = static_cast<int32_t>(fetch32()); eip = static_cast<uint32_t>(static_cast<int32_t>(eip) + rel); return !faulted; }
        case 0xEB: { int8_t rel = static_cast<int8_t>(fetch8()); eip = static_cast<uint32_t>(static_cast<int32_t>(eip) + rel); return !faulted; }

        // Flag ops
        case 0xF4: halted = true; return false;
        case 0xF5: setFlag(FLAG_CF, !getFlag(FLAG_CF)); return true;
        case 0xF8: setFlag(FLAG_CF, false); return true;
        case 0xF9: setFlag(FLAG_CF, true); return true;
        case 0xFC: setFlag(FLAG_DF, false); return true;
        case 0xFD: setFlag(FLAG_DF, true); return true;

        // Group 3 (0xF6, 0xF7): TEST, NOT, NEG, MUL, IMUL, DIV, IDIV
        case 0xF6: {
            ModRM m = decodeModRM(seg_base, addr16);
            switch (m.reg) {
                case 0: case 1: aluLogic8(readRM8(m) & fetch8()); break;
                case 2: writeRM8(m, ~readRM8(m)); break;
                case 3: { uint8_t v = readRM8(m); writeRM8(m, aluSub8(0, v)); setFlag(FLAG_CF, v != 0); break; }
                case 4: {
                    uint16_t prod = static_cast<uint16_t>(getReg8(0)) * readRM8(m);
                    setReg16(EAX, prod);
                    bool hi = (prod >> 8) != 0; setFlag(FLAG_CF, hi); setFlag(FLAG_OF, hi);
                    break;
                }
                case 5: {
                    int16_t prod = static_cast<int16_t>(static_cast<int8_t>(getReg8(0))) * static_cast<int8_t>(readRM8(m));
                    setReg16(EAX, static_cast<uint16_t>(prod));
                    bool ov = (prod != static_cast<int8_t>(prod)); setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
                    break;
                }
                case 6: {
                    uint8_t d = readRM8(m);
                    if (d == 0) { raiseFault("DIV8 divide by zero"); return false; }
                    uint16_t num = getReg16(EAX);
                    setReg8(0, static_cast<uint8_t>(num / d));
                    setReg8(4, static_cast<uint8_t>(num % d));
                    break;
                }
                case 7: {
                    int8_t d = static_cast<int8_t>(readRM8(m));
                    if (d == 0) { raiseFault("IDIV8 divide by zero"); return false; }
                    int16_t num = static_cast<int16_t>(getReg16(EAX));
                    setReg8(0, static_cast<uint8_t>(num / d));
                    setReg8(4, static_cast<uint8_t>(num % d));
                    break;
                }
            }
            return !faulted;
        }
        case 0xF7: {
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                switch (m.reg) {
                    case 0: case 1: aluLogic16(readRM16(m) & fetch16()); break;
                    case 2: writeRM16(m, ~readRM16(m)); break;
                    case 3: { uint16_t v = readRM16(m); writeRM16(m, aluSub16(0, v)); setFlag(FLAG_CF, v != 0); break; }
                    case 4: {
                        uint32_t prod = static_cast<uint32_t>(getReg16(EAX)) * readRM16(m);
                        setReg16(EAX, static_cast<uint16_t>(prod));
                        setReg16(EDX, static_cast<uint16_t>(prod >> 16));
                        bool hi = (prod >> 16) != 0; setFlag(FLAG_CF, hi); setFlag(FLAG_OF, hi);
                        break;
                    }
                    case 5: {
                        int32_t prod = static_cast<int32_t>(static_cast<int16_t>(getReg16(EAX))) * static_cast<int16_t>(readRM16(m));
                        setReg16(EAX, static_cast<uint16_t>(prod));
                        setReg16(EDX, static_cast<uint16_t>(prod >> 16));
                        bool ov = (prod != static_cast<int16_t>(prod)); setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
                        break;
                    }
                    case 6: {
                        uint16_t d = readRM16(m);
                        if (d == 0) { raiseFault("DIV16 divide by zero"); return false; }
                        uint32_t num = (static_cast<uint32_t>(getReg16(EDX)) << 16) | getReg16(EAX);
                        setReg16(EAX, static_cast<uint16_t>(num / d));
                        setReg16(EDX, static_cast<uint16_t>(num % d));
                        break;
                    }
                    case 7: {
                        int16_t d = static_cast<int16_t>(readRM16(m));
                        if (d == 0) { raiseFault("IDIV16 divide by zero"); return false; }
                        int32_t num = static_cast<int32_t>((static_cast<uint32_t>(getReg16(EDX)) << 16) | getReg16(EAX));
                        setReg16(EAX, static_cast<uint16_t>(num / d));
                        setReg16(EDX, static_cast<uint16_t>(num % d));
                        break;
                    }
                }
            } else {
                switch (m.reg) {
                    case 0: case 1: aluLogic32(readRM32(m) & fetch32()); break;
                    case 2: writeRM32(m, ~readRM32(m)); break;
                    case 3: { uint32_t v = readRM32(m); writeRM32(m, aluSub32(0, v)); setFlag(FLAG_CF, v != 0); break; }
                    case 4: {
                        uint64_t prod = static_cast<uint64_t>(regs[EAX]) * readRM32(m);
                        regs[EAX] = static_cast<uint32_t>(prod);
                        regs[EDX] = static_cast<uint32_t>(prod >> 32);
                        bool hi = (prod >> 32) != 0; setFlag(FLAG_CF, hi); setFlag(FLAG_OF, hi);
                        break;
                    }
                    case 5: {
                        int64_t prod = static_cast<int64_t>(static_cast<int32_t>(regs[EAX])) * static_cast<int32_t>(readRM32(m));
                        regs[EAX] = static_cast<uint32_t>(prod);
                        regs[EDX] = static_cast<uint32_t>(prod >> 32);
                        bool ov = (prod != static_cast<int32_t>(prod)); setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
                        break;
                    }
                    case 6: {
                        uint32_t d = readRM32(m);
                        if (d == 0) { raiseFault("DIV32 divide by zero"); return false; }
                        uint64_t num = (static_cast<uint64_t>(regs[EDX]) << 32) | regs[EAX];
                        regs[EAX] = static_cast<uint32_t>(num / d);
                        regs[EDX] = static_cast<uint32_t>(num % d);
                        break;
                    }
                    case 7: {
                        int32_t d = static_cast<int32_t>(readRM32(m));
                        if (d == 0) { raiseFault("IDIV32 divide by zero"); return false; }
                        int64_t num = static_cast<int64_t>((static_cast<uint64_t>(regs[EDX]) << 32) | regs[EAX]);
                        regs[EAX] = static_cast<uint32_t>(num / d);
                        regs[EDX] = static_cast<uint32_t>(num % d);
                        break;
                    }
                }
            }
            return !faulted;
        }

        // Group 4 (0xFE): INC/DEC r/m8
        case 0xFE: {
            ModRM m = decodeModRM(seg_base, addr16);
            bool old_cf = getFlag(FLAG_CF);
            if (m.reg == 0) writeRM8(m, aluAdd8(readRM8(m), 1));
            else if (m.reg == 1) writeRM8(m, aluSub8(readRM8(m), 1));
            else raiseFault("Invalid FE /reg");
            setFlag(FLAG_CF, old_cf);
            return !faulted;
        }

        // Group 5 (0xFF): INC, DEC, CALL r/m, JMP r/m, PUSH r/m
        case 0xFF: {
            ModRM m = decodeModRM(seg_base, addr16);
            switch (m.reg) {
                case 0: {
                    bool old_cf = getFlag(FLAG_CF);
                    if (op16) writeRM16(m, aluAdd16(readRM16(m), 1));
                    else writeRM32(m, aluAdd32(readRM32(m), 1));
                    setFlag(FLAG_CF, old_cf);
                    break;
                }
                case 1: {
                    bool old_cf = getFlag(FLAG_CF);
                    if (op16) writeRM16(m, aluSub16(readRM16(m), 1));
                    else writeRM32(m, aluSub32(readRM32(m), 1));
                    setFlag(FLAG_CF, old_cf);
                    break;
                }
                case 2: { // CALL r/m32
                    uint32_t target = readRM32(m);
                    push32(eip);
                    eip = target;
                    break;
                }
                case 4: { // JMP r/m32
                    eip = readRM32(m);
                    break;
                }
                case 6: { // PUSH r/m
                    if (op16) { uint16_t v = readRM16(m); regs[ESP] -= 2; w16(regs[ESP], v); }
                    else push32(readRM32(m));
                    break;
                }
                default: {
                    char buf[96];
                    std::snprintf(buf, sizeof(buf), "Unsupported FF /%u at EIP=0x%08X", m.reg, start_eip);
                    raiseFault(buf);
                    return false;
                }
            }
            return !faulted;
        }

        default: {
            char buf[96];
            std::snprintf(buf, sizeof(buf), "Unimplemented opcode 0x%02X at EIP=0x%08X", op, start_eip);
            raiseFault(buf);
            return false;
        }
    }
}

void X86Cpu::exec0F(bool op16, bool addr16, uint32_t seg_base) {
    uint32_t start_eip = eip - 1;
    uint8_t op2 = fetch8();
    if (faulted) return;

    // CMOVcc (0x0F 0x40..0x4F)
    if (op2 >= 0x40 && op2 <= 0x4F) {
        ModRM m = decodeModRM(seg_base, addr16);
        if (evalCond(op2 & 0xF)) {
            if (op16) setReg16(m.reg, readRM16(m));
            else regs[m.reg] = readRM32(m);
        }
        return;
    }
    // Jcc rel32 (0x0F 0x80..0x8F)
    if (op2 >= 0x80 && op2 <= 0x8F) {
        int32_t rel = static_cast<int32_t>(fetch32());
        if (evalCond(op2 & 0xF)) eip = static_cast<uint32_t>(static_cast<int32_t>(eip) + rel);
        return;
    }
    // SETcc r/m8 (0x0F 0x90..0x9F)
    if (op2 >= 0x90 && op2 <= 0x9F) {
        ModRM m = decodeModRM(seg_base, addr16);
        writeRM8(m, evalCond(op2 & 0xF) ? 1 : 0);
        return;
    }
    // BSWAP r32 (0x0F 0xC8..0xCF)
    if (op2 >= 0xC8 && op2 <= 0xCF) {
        uint8_t r = op2 - 0xC8;
        uint32_t v = regs[r];
        regs[r] = ((v & 0xFFu) << 24) | ((v & 0xFF00u) << 8) | ((v & 0xFF0000u) >> 8) | ((v >> 24) & 0xFFu);
        return;
    }

    switch (op2) {
        case 0x31: { // RDTSC
            uint64_t tsc = insn_count * 10ull;
            regs[EAX] = static_cast<uint32_t>(tsc);
            regs[EDX] = static_cast<uint32_t>(tsc >> 32);
            return;
        }
        case 0xA2: { // CPUID
            if (regs[EAX] == 0) {
                regs[EAX] = 1;
                regs[EBX] = 0x756E6547u; // "Genu"
                regs[EDX] = 0x49656E69u; // "ineI"
                regs[ECX] = 0x6C65746Eu; // "ntel"
            } else {
                regs[EAX] = 0x00000633u; // Pentium II
                regs[EBX] = 0;
                regs[ECX] = 0;
                regs[EDX] = 0x00008011u; // FPU + TSC + CMOV (no MMX/SSE so pure x86 paths are taken)
            }
            return;
        }
        case 0xA3: case 0xAB: case 0xB3: case 0xBB: { // BT, BTS, BTR, BTC r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            int32_t bit = op16 ? static_cast<int16_t>(getReg16(m.reg)) : static_cast<int32_t>(regs[m.reg]);
            uint32_t width = op16 ? 16u : 32u;
            uint32_t bidx = static_cast<uint32_t>(bit) & (width - 1);
            if (m.is_mem) {
                int32_t byte_off = (bit >= 0) ? (bit / 8) : ((bit - 7) / 8);
                uint32_t addr = m.addr + static_cast<uint32_t>(byte_off);
                uint8_t b = r8(addr);
                uint8_t mask = static_cast<uint8_t>(1u << (static_cast<uint32_t>(bit) & 7u));
                setFlag(FLAG_CF, (b & mask) != 0);
                if (op2 == 0xAB) w8(addr, b | mask);
                else if (op2 == 0xB3) w8(addr, b & ~mask);
                else if (op2 == 0xBB) w8(addr, b ^ mask);
            } else {
                uint32_t v = op16 ? getReg16(m.rm) : regs[m.rm];
                uint32_t mask = 1u << bidx;
                setFlag(FLAG_CF, (v & mask) != 0);
                if (op2 == 0xAB) v |= mask;
                else if (op2 == 0xB3) v &= ~mask;
                else if (op2 == 0xBB) v ^= mask;
                if (op16) setReg16(m.rm, static_cast<uint16_t>(v)); else regs[m.rm] = v;
            }
            return;
        }
        case 0xBA: { // BT/BTS/BTR/BTC r/m, imm8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t bit = fetch8() & (op16 ? 15u : 31u);
            uint32_t v = op16 ? readRM16(m) : readRM32(m);
            uint32_t mask = 1u << bit;
            setFlag(FLAG_CF, (v & mask) != 0);
            if (m.reg == 5) v |= mask;
            else if (m.reg == 6) v &= ~mask;
            else if (m.reg == 7) v ^= mask;
            if (m.reg >= 5) {
                if (op16) writeRM16(m, static_cast<uint16_t>(v)); else writeRM32(m, v);
            }
            return;
        }
        case 0xA4: case 0xA5: { // SHLD
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t cnt = ((op2 == 0xA4) ? fetch8() : getReg8(1)) & 31u;
            if (cnt == 0) return;
            if (op16) {
                uint32_t dst = readRM16(m);
                uint32_t src = getReg16(m.reg);
                uint32_t c = cnt % 16;
                uint32_t combined = (dst << 16) | src;
                uint16_t res = static_cast<uint16_t>((combined << cnt) >> 16);
                setFlag(FLAG_CF, ((combined >> (32 - cnt)) & 1u) != 0);
                writeRM16(m, res); setZSP16(res); (void)c;
            } else {
                uint64_t dst = readRM32(m);
                uint64_t src = regs[m.reg];
                uint64_t combined = (dst << 32) | src;
                uint32_t res = static_cast<uint32_t>((combined << cnt) >> 32);
                setFlag(FLAG_CF, ((combined >> (64 - cnt)) & 1ull) != 0);
                writeRM32(m, res); setZSP32(res);
            }
            return;
        }
        case 0xAC: case 0xAD: { // SHRD
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t cnt = ((op2 == 0xAC) ? fetch8() : getReg8(1)) & 31u;
            if (cnt == 0) return;
            if (op16) {
                uint32_t dst = readRM16(m);
                uint32_t src = getReg16(m.reg);
                uint32_t combined = (src << 16) | dst;
                uint16_t res = static_cast<uint16_t>(combined >> cnt);
                setFlag(FLAG_CF, ((combined >> (cnt - 1)) & 1u) != 0);
                writeRM16(m, res); setZSP16(res);
            } else {
                uint64_t dst = readRM32(m);
                uint64_t src = regs[m.reg];
                uint64_t combined = (src << 32) | dst;
                uint32_t res = static_cast<uint32_t>(combined >> cnt);
                setFlag(FLAG_CF, ((combined >> (cnt - 1)) & 1ull) != 0);
                writeRM32(m, res); setZSP32(res);
            }
            return;
        }
        case 0xAF: { // IMUL r, r/m
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                int32_t prod = static_cast<int32_t>(static_cast<int16_t>(getReg16(m.reg))) * static_cast<int16_t>(readRM16(m));
                setReg16(m.reg, static_cast<uint16_t>(prod));
                bool ov = (prod != static_cast<int16_t>(prod)); setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
            } else {
                int64_t prod = static_cast<int64_t>(static_cast<int32_t>(regs[m.reg])) * static_cast<int32_t>(readRM32(m));
                regs[m.reg] = static_cast<uint32_t>(prod);
                bool ov = (prod != static_cast<int32_t>(prod)); setFlag(FLAG_CF, ov); setFlag(FLAG_OF, ov);
            }
            return;
        }
        case 0xB0: { // CMPXCHG r/m8, r8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t dst = readRM8(m);
            aluSub8(getReg8(0), dst);
            if (getFlag(FLAG_ZF)) writeRM8(m, getReg8(m.reg));
            else setReg8(0, dst);
            return;
        }
        case 0xB1: { // CMPXCHG r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) {
                uint16_t dst = readRM16(m);
                aluSub16(getReg16(EAX), dst);
                if (getFlag(FLAG_ZF)) writeRM16(m, getReg16(m.reg));
                else setReg16(EAX, dst);
            } else {
                uint32_t dst = readRM32(m);
                aluSub32(regs[EAX], dst);
                if (getFlag(FLAG_ZF)) writeRM32(m, regs[m.reg]);
                else regs[EAX] = dst;
            }
            return;
        }
        case 0xB6: { // MOVZX r, r/m8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t v = readRM8(m);
            if (op16) setReg16(m.reg, v); else regs[m.reg] = v;
            return;
        }
        case 0xB7: { // MOVZX r32, r/m16
            ModRM m = decodeModRM(seg_base, addr16);
            regs[m.reg] = readRM16(m);
            return;
        }
        case 0xBE: { // MOVSX r, r/m8
            ModRM m = decodeModRM(seg_base, addr16);
            int8_t v = static_cast<int8_t>(readRM8(m));
            if (op16) setReg16(m.reg, static_cast<uint16_t>(static_cast<int16_t>(v)));
            else regs[m.reg] = static_cast<uint32_t>(static_cast<int32_t>(v));
            return;
        }
        case 0xBF: { // MOVSX r32, r/m16
            ModRM m = decodeModRM(seg_base, addr16);
            regs[m.reg] = static_cast<uint32_t>(static_cast<int32_t>(static_cast<int16_t>(readRM16(m))));
            return;
        }
        case 0xBC: { // BSF
            ModRM m = decodeModRM(seg_base, addr16);
            uint32_t v = op16 ? readRM16(m) : readRM32(m);
            if (v == 0) { setFlag(FLAG_ZF, true); }
            else {
                setFlag(FLAG_ZF, false);
                uint32_t idx = 0; while ((v & (1u << idx)) == 0) ++idx;
                if (op16) setReg16(m.reg, static_cast<uint16_t>(idx)); else regs[m.reg] = idx;
            }
            return;
        }
        case 0xBD: { // BSR
            ModRM m = decodeModRM(seg_base, addr16);
            uint32_t v = op16 ? readRM16(m) : readRM32(m);
            if (v == 0) { setFlag(FLAG_ZF, true); }
            else {
                setFlag(FLAG_ZF, false);
                uint32_t idx = op16 ? 15u : 31u; while ((v & (1u << idx)) == 0) --idx;
                if (op16) setReg16(m.reg, static_cast<uint16_t>(idx)); else regs[m.reg] = idx;
            }
            return;
        }
        case 0xC0: { // XADD r/m8, r8
            ModRM m = decodeModRM(seg_base, addr16);
            uint8_t dst = readRM8(m), src = getReg8(m.reg);
            writeRM8(m, aluAdd8(dst, src));
            setReg8(m.reg, dst);
            return;
        }
        case 0xC1: { // XADD r/m, r
            ModRM m = decodeModRM(seg_base, addr16);
            if (op16) { uint16_t d = readRM16(m), s = getReg16(m.reg); writeRM16(m, aluAdd16(d, s)); setReg16(m.reg, d); }
            else { uint32_t d = readRM32(m), s = regs[m.reg]; writeRM32(m, aluAdd32(d, s)); regs[m.reg] = d; }
            return;
        }
        default: {
            char buf[96];
            std::snprintf(buf, sizeof(buf), "Unimplemented 0F %02X at EIP=0x%08X", op2, start_eip);
            raiseFault(buf);
            return;
        }
    }
}

void X86Cpu::fpuCompare(double a, double b, bool set_eflags) {
    // Clear C0 (0x0100), C2 (0x0400), C3 (0x4000)
    fpu.sw &= ~0x4500u;
    if (std::isnan(a) || std::isnan(b)) {
        fpu.sw |= 0x4500u;
        if (set_eflags) { setFlag(FLAG_ZF, true); setFlag(FLAG_PF, true); setFlag(FLAG_CF, true); }
    } else if (a > b) {
        if (set_eflags) { setFlag(FLAG_ZF, false); setFlag(FLAG_PF, false); setFlag(FLAG_CF, false); }
    } else if (a < b) {
        fpu.sw |= 0x0100u;
        if (set_eflags) { setFlag(FLAG_ZF, false); setFlag(FLAG_PF, false); setFlag(FLAG_CF, true); }
    } else {
        fpu.sw |= 0x4000u;
        if (set_eflags) { setFlag(FLAG_ZF, true); setFlag(FLAG_PF, false); setFlag(FLAG_CF, false); }
    }
}

void X86Cpu::execFPU(uint8_t esc, uint32_t seg_base, bool addr16) {
    uint32_t start_eip = eip - 1;
    ModRM m = decodeModRM(seg_base, addr16);
    if (faulted) return;

    auto readF32 = [&](uint32_t a) -> double {
        uint32_t bits = r32(a); float v; std::memcpy(&v, &bits, 4); return static_cast<double>(v);
    };
    auto writeF32 = [&](uint32_t a, double d) {
        float v = static_cast<float>(d); uint32_t bits; std::memcpy(&bits, &v, 4); w32(a, bits);
    };
    auto readF64 = [&](uint32_t a) -> double {
        uint64_t bits = r64(a); double v; std::memcpy(&v, &bits, 8); return v;
    };
    auto writeF64 = [&](uint32_t a, double d) {
        uint64_t bits; std::memcpy(&bits, &d, 8); w64(a, bits);
    };
    auto roundInt = [&](double d) -> int64_t {
        int rc = (fpu.cw >> 10) & 3;
        if (rc == 0) return static_cast<int64_t>(std::nearbyint(d));
        if (rc == 1) return static_cast<int64_t>(std::floor(d));
        if (rc == 2) return static_cast<int64_t>(std::ceil(d));
        return static_cast<int64_t>(std::trunc(d));
    };

    if (m.is_mem) {
        switch (esc) {
            case 0xD8: { // m32fp arith
                double v = readF32(m.addr);
                switch (m.reg) {
                    case 0: fpu.reg(0) += v; break;
                    case 1: fpu.reg(0) *= v; break;
                    case 2: fpuCompare(fpu.reg(0), v); break;
                    case 3: fpuCompare(fpu.reg(0), v); fpu.pop(); break;
                    case 4: fpu.reg(0) -= v; break;
                    case 5: fpu.reg(0) = v - fpu.reg(0); break;
                    case 6: fpu.reg(0) /= v; break;
                    case 7: fpu.reg(0) = v / fpu.reg(0); break;
                }
                return;
            }
            case 0xD9: {
                switch (m.reg) {
                    case 0: fpu.push(readF32(m.addr)); break;
                    case 2: writeF32(m.addr, fpu.reg(0)); break;
                    case 3: writeF32(m.addr, fpu.pop()); break;
                    case 5: fpu.cw = r16(m.addr); break;
                    case 7: w16(m.addr, fpu.cw); break;
                    default: break;
                }
                return;
            }
            case 0xDA: { // m32int arith
                double v = static_cast<double>(static_cast<int32_t>(r32(m.addr)));
                switch (m.reg) {
                    case 0: fpu.reg(0) += v; break;
                    case 1: fpu.reg(0) *= v; break;
                    case 2: fpuCompare(fpu.reg(0), v); break;
                    case 3: fpuCompare(fpu.reg(0), v); fpu.pop(); break;
                    case 4: fpu.reg(0) -= v; break;
                    case 5: fpu.reg(0) = v - fpu.reg(0); break;
                    case 6: fpu.reg(0) /= v; break;
                    case 7: fpu.reg(0) = v / fpu.reg(0); break;
                }
                return;
            }
            case 0xDB: {
                switch (m.reg) {
                    case 0: fpu.push(static_cast<double>(static_cast<int32_t>(r32(m.addr)))); break;
                    case 1: w32(m.addr, static_cast<uint32_t>(static_cast<int32_t>(std::trunc(fpu.pop())))); break;
                    case 2: w32(m.addr, static_cast<uint32_t>(static_cast<int32_t>(roundInt(fpu.reg(0))))); break;
                    case 3: w32(m.addr, static_cast<uint32_t>(static_cast<int32_t>(roundInt(fpu.pop())))); break;
                    case 5: { // FLD m80fp (approximate via IEEE 80-bit decode)
                        uint64_t mant = r64(m.addr);
                        uint16_t exp_sign = r16(m.addr + 8);
                        int sign = (exp_sign >> 15) ? -1 : 1;
                        int exp = (exp_sign & 0x7FFF) - 16383;
                        double val = (mant == 0 && (exp_sign & 0x7FFF) == 0) ? 0.0 :
                            std::ldexp(static_cast<double>(mant), exp - 63) * sign;
                        fpu.push(val);
                        break;
                    }
                    case 7: { // FSTP m80fp
                        double v = fpu.pop();
                        if (v == 0.0) { w64(m.addr, 0); w16(m.addr + 8, std::signbit(v) ? 0x8000 : 0); }
                        else {
                            uint16_t s = (v < 0) ? 0x8000 : 0;
                            int e = 0;
                            double fr = std::frexp(std::fabs(v), &e);
                            uint64_t mant = static_cast<uint64_t>(std::ldexp(fr, 64));
                            w64(m.addr, mant);
                            w16(m.addr + 8, static_cast<uint16_t>(s | ((e - 1 + 16383) & 0x7FFF)));
                        }
                        break;
                    }
                    default: break;
                }
                return;
            }
            case 0xDC: { // m64fp arith
                double v = readF64(m.addr);
                switch (m.reg) {
                    case 0: fpu.reg(0) += v; break;
                    case 1: fpu.reg(0) *= v; break;
                    case 2: fpuCompare(fpu.reg(0), v); break;
                    case 3: fpuCompare(fpu.reg(0), v); fpu.pop(); break;
                    case 4: fpu.reg(0) -= v; break;
                    case 5: fpu.reg(0) = v - fpu.reg(0); break;
                    case 6: fpu.reg(0) /= v; break;
                    case 7: fpu.reg(0) = v / fpu.reg(0); break;
                }
                return;
            }
            case 0xDD: {
                switch (m.reg) {
                    case 0: fpu.push(readF64(m.addr)); break;
                    case 2: writeF64(m.addr, fpu.reg(0)); break;
                    case 3: writeF64(m.addr, fpu.pop()); break;
                    case 4: break; // FRSTOR (stub)
                    case 6: break; // FNSAVE (stub)
                    case 7: w16(m.addr, fpu.sw); break;
                    default: break;
                }
                return;
            }
            case 0xDE: { // m16int arith
                double v = static_cast<double>(static_cast<int16_t>(r16(m.addr)));
                switch (m.reg) {
                    case 0: fpu.reg(0) += v; break;
                    case 1: fpu.reg(0) *= v; break;
                    case 2: fpuCompare(fpu.reg(0), v); break;
                    case 3: fpuCompare(fpu.reg(0), v); fpu.pop(); break;
                    case 4: fpu.reg(0) -= v; break;
                    case 5: fpu.reg(0) = v - fpu.reg(0); break;
                    case 6: fpu.reg(0) /= v; break;
                    case 7: fpu.reg(0) = v / fpu.reg(0); break;
                }
                return;
            }
            case 0xDF: {
                switch (m.reg) {
                    case 0: fpu.push(static_cast<double>(static_cast<int16_t>(r16(m.addr)))); break;
                    case 1: w16(m.addr, static_cast<uint16_t>(static_cast<int16_t>(std::trunc(fpu.pop())))); break;
                    case 2: w16(m.addr, static_cast<uint16_t>(static_cast<int16_t>(roundInt(fpu.reg(0))))); break;
                    case 3: w16(m.addr, static_cast<uint16_t>(static_cast<int16_t>(roundInt(fpu.pop())))); break;
                    case 5: fpu.push(static_cast<double>(static_cast<int64_t>(r64(m.addr)))); break;
                    case 7: w64(m.addr, static_cast<uint64_t>(roundInt(fpu.pop()))); break;
                    default: break;
                }
                return;
            }
        }
        return;
    }

    // Register-operand x87 forms (mod == 3)
    uint8_t i = m.rm;
    switch (esc) {
        case 0xD8:
            switch (m.reg) {
                case 0: fpu.reg(0) += fpu.reg(i); break;
                case 1: fpu.reg(0) *= fpu.reg(i); break;
                case 2: fpuCompare(fpu.reg(0), fpu.reg(i)); break;
                case 3: fpuCompare(fpu.reg(0), fpu.reg(i)); fpu.pop(); break;
                case 4: fpu.reg(0) -= fpu.reg(i); break;
                case 5: fpu.reg(0) = fpu.reg(i) - fpu.reg(0); break;
                case 6: fpu.reg(0) /= fpu.reg(i); break;
                case 7: fpu.reg(0) = fpu.reg(i) / fpu.reg(0); break;
            }
            return;
        case 0xD9:
            switch (m.reg) {
                case 0: fpu.push(fpu.reg(i)); break; // FLD ST(i)
                case 1: std::swap(fpu.reg(0), fpu.reg(i)); break; // FXCH
                case 2: break; // FNOP
                case 4:
                    switch (i) {
                        case 0: fpu.reg(0) = -fpu.reg(0); break; // FCHS
                        case 1: fpu.reg(0) = std::fabs(fpu.reg(0)); break; // FABS
                        case 4: fpuCompare(fpu.reg(0), 0.0); break; // FTST
                        case 5: fpuCompare(fpu.reg(0), 0.0); break; // FXAM (approx)
                    }
                    break;
                case 5:
                    switch (i) {
                        case 0: fpu.push(1.0); break;
                        case 1: fpu.push(3.32192809488736234787); break; // log2(10)
                        case 2: fpu.push(1.44269504088896340736); break; // log2(e)
                        case 3: fpu.push(3.14159265358979323846); break; // pi
                        case 4: fpu.push(0.30102999566398119521); break; // log10(2)
                        case 5: fpu.push(0.69314718055994530942); break; // ln(2)
                        case 6: fpu.push(0.0); break;
                    }
                    break;
                case 6:
                    switch (i) {
                        case 0: fpu.reg(0) = std::pow(2.0, fpu.reg(0)) - 1.0; break; // F2XM1
                        case 1: { double x = fpu.pop(); fpu.reg(0) = fpu.reg(0) * std::log2(x); break; } // FYL2X
                        case 2: { fpu.reg(0) = std::tan(fpu.reg(0)); fpu.push(1.0); break; } // FPTAN
                        case 3: { double x = fpu.pop(); fpu.reg(0) = std::atan2(fpu.reg(0), x); break; } // FPATAN
                        case 5: fpu.reg(0) = std::remainder(fpu.reg(0), fpu.reg(1)); break; // FPREM1
                    }
                    break;
                case 7:
                    switch (i) {
                        case 0: fpu.reg(0) = std::fmod(fpu.reg(0), fpu.reg(1)); break; // FPREM
                        case 2: fpu.reg(0) = std::sqrt(fpu.reg(0)); break; // FSQRT
                        case 3: { double v = fpu.reg(0); fpu.reg(0) = std::sin(v); fpu.push(std::cos(v)); break; } // FSINCOS
                        case 4: fpu.reg(0) = static_cast<double>(roundInt(fpu.reg(0))); break; // FRNDINT
                        case 5: fpu.reg(0) = std::ldexp(fpu.reg(0), static_cast<int>(std::trunc(fpu.reg(1)))); break; // FSCALE
                        case 6: fpu.reg(0) = std::sin(fpu.reg(0)); break; // FSIN
                        case 7: fpu.reg(0) = std::cos(fpu.reg(0)); break; // FCOS
                    }
                    break;
            }
            return;
        case 0xDA:
            if (m.reg == 5 && i == 1) { fpuCompare(fpu.reg(0), fpu.reg(1)); fpu.pop(); fpu.pop(); }
            return;
        case 0xDB:
            if (m.reg == 4) {
                if (i == 2) fpu.sw &= ~0x80FFu; // FNCLEX
                else if (i == 3) fpu.reset(); // FNINIT
            } else if (m.reg == 5) { fpuCompare(fpu.reg(0), fpu.reg(i), true); } // FUCOMI
            else if (m.reg == 6) { fpuCompare(fpu.reg(0), fpu.reg(i), true); } // FCOMI
            return;
        case 0xDC:
            switch (m.reg) {
                case 0: fpu.reg(i) += fpu.reg(0); break;
                case 1: fpu.reg(i) *= fpu.reg(0); break;
                case 4: fpu.reg(i) = fpu.reg(0) - fpu.reg(i); break;
                case 5: fpu.reg(i) -= fpu.reg(0); break;
                case 6: fpu.reg(i) = fpu.reg(0) / fpu.reg(i); break;
                case 7: fpu.reg(i) /= fpu.reg(0); break;
            }
            return;
        case 0xDD:
            switch (m.reg) {
                case 0: break; // FFREE
                case 2: fpu.reg(i) = fpu.reg(0); break; // FST ST(i)
                case 3: fpu.reg(i) = fpu.reg(0); fpu.pop(); break; // FSTP ST(i)
                case 4: fpuCompare(fpu.reg(0), fpu.reg(i)); break; // FUCOM
                case 5: fpuCompare(fpu.reg(0), fpu.reg(i)); fpu.pop(); break; // FUCOMP
            }
            return;
        case 0xDE:
            switch (m.reg) {
                case 0: fpu.reg(i) += fpu.reg(0); fpu.pop(); break; // FADDP
                case 1: fpu.reg(i) *= fpu.reg(0); fpu.pop(); break; // FMULP
                case 3: if (i == 1) { fpuCompare(fpu.reg(0), fpu.reg(1)); fpu.pop(); fpu.pop(); } break; // FCOMPP
                case 4: fpu.reg(i) = fpu.reg(0) - fpu.reg(i); fpu.pop(); break; // FSUBRP
                case 5: fpu.reg(i) -= fpu.reg(0); fpu.pop(); break; // FSUBP
                case 6: fpu.reg(i) = fpu.reg(0) / fpu.reg(i); fpu.pop(); break; // FDIVRP
                case 7: fpu.reg(i) /= fpu.reg(0); fpu.pop(); break; // FDIVP
            }
            return;
        case 0xDF:
            if (m.reg == 0) { fpu.pop(); } // FFREEP
            else if (m.reg == 4 && i == 0) { setReg16(EAX, fpu.sw); } // FNSTSW AX
            else if (m.reg == 5) { fpuCompare(fpu.reg(0), fpu.reg(i), true); fpu.pop(); } // FUCOMIP
            else if (m.reg == 6) { fpuCompare(fpu.reg(0), fpu.reg(i), true); fpu.pop(); } // FCOMIP
            return;
    }
    (void)start_eip;
}

} // namespace dk4
