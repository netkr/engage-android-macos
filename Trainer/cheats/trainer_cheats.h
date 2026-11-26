#pragma once

#ifdef __cplusplus
extern "C" {
#endif

// Shared IDs for the menu and game-side checks. Append new IDs at the end.
enum TrainerCheat {
    CHEAT_FIXED_EXP = 0,
    CHEAT_GROWTH_BONUS = 1,
    CHEAT_NO_CLASS_SEAL = 2,
    CHEAT_IGNORE_CLASS_APTITUDE = 3,
    CHEAT_UNLIMITED_ACTIONS = 4,
    CHEAT_MOVEMENT_BONUS = 5,
    CHEAT_CHAIN_ANY_DISTANCE = 6,
    CHEAT_UNLIMITED_REWIND = 7,
    CHEAT_ALWAYS_HIT = 8,
    CHEAT_ALWAYS_CRIT = 9,
    CHEAT_ALWAYS_AVOID = 10,
    CHEAT_NO_DAMAGE = 11,
    CHEAT_DAMAGE_BONUS = 12,
    CHEAT_INVENTORY_999 = 13,
    CHEAT_KEEP_INVENTORY = 14,
    CHEAT_KEEP_ITEM_USES = 15,
    CHEAT_KEEP_GOLD = 16,
    CHEAT_KEEP_BOND_FRAGMENTS = 17,
    CHEAT_KEEP_INGOTS = 18,
    CHEAT_KEEP_SP = 19,
    CHEAT_KEEP_ENGAGE_ENERGY = 20,
    CHEAT_KEEP_ENGAGED = 21,
    CHEAT_UNLIMITED_ENGAGE_SKILL = 22,
    CHEAT_RANK_S_RING = 23,
    CHEAT_BOND_LEVEL_CAP = 24,
    CHEAT_FAST_SUPPORT = 25,
    CHEAT_FAST_BOND = 26,
    CHEAT_ALL_SUPPORT_TALKS = 27,
    CHEAT_ALL_BOND_TALKS = 28,
    CHEAT_UNLIMITED_TRAINING = 29,
    CHEAT_UNLIMITED_FISHING = 30,
    CHEAT_UNLIMITED_COOKING = 31,
    CHEAT_FREE_INGREDIENTS = 32,
    CHEAT_PERFECT_TRAINING = 33,
    CHEAT_FAST_FISHING_HOOK = 34,
    CHEAT_EASY_FISHING = 35,
    CHEAT_COUNT
};

// A zero value selects the game's normal behavior, including for an unknown ID.
#ifdef TRAINER_CHEATS_IMPLEMENTATION
__declspec(dllexport)
#endif
int trainer_cheat_get(int slot);
void trainer_cheat_set(int slot, int value);

#ifdef __cplusplus
}
#endif
