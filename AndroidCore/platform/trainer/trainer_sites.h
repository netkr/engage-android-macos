#pragma once

#include "guest.h"

void engage_install_trainer(const NsoModule *mods, int nmods, Island *islands, int count);
int engage_trainer_supported(void);
int engage_trainer_factor(int sp);
void engage_trainer_factor_set(int sp, int factor);
int engage_cheats_ready(void);
int engage_cheat_value(int slot);
int engage_cheat_set(int slot, int value);
