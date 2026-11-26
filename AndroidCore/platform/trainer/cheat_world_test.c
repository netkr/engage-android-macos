/* Host regression for the world rules. Link with cheat_world.c and the
 * headers from the pinned Android host and desktop trainer. */
#include <assert.h>
#include <stdarg.h>
#include <stdio.h>
#include "cheat_sites.h"
#include "trainer_cheats.h"

uint64_t engage_trainer_main_base = UINT64_C(0xb50000000);
volatile uint64_t g_map_epoch;
static uint32_t user[192], expected_getter;
static int stored, manual, calls;
static int visited[64];

int engage_trainer_manual_write(void) { return manual; }
void guest_query(uint64_t address, MemInfo *out) {
    assert(address >= (uintptr_t)user && address < (uintptr_t)(user + 192));
    *out = (MemInfo){.base = (uintptr_t)user, .size = sizeof user, .perm = PERM_R | PERM_W};
}
uint64_t rt_call(GuestCtx *c, uint64_t address, int count, ...) {
    assert(address == engage_trainer_main_base + expected_getter && count == 2);
    va_list args;
    va_start(args, count);
    assert(va_arg(args, uint64_t) == (uintptr_t)user);
    assert(va_arg(args, uint64_t) == 0);
    va_end(args);
    ++calls;
    return stored;
}

static CheatFlow run(GuestCtx *c, uint32_t rva) {
    for (size_t i = 0; i < cheat_world_count; ++i) {
        if (cheat_world_sites[i].rva == rva) {
            visited[i] = 1;
            return cheat_world_sites[i].effect(c, 1);
        }
    }
    assert(0 && "missing world rule site");
    return CHEAT_ORIGINAL;
}

int main(void) {
    GuestCtx c = {0};
    assert(run(&c, 0x027b1920) == CHEAT_RETURN && c.x[0] == 999);
    c.x[20] = UINT32_MAX;
    assert(run(&c, 0x027b1d38) == CHEAT_ORIGINAL && c.x[20] == 0);
    c.x[20] = 3;
    assert(run(&c, 0x027b1d38) == CHEAT_ORIGINAL && c.x[20] == 3);
    c.x[8] = UINT64_C(0xbeef00000061);
    assert(run(&c, 0x01fae7a8) == CHEAT_NEXT && c.x[8] == 97);
    c.x[19] = (uintptr_t)user;
    user[0x58 / 4] = 800;
    user[0x6c / 4] = 1000;
    c.x[1] = 700;
    assert(run(&c, 0x0250e468) == CHEAT_NEXT && c.x[0] == 800);
    c.x[21] = 900;
    assert(run(&c, 0x0250ed18) == CHEAT_NEXT);
    manual = 1;
    assert(run(&c, 0x0250e468) == CHEAT_ORIGINAL);
    assert(run(&c, 0x0250ed18) == CHEAT_ORIGINAL);
    manual = 0;
    c.x[1] = 900;
    c.x[21] = 1100;
    assert(run(&c, 0x0250e468) == CHEAT_ORIGINAL);
    assert(run(&c, 0x0250ed18) == CHEAT_ORIGINAL);
    uint32_t ingot_setters[] = {0x0250e640, 0x0250e8a0, 0x0250eb00};
    uint32_t ingot_getters[] = {0x0250e590, 0x0250e7f0, 0x0250ea50};
    c.x[0] = (uintptr_t)user;
    for (int i = 0; i < 3; ++i) {
        expected_getter = ingot_getters[i];
        stored = 20 + i;
        c.x[1] = stored - 1;
        assert(run(&c, ingot_setters[i]) == CHEAT_RETURN);
        manual = 1;
        assert(run(&c, ingot_setters[i]) == CHEAT_ORIGINAL);
        manual = 0;
        c.x[1] = stored;
        assert(run(&c, ingot_setters[i]) == CHEAT_ORIGINAL);
    }
    assert(calls == 6);
    c.x[8] = c.x[9] = UINT64_MAX;
    assert(run(&c, 0x024a64bc) == CHEAT_NEXT && !c.x[9]);
    assert(run(&c, 0x024a6594) == CHEAT_NEXT && !c.x[8]);
    c.x[8] = 3;
    assert(run(&c, 0x01a1994c) == CHEAT_NEXT && c.x[22] == 3);
    assert(run(&c, 0x01a2899c) == CHEAT_NEXT && c.x[0] == 1);
    assert(run(&c, 0x02340bf0) == CHEAT_RETURN && c.x[0] == 1);
    c.x[20] = 2;
    assert(run(&c, 0x02b4da88) == CHEAT_NEXT && c.x[0] == 35);
    assert(run(&c, 0x01c5a5ac) == CHEAT_NEXT && c.x[0] == 103);
    assert(run(&c, 0x01c5a8ac) == CHEAT_NEXT && c.x[0] == 1);
    for (unsigned flags = 0; flags < 16; ++flags) {
        c.nzcv = (uint64_t)flags << 28;
        int le = (flags & 4) || ((flags >> 3) != (flags & 1));
        assert(run(&c, 0x02b4e90c) == (le ? CHEAT_BRANCH : CHEAT_NEXT));
    }
    assert(run(&c, 0x02b4e92c) == CHEAT_NEXT && c.x[0] == 1);
    assert(run(&c, 0x01caa7a4) == CHEAT_NEXT && !c.x[20]);
    assert(run(&c, 0x0278f4c4) == CHEAT_NEXT && !c.x[8]);
    user[0x25c/4] = 41;
    user[0x284/4] = 42;
    user[0x1b0/4] = 43;
    uint32_t targets[] = {0x0279039c, 0x02791438, 0x02dc6a5c, 0x02dc7af0, 0x02dd1c88, 0x02dd2d28};
    for (unsigned i = 0; i < 6; ++i)
        assert(run(&c, targets[i]) == CHEAT_NEXT && c.x[9] == 41 + i / 2);
    assert(run(&c, 0x0278f9b4) == CHEAT_NEXT && c.nzcv == 0x60000000);
    assert(run(&c, 0x02dc5fc4) == CHEAT_NEXT && c.nzcv == 0x60000000);
    c.x[8] = UINT64_C(0xfedc0000000b);
    assert(run(&c, 0x02700064) == CHEAT_NEXT && c.x[8] == 11);
    assert(run(&c, 0x026f2964) == CHEAT_NEXT && !c.x[8]);
    c.q[0] = ~(__uint128_t)0;
    c.q[1] = 0x3fa00000; /* 1.25f */
    assert(run(&c, 0x026f29d0) == CHEAT_NEXT && c.nzcv == 0x60000000);
    assert(run(&c, 0x026f4714) == CHEAT_NEXT && !c.q[0]);
    c.q[1] = 0x7fc00000; /* Quiet NaN must produce unordered flags. */
    assert(run(&c, 0x026f29d0) == CHEAT_NEXT && c.nzcv == 0x30000000);
    assert(run(&c, 0x026f4714) == CHEAT_NEXT && ((uint32_t)c.q[0] & 0x7fffffff) > 0x7f800000);
    assert(run(&c, 0x02d8158c) == CHEAT_NEXT && !c.x[1]);
    assert(run(&c, 0x02d813b4) == CHEAT_BRANCH);
    uint32_t skipped[] = {0x01a190f8, 0x01a25dd8, 0x02952c70, 0x01c5a8a8,
                          0x0278faf0, 0x0278fafc, 0x02dd10e0, 0x026f2624,
                          0x026f26bc, 0x026f275c, 0x01e63640};
    for (size_t i = 0; i < sizeof skipped / sizeof skipped[0]; ++i)
        assert(run(&c, skipped[i]) == CHEAT_NEXT);
    uint64_t covered = 0;
    for (size_t i = 0; i < cheat_world_count; ++i) {
        assert(visited[i]);
        covered |= UINT64_C(1) << cheat_world_sites[i].slot;
        if (cheat_world_sites[i].rva == 0x02b4e90c) assert(cheat_world_sites[i].branch_rva == 0x02b4e92c);
        if (cheat_world_sites[i].rva == 0x02d813b4) assert(cheat_world_sites[i].branch_rva == 0x02d813e8);
    }
    assert(covered == ((UINT64_C(1)<<36) - (UINT64_C(1)<<13)));
    printf("PASS: 23 world rules, %zu native sites, manual writes, getters, branches, float flags.\n", cheat_world_count);
    return 0;
}
