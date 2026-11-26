/* Local host regression for the battle/growth callbacks. Link cheat_battle.c
 * with this file and include the game's Android guest headers. */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "cheat_sites.h"
#include "trainer_cheats.h"

static int settings[CHEAT_COUNT], page_permissions = PERM_R | PERM_W;
uint64_t engage_trainer_main_base = UINT64_C(0x100000000);
volatile uint64_t g_map_epoch;
static struct {
    uint64_t side[5], unit[11], force[5];
    uint32_t defender[44];
} heap;

int engage_cheat_value(int slot) { return settings[slot]; }

void guest_query(uint64_t address, MemInfo *out) {
    uint64_t base = (uintptr_t)&heap;
    *out = (MemInfo){0};
    if (address >= base && address - base < sizeof(heap))
        *out = (MemInfo){.base=base, .size=sizeof(heap), .perm=page_permissions};
}

static const CheatSite *site_for(uint32_t rva) {
    for (size_t i = 0; i < cheat_battle_count; ++i)
        if (cheat_battle_sites[i].rva == rva) return &cheat_battle_sites[i];
    assert(!"missing site");
    return NULL;
}

static CheatFlow run(GuestCtx *c, uint32_t rva) {
    const CheatSite *s = site_for(rva);
    int value = s->slot == -1 ? 1 : settings[s->slot];
    return value ? s->effect(c, value) : CHEAT_ORIGINAL;
}

int main(void) {
    GuestCtx c = {0};
    heap.side[4] = (uintptr_t)heap.unit;
    heap.unit[10] = (uintptr_t)heap.force;
    /* Default and all disabled must preserve every register and guest byte. */
    memset(c.x, 0xa5, sizeof(c.x));
    GuestCtx initial = c;
    for (size_t i = 0; i < cheat_battle_count; ++i)
        assert(run(&c, cheat_battle_sites[i].rva) == CHEAT_ORIGINAL);
    assert(!memcmp(&c, &initial, sizeof(c)));
    for (int slot = 0; slot <= CHEAT_DAMAGE_BONUS; ++slot) settings[slot] = 1;
    settings[CHEAT_MOVEMENT_BONUS] = 16;
    settings[CHEAT_DAMAGE_BONUS] = 8;
    c.x[19] = c.x[21] = (uintptr_t)heap.unit;
    c.x[26] = 5;
    c.x[0] = 0;
    assert(run(&c, 0x01a29b7c) == CHEAT_NEXT && c.x[0] == 1);
    assert(run(&c, 0x02c1ecd0) == CHEAT_ORIGINAL && c.x[26] == 21);
    c.x[0] = (uintptr_t)heap.unit;
    assert(run(&c, 0x01c75420) == CHEAT_NEXT && c.x[0] == 1 &&
           c.x[30] == engage_trainer_main_base + 0x01c75424);
    c.x[8] = 4;
    assert(run(&c, 0x0270db44) == CHEAT_NEXT && c.x[8] == 4);

    /* Player, enemy and allied NPC are deliberately three distinct cases. */
    for (unsigned force = 0; force < 3; ++force) {
        heap.force[4] = force;
        c.x[19] = c.x[21] = c.x[0] = (uintptr_t)heap.unit;
        c.x[26] = 5;
        assert(run(&c, 0x01a29b7c) == (force == 0 ? CHEAT_NEXT : CHEAT_ORIGINAL));
        run(&c, 0x02c1ecd0);
        assert(c.x[26] == (force == 0 ? 21u : 5u));
        c.x[0] = (uintptr_t)heap.unit;
        assert(run(&c, 0x01c75420) == (force == 0 ? CHEAT_NEXT : CHEAT_ORIGINAL));
        c.x[20] = c.x[21] = (uintptr_t)heap.side;
        c.x[22] = (uintptr_t)heap.defender;
        c.x[25] = 7;
        c.x[0] = 0;
        c.x[8] = 34;
        heap.defender[42] = 17;
        run(&c, 0x02471564);
        run(&c, 0x02472574);
        run(&c, 0x024726f0);
        run(&c, 0x02471814);
        assert(c.x[8] == (force == 1 ? 0u : 100u));
        assert(c.x[0] == (force == 1 ? 0u : 1u));
        assert(c.x[25] == (force == 1 ? 7u : 15u));
        assert(heap.defender[42] == (force == 1 ? 0u : 17u));
    }
    heap.force[4] = 1;
    settings[CHEAT_ALWAYS_AVOID] = 0;
    c.x[8] = 49;
    run(&c, 0x02471564);
    assert(c.x[8] == 49);
    settings[CHEAT_ALWAYS_AVOID] = 1;
    page_permissions = PERM_R;
    ++g_map_epoch;
    run(&c, 0x02471814);
    assert(heap.defender[42] == 17);
    heap.unit[10] = (uintptr_t)(&heap + 1);
    c.x[0] = 0;
    run(&c, 0x02471564);
    run(&c, 0x02472574);
    assert(c.x[8] == 49 && c.x[0] == 0);

    c.x[19] = 33;
    c.x[20] = 34;
    c.x[21] = 35;
    c.x[22] = 36;
    c.x[24] = 37;
    assert(run(&c, 0x01f7ea1c) == CHEAT_ORIGINAL && c.x[21] == 100 && c.x[24] == 37);
    c.x[21] = 9;
    assert(run(&c, 0x01f7ea70) == CHEAT_ORIGINAL && c.x[21] == 100 && c.x[20] == 34);
    assert(run(&c, 0x01f7ead4) == CHEAT_ORIGINAL && c.x[19] == 100 && c.x[22] == 36);
    assert(run(&c, 0x01a3a3cc) == CHEAT_BRANCH && site_for(0x01a3a3cc)->branch_rva == 0x01a3a5a8);
    assert(run(&c, 0x01a3a65c) == CHEAT_BRANCH && c.x[20] == 99);
    settings[CHEAT_GROWTH_BONUS] = 3;
    assert(run(&c, 0x01a3a65c) == CHEAT_BRANCH && c.x[20] == 299 &&
           site_for(0x01a3a65c)->branch_rva == 0x01a3a6d0);
    assert(run(&c, 0x01a3a740) == CHEAT_NEXT);
    c.x[27] = UINT64_C(0x100000033);
    assert(run(&c, 0x019c681c) == CHEAT_NEXT && c.x[28] == 0x33);
    assert(run(&c, 0x019c6f64) == CHEAT_NEXT && c.x[11] == 1);
    uint32_t debits[] = {0x01b32428, 0x01b32454, 0x01b32488};
    for (size_t i = 0; i < 3; ++i)
        assert(run(&c, debits[i]) == CHEAT_NEXT &&
               c.x[30] == engage_trainer_main_base + debits[i] + 4);
    memset(settings, 0, sizeof(settings));
    initial = c;
    for (size_t i = 0; i < cheat_battle_count; ++i)
        assert(run(&c, cheat_battle_sites[i].rva) == CHEAT_ORIGINAL);
    assert(!memcmp(&c, &initial, sizeof(c)));
    puts("19 battle and growth sites passed");
    return 0;
}
