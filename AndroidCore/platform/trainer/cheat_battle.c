/* Engage 2.0.0. These callbacks implement the checks in the desktop battle
 * and growth modules at the corresponding game instructions. */
#include "cheat_sites.h"
#include "trainer_cheats.h"
#include "trainer_memory.h"

static int unit_force(uint64_t unit) {
    if (!unit || unit > UINT64_MAX - 0x50) return -1;
    uint64_t force = LD64(unit + 0x50);
    if (!force || force > UINT64_MAX - 0x20 ||
        !trainer_readable(force + 0x20, sizeof(int32_t))) return -1;
    return (int32_t)LD32(force + 0x20);
}

/* BattleInfoSide.Unit is the acting unit even during a counterattack. */
static int attacker_force(uint64_t side) {
    return side && side <= UINT64_MAX - 0x20 ? unit_force(LD64(side + 0x20)) : -1;
}

static CheatFlow can_act(GuestCtx *c, int value) {
    (void)value;
    if (unit_force(c->x[19]) != 0) return CHEAT_ORIGINAL;
    c->x[0] = 1;
    return CHEAT_NEXT;
}

static CheatFlow movement(GuestCtx *c, int value) {
    if (unit_force(c->x[21]) == 0)
        c->x[26] = (uint32_t)c->x[26] + (uint32_t)value;
    return CHEAT_ORIGINAL;
}

static CheatFlow chain_range(GuestCtx *c, int value) {
    (void)value;
    if (unit_force(c->x[0]) != 0) return CHEAT_ORIGINAL;
    c->x[0] = 1;
    c->x[30] = engage_trainer_main_base + 0x01c75424;
    return CHEAT_NEXT;
}

static CheatFlow skip(GuestCtx *c, int value) {
    (void)c;
    (void)value;
    return CHEAT_NEXT;
}

static CheatFlow hit_rate(GuestCtx *c, int value) {
    (void)value;
    int hit = engage_cheat_value(CHEAT_ALWAYS_HIT);
    int avoid = engage_cheat_value(CHEAT_ALWAYS_AVOID);
    if (hit || avoid) {
        int force = attacker_force(c->x[21]);
        if (force == 1 && avoid) c->x[8] = 0;
        if (force >= 0 && force != 1 && hit) c->x[8] = 100;
    }
    return CHEAT_ORIGINAL;
}

static CheatFlow critical(GuestCtx *c, int value) {
    (void)value;
    int force = attacker_force(c->x[20]);
    if (force >= 0 && force != 1) c->x[0] = 1;
    return CHEAT_ORIGINAL;
}

static CheatFlow enemy_damage(GuestCtx *c, int value) {
    (void)value;
    uint64_t defender = c->x[22];
    if (defender && defender <= UINT64_MAX - 0xa8 && attacker_force(c->x[21]) == 1) {
        uint64_t address = defender + 0xa8;
        MemInfo region;
        guest_query(address, &region);
        if ((region.perm & PERM_W) && address >= region.base && region.size >= 4 &&
            address - region.base <= region.size - 4) {
            uint32_t damage = 0;
            memcpy((void *)(uintptr_t)address, &damage, sizeof(damage));
        }
    }
    return CHEAT_ORIGINAL;
}

static CheatFlow damage_bonus(GuestCtx *c, int value) {
    int force = attacker_force(c->x[20]);
    if (force >= 0 && force != 1) c->x[25] = (uint32_t)c->x[25] + (uint32_t)value;
    return CHEAT_ORIGINAL;
}

/* After each award store, the source register is restored from the stack
 * before returning. SP is already computed and stored from another register. */
static CheatFlow fixed_exp_w21(GuestCtx *c, int value) {
    (void)value;
    c->x[21] = 100;
    return CHEAT_ORIGINAL;
}

static CheatFlow fixed_exp_w19(GuestCtx *c, int value) {
    (void)value;
    c->x[19] = 100;
    return CHEAT_ORIGINAL;
}

static CheatFlow growth_loop(GuestCtx *c, int value) {
    (void)c;
    (void)value;
    return CHEAT_BRANCH;
}

static CheatFlow growth_points(GuestCtx *c, int value) {
    c->x[20] = 100u * (uint32_t)value - 1u;
    return CHEAT_BRANCH;
}

static CheatFlow class_aptitude(GuestCtx *c, int value) {
    (void)value;
    c->x[28] = (uint32_t)c->x[27];
    return CHEAT_NEXT;
}

static CheatFlow class_seal(GuestCtx *c, int value) {
    (void)value;
    c->x[11] = 1;
    return CHEAT_NEXT;
}

/* Skip only the three ItemData.AddInventory debits during reclass confirmation.
 * Preserve the architectural link that each skipped call would have written. */
#define SKIP_DEBIT(name, resume)                              \
    static CheatFlow name(GuestCtx *c, int value) {           \
        (void)value;                                          \
        c->x[30] = engage_trainer_main_base + (resume);       \
        return CHEAT_NEXT;                                    \
    }
SKIP_DEBIT(main_seal_debit,   0x01b3242c)
SKIP_DEBIT(extra_seal_debit1, 0x01b32458)
SKIP_DEBIT(extra_seal_debit2, 0x01b3248c)
#undef SKIP_DEBIT

const CheatSite cheat_battle_sites[] = {
    {0x01a29b7c, 0x2a1f03e0, CHEAT_UNLIMITED_ACTIONS, can_act, 0},
    {0x02c1ecd0, 0xf9400f88, CHEAT_MOVEMENT_BONUS, movement, 0},
    {0x01c75420, 0x97fffcdc, CHEAT_CHAIN_ANY_DISTANCE, chain_range, 0},
    {0x0270db44, 0x11000508, CHEAT_UNLIMITED_REWIND, skip, 0},
    {0x02471564, 0xb90003e8, -1, hit_rate, 0}, /* STR W8,[SP] after FCVTZS */
    {0x02472574, 0x7200001f, CHEAT_ALWAYS_CRIT, critical, 0},
    {0x02471814, 0x2a0003f8, CHEAT_NO_DAMAGE, enemy_damage, 0},
    {0x024726f0, 0x7100073f, CHEAT_DAMAGE_BONUS, damage_bonus, 0},
    {0x01f7ea1c, 0xb9000a95, CHEAT_FIXED_EXP, fixed_exp_w21, 0},
    {0x01f7ea70, 0xb9000ad5, CHEAT_FIXED_EXP, fixed_exp_w21, 0},
    {0x01f7ead4, 0xb9000ab3, CHEAT_FIXED_EXP, fixed_exp_w19, 0},
    {0x01a3a3cc, 0x54000ee1, CHEAT_GROWTH_BONUS, growth_loop, 0x01a3a5a8},
    {0x01a3a65c, 0x350003b4, CHEAT_GROWTH_BONUS, growth_points, 0x01a3a6d0},
    {0x01a3a740, 0x3607f7a0, CHEAT_GROWTH_BONUS, skip, 0},
    {0x019c681c, 0x0a08037c, CHEAT_IGNORE_CLASS_APTITUDE, class_aptitude, 0},
    {0x019c6f64, 0x1a9f07eb, CHEAT_NO_CLASS_SEAL, class_seal, 0},
    {0x01b32428, 0x9431fe02, CHEAT_NO_CLASS_SEAL, main_seal_debit, 0},
    {0x01b32454, 0x9431fdf7, CHEAT_NO_CLASS_SEAL, extra_seal_debit1, 0},
    {0x01b32488, 0x9431fdea, CHEAT_NO_CLASS_SEAL, extra_seal_debit2, 0},
};

const size_t cheat_battle_count = sizeof(cheat_battle_sites) / sizeof(*cheat_battle_sites);
