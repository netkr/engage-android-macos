"""Exercise the trainer's ARM64 dispatch bytes with Unicorn and a host-built gate DLL."""
import ctypes as c
import struct
import sys
import re
from pathlib import Path
from unicorn import Uc, UC_ARCH_ARM64, UC_MODE_ARM
from unicorn import arm64_const as regs
from unicorn.arm64_const import (UC_ARM64_REG_LR, UC_ARM64_REG_NZCV, UC_ARM64_REG_PC,
                                 UC_ARM64_REG_SP, UC_ARM64_REG_X0, UC_ARM64_REG_X16)

emit = c.CDLL(sys.argv[1]).engage_make_cheat_gate
emit.argtypes = [c.POINTER(c.c_uint32), c.c_uint64, c.c_uint64, c.c_uint32,
                 c.c_uint64, c.c_uint64]
site, gate, switch, stack = 0x2000, 0x4000, 0x6000, 0x8000

def run(word, on=0, x0=0, nzcv=0x60000000):
    words = (c.c_uint32 * 24)()
    assert emit(words, gate, site, word, switch, site+0x40)
    cpu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    cpu.mem_map(0x1000, 0x8000)
    cpu.mem_write(gate, bytes(words))
    cpu.mem_write(switch, struct.pack("<I", on))
    for reg, value in ((UC_ARM64_REG_X16, 0x12345678), (UC_ARM64_REG_LR, 0x2110),
                       (UC_ARM64_REG_X0, x0), (UC_ARM64_REG_SP, stack), (UC_ARM64_REG_NZCV, nzcv)):
        cpu.reg_write(reg, value)
    pc = gate
    for _ in range(16):
        cpu.emu_start(pc, 0, count=1)
        pc = cpu.reg_read(UC_ARM64_REG_PC)
        if not (gate <= pc < gate+96) or pc == gate + 10*4:
            break
    assert cpu.reg_read(UC_ARM64_REG_X16) == 0x12345678
    assert cpu.reg_read(UC_ARM64_REG_SP) == stack
    assert cpu.reg_read(UC_ARM64_REG_NZCV) == nzcv
    return pc, cpu.reg_read(UC_ARM64_REG_X0), cpu.reg_read(UC_ARM64_REG_LR)

assert run(0x11000400)[:2] == (site+4, 1)       # add w0,w0,#1
assert run(0x11000400, on=1)[:2] == (gate+40, 0)
assert run(0x94000020) == (site+0x80, 0, site+4)
for op, taken, missed in ((0x54000400, 0, 0), (0x34000400, 0, 1), (0x36000400, 0, 1)):
    assert run(op, x0=taken)[0] == site+0x80
    assert run(op, x0=missed, nzcv=0)[0] == site+4
assert run(0x10ffffe0)[:2] == (site+4, site-4)  # adr x0,.-4
assert run(0xb0000000)[:2] == (site+4, site+4096)
assert run(0xd65f03c0)[0] == 0x2110

# Simulate the exact post-dispatch SP used by Somniel. The return stub must
# pop the guest FP/LR once before replay, skip, return or forced branch.
for flow, target in enumerate((site+4, site+4, site+0x80, site+0x40)):
    words = (c.c_uint32 * 24)()
    assert emit(words, gate, site, 0x11000400, switch, site+0x40)
    cpu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    cpu.mem_map(0x1000, 0x8000)
    cpu.mem_write(gate, bytes(words))
    cpu.mem_write(stack-16, struct.pack("<QQ", 0x345678, site+0x80))
    cpu.reg_write(UC_ARM64_REG_SP, stack-16)
    cpu.reg_write(UC_ARM64_REG_NZCV, 0xb0000000)
    cpu.emu_start(gate + (12 + flow*2)*4, target, count=8)
    assert cpu.reg_read(UC_ARM64_REG_PC) == target
    assert cpu.reg_read(UC_ARM64_REG_SP) == stack
    assert cpu.reg_read(regs.UC_ARM64_REG_X29) == 0x345678
    assert cpu.reg_read(UC_ARM64_REG_LR) == site+0x80
    assert cpu.reg_read(UC_ARM64_REG_NZCV) == 0xb0000000
    assert cpu.reg_read(UC_ARM64_REG_X0) == int(flow == 0)
print("ARM64 trainer gates passed: off/on, calls, branches, address loads and all four callback exits")

if len(sys.argv) > 2:
    # Run every real instruction both in its original position and through
    # its disabled gate. Compare control flow, all integer/SIMD registers,
    # flags and live stack/object memory. Test both conditional branch paths.
    game = Path(sys.argv[2]).read_bytes()
    entries = []
    for module in ("cheat_battle.c", "cheat_world.c"):
        entries.extend(re.findall(r"\{(0x[0-9a-f]+),\s*(0x[0-9a-f]+),",
                       Path(__file__).with_name(module).read_text("utf-8")))
    assert len(entries) == len({rva for rva, _ in entries}) >= 36
    xregs = [getattr(regs, "UC_ARM64_REG_X" + str(i)) for i in range(31)]
    qregs = [getattr(regs, "UC_ARM64_REG_Q" + str(i)) for i in range(32)]
    all_regs = xregs + qregs + [UC_ARM64_REG_SP, UC_ARM64_REG_NZCV, UC_ARM64_REG_PC]
    base, bridge, data = 0x1000000, 0x5000000, 0x6000000
    cpu = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    cpu.mem_map(base, data+0x10000-base)
    for rva, word in entries:
        offset, op = int(rva, 16), int(word, 16)
        assert struct.unpack_from("<I", game, offset)[0] == op
        addr = base+offset
        words = (c.c_uint32 * 24)()
        assert emit(words, bridge, addr, op, data+0x100, 0)
        cpu.mem_write(bridge, bytes(words))
        cpu.ctl_remove_cache(bridge, bridge+96)
        cpu.mem_write(addr, struct.pack("<I", op))
        cpu.ctl_remove_cache(addr & ~4095, (addr & ~4095) + 4096)
        for variant in (0, 1):
            def execute(start):
                cpu.mem_write(data, bytes(0x5000))
                for i, reg in enumerate(xregs):
                    cpu.reg_write(reg, data+0x1000+4*i+variant)
                cpu.reg_write(UC_ARM64_REG_LR, addr+0x40)
                for i, reg in enumerate(qregs):
                    cpu.reg_write(reg, (0x3f800000+i)*(1+variant))
                cpu.reg_write(UC_ARM64_REG_SP, data+0x4000)
                cpu.reg_write(UC_ARM64_REG_NZCV, variant*0xf0000000)
                pc = start
                for _ in range(12):
                    try:
                        cpu.emu_start(pc, 0, count=1)
                    except Exception as exc:
                        raise AssertionError((hex(offset), hex(op), hex(pc), hex(start))) from exc
                    pc = cpu.reg_read(UC_ARM64_REG_PC)
                    if not bridge <= pc < bridge+96:
                        break
                return (tuple(cpu.reg_read(r) for r in all_regs),
                        bytes(cpu.mem_read(data+0x1000, 0x1700)), bytes(cpu.mem_read(data+0x4000, 0x50)))
            assert execute(addr) == execute(bridge), hex(offset)
    print(f"All {len(entries)} real Engage sites replay identically with their switches off (two inputs each).")
