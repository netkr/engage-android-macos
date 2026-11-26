/* Engage 2.0.0 inventory, Emblem, support and Somniel rules from
 * Trainer/cheats/world.py. Addresses are relative to the game's main text. */
#include "cheat_sites.h"
#include "trainer_cheats.h"
#include "trainer_memory.h"

static CheatFlow skip(GuestCtx *c, int value) { return CHEAT_NEXT; }
static CheatFlow branch(GuestCtx *c, int value) { return CHEAT_BRANCH; }

/* The original destination is a W register: clear its high 32 bits even
 * when the rule only removes a decrement. */
#define WRITE_W(name, reg, expression, flow)                       \
    static CheatFlow name(GuestCtx *c, int value) {                \
        c->x[reg] = (uint32_t)(expression);                        \
        return flow;                                               \
    }
WRITE_W(item_count,        0, 999, CHEAT_RETURN)
WRITE_W(bond_cap,          0, 1, CHEAT_RETURN)
WRITE_W(one_w0,            0, 1, CHEAT_NEXT)
WRITE_W(zero_w1,           1, 0, CHEAT_NEXT)
WRITE_W(zero_w8,           8, 0, CHEAT_NEXT)
WRITE_W(zero_w9,           9, 0, CHEAT_NEXT)
WRITE_W(zero_w20,         20, 0, CHEAT_NEXT)
WRITE_W(preserve_w8,       8, c->x[8], CHEAT_NEXT)
WRITE_W(keep_engaged,     22, c->x[8], CHEAT_NEXT)
WRITE_W(fast_support,      0, (uint32_t)c->x[8] + 100u, CHEAT_NEXT)
WRITE_W(fast_bond,         0, (uint32_t)c->x[8] + ((uint32_t)c->x[20] << 4), CHEAT_NEXT)
WRITE_W(pushup_target,     9, LD32(c->x[19] + 0x25c), CHEAT_NEXT)
WRITE_W(situp_target,      9, LD32(c->x[19] + 0x284), CHEAT_NEXT)
WRITE_W(squat_target,      9, LD32(c->x[19] + 0x1b0), CHEAT_NEXT)
#undef WRITE_W

static CheatFlow keep_inventory(GuestCtx *c, int value) {
    if ((int32_t)c->x[20] < 0) c->x[20] = 0;
    return CHEAT_ORIGINAL;  /* ADD W0,W8,W20 uses the adjusted delta. */
}

static CheatFlow keep_gold(GuestCtx *c, int value) {
    if (engage_trainer_manual_write()) return CHEAT_ORIGINAL;
    int32_t previous = (int32_t)LD32(c->x[19] + 0x58);
    if ((int32_t)c->x[1] >= previous) return CHEAT_ORIGINAL;
    c->x[0] = (uint32_t)previous;
    return CHEAT_NEXT;
}

static CheatFlow keep_fragments(GuestCtx *c, int value) {
    if (engage_trainer_manual_write()) return CHEAT_ORIGINAL;
    int32_t previous = (int32_t)LD32(c->x[19] + 0x6c);
    return (int32_t)c->x[21] > previous ? CHEAT_ORIGINAL : CHEAT_NEXT;
}

/* The three variable-dictionary keys each have their own game getter.
 * rt_call preserves X/Q, SP, NZCV and the outer callback's return state. */
static CheatFlow keep_ingot(GuestCtx *c, uint64_t getter) {
    if (engage_trainer_manual_write()) return CHEAT_ORIGINAL;
    int32_t wanted = (int32_t)c->x[1];
    int32_t previous = (int32_t)trainer_call(c, getter, 2, c->x[0], UINT64_C(0));
    return wanted < previous ? CHEAT_RETURN : CHEAT_ORIGINAL;
}
static CheatFlow iron(GuestCtx *c, int value) { return keep_ingot(c, UINT64_C(0x700250e590)); }
static CheatFlow steel(GuestCtx *c, int value) { return keep_ingot(c, UINT64_C(0x700250e7f0)); }
static CheatFlow silver(GuestCtx *c, int value) { return keep_ingot(c, UINT64_C(0x700250ea50)); }

static CheatFlow bond_talk_le(GuestCtx *c, int value) {
    unsigned flags = (unsigned)(c->nzcv >> 28);
    int negative = (flags & 8) != 0, zero = (flags & 4) != 0, overflow = (flags & 1) != 0;
    return zero || negative != overflow ? CHEAT_BRANCH : CHEAT_NEXT;
}

static CheatFlow compare_w8_to_itself(GuestCtx *c, int value) {
    c->nzcv = UINT32_C(0x60000000);  /* CMP W8,W8: Z and C. */
    return CHEAT_NEXT;
}

static float float_s1(const GuestCtx *c) {
    uint32_t bits = (uint32_t)c->q[1];
    float operand;
    memcpy(&operand, &bits, sizeof operand);
    return operand;
}

static CheatFlow compare_s1_to_itself(GuestCtx *c, int value) {
    float operand = float_s1(c);
#ifdef __aarch64__
    __asm__ volatile("fcmp %s1, %s1\n\tmrs %0, nzcv"
                     : "=r"(c->nzcv) : "w"(operand) : "cc");
#else
    c->nzcv = operand != operand ? UINT32_C(0x30000000) : UINT32_C(0x60000000);
#endif
    return CHEAT_NEXT;
}

static CheatFlow subtract_s1_from_itself(GuestCtx *c, int value) {
    float operand = float_s1(c);
    float result = operand - operand;
    uint32_t bits;
    memcpy(&bits, &result, sizeof bits);
    c->q[0] = bits;  /* Scalar FSUB zeroes the other lanes. */
    return CHEAT_NEXT;
}

const CheatSite cheat_world_sites[] = {
    {0x027b1920, 0xd10103ff, CHEAT_INVENTORY_999,           item_count, 0},
    {0x027b1d38, 0x0b140100, CHEAT_KEEP_INVENTORY,          keep_inventory, 0},
    {0x01fae7a8, 0x51000508, CHEAT_KEEP_ITEM_USES,          preserve_w8, 0},
    {0x0250e468, 0x2a0103e0, CHEAT_KEEP_GOLD,               keep_gold, 0},
    {0x0250ed18, 0xb9006e75, CHEAT_KEEP_BOND_FRAGMENTS,     keep_fragments, 0},
    {0x0250e640, 0xd10103ff, CHEAT_KEEP_INGOTS,              iron, 0},
    {0x0250e8a0, 0xd10103ff, CHEAT_KEEP_INGOTS,              steel, 0},
    {0x0250eb00, 0xd10103ff, CHEAT_KEEP_INGOTS,              silver, 0},
    {0x024a64bc, 0x79446109, CHEAT_KEEP_SP,                  zero_w9, 0},
    {0x024a6594, 0x4b090108, CHEAT_KEEP_SP,                  zero_w8, 0},
    {0x01a190f8, 0x39024520, CHEAT_KEEP_ENGAGE_ENERGY,       skip, 0},
    {0x01a25dd8, 0x3902473f, CHEAT_KEEP_ENGAGE_ENERGY,       skip, 0},
    {0x01a1994c, 0x11000516, CHEAT_KEEP_ENGAGED,             keep_engaged, 0},
    {0x01a2899c, 0x1a9f17e0, CHEAT_UNLIMITED_ENGAGE_SKILL,   one_w0, 0},
    {0x02952c70, 0x5400006a, CHEAT_RANK_S_RING,              skip, 0},
    {0x02340bf0, 0xd10103ff, CHEAT_BOND_LEVEL_CAP,           bond_cap, 0},
    {0x02b4da88, 0x0b140100, CHEAT_FAST_BOND,                fast_bond, 0},
    {0x01c5a5ac, 0x0b130100, CHEAT_FAST_SUPPORT,             fast_support, 0},
    {0x01c5a8a8, 0x5400006d, CHEAT_ALL_SUPPORT_TALKS,        skip, 0},
    {0x01c5a8ac, 0x2a1f03e0, CHEAT_ALL_SUPPORT_TALKS,        one_w0, 0},
    {0x02b4e90c, 0x54000100, CHEAT_ALL_BOND_TALKS,           bond_talk_le, 0x02b4e92c},
    {0x02b4e92c, 0x2a1f03e0, CHEAT_ALL_BOND_TALKS,           one_w0, 0},
    {0x01caa7a4, 0x1a9706d4, CHEAT_UNLIMITED_TRAINING,       zero_w20, 0},
    {0x0278f4c4, 0x394a0268, CHEAT_PERFECT_TRAINING,         zero_w8, 0},
    {0x0278faf0, 0x54000825, CHEAT_PERFECT_TRAINING,         skip, 0},
    {0x0278fafc, 0x540007c5, CHEAT_PERFECT_TRAINING,         skip, 0},
    {0x0278f9b4, 0x6b0a011f, CHEAT_PERFECT_TRAINING,         compare_w8_to_itself, 0},
    {0x0279039c, 0xb9426669, CHEAT_PERFECT_TRAINING,         pushup_target, 0},
    {0x02791438, 0xb9426669, CHEAT_PERFECT_TRAINING,         pushup_target, 0},
    {0x02dc5fc4, 0x6b0a011f, CHEAT_PERFECT_TRAINING,         compare_w8_to_itself, 0},
    {0x02dc6a5c, 0xb941fe69, CHEAT_PERFECT_TRAINING,         situp_target, 0},
    {0x02dc7af0, 0xb941fe69, CHEAT_PERFECT_TRAINING,         situp_target, 0},
    {0x02dd10e0, 0x36000068, CHEAT_PERFECT_TRAINING,         skip, 0},
    {0x02dd1c88, 0xb941ee69, CHEAT_PERFECT_TRAINING,         squat_target, 0},
    {0x02dd2d28, 0xb941ee69, CHEAT_PERFECT_TRAINING,         squat_target, 0},
    {0x02700064, 0x51000508, CHEAT_UNLIMITED_FISHING,        preserve_w8, 0},
    {0x026f2624, 0x540000e9, CHEAT_FAST_FISHING_HOOK,        skip, 0},
    {0x026f26bc, 0x54fffbab, CHEAT_FAST_FISHING_HOOK,        skip, 0},
    {0x026f275c, 0x54fff6a5, CHEAT_FAST_FISHING_HOOK,        skip, 0},
    {0x026f2964, 0x39424668, CHEAT_EASY_FISHING,             zero_w8, 0},
    {0x026f29d0, 0x1e212000, CHEAT_EASY_FISHING,             compare_s1_to_itself, 0},
    {0x026f4714, 0x1e203820, CHEAT_EASY_FISHING,             subtract_s1_from_itself, 0},
    {0x02d8158c, 0x52800021, CHEAT_UNLIMITED_COOKING,        zero_w1, 0},
    {0x01e63640, 0x34000080, CHEAT_FREE_INGREDIENTS,         skip, 0},
    {0x02d813b4, 0x540001ab, CHEAT_FREE_INGREDIENTS,         branch, 0x02d813e8},
};
const size_t cheat_world_count = sizeof cheat_world_sites / sizeof cheat_world_sites[0];
