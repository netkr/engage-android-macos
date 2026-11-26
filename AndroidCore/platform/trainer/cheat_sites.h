#pragma once
#include "guest.h"
#include "trainer_cheats.h"
#include "trainer_sites.h"

typedef enum { CHEAT_ORIGINAL, CHEAT_NEXT, CHEAT_RETURN, CHEAT_BRANCH } CheatFlow;
typedef CheatFlow (*CheatEffect)(GuestCtx *ctx, int value);
typedef struct {
    uint32_t rva, instruction;
    int slot;
    CheatEffect effect;
    uint32_t branch_rva;
} CheatSite;

extern const CheatSite cheat_battle_sites[], cheat_world_sites[];
extern const size_t cheat_battle_count, cheat_world_count;
int engage_trainer_manual_write(void);
void engage_install_cheats(const NsoModule *game, Island *islands, int count);
