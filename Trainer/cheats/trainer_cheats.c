#define TRAINER_CHEATS_IMPLEMENTATION
#include "trainer_cheats.h"
#include <stdatomic.h>

// The menu writes on the present thread. Hooks read on the game threads.
static _Atomic int options[CHEAT_COUNT];

__declspec(dllexport) int trainer_cheat_get(int slot) {
    if ((unsigned)slot >= CHEAT_COUNT) return 0;
    return atomic_load_explicit(&options[slot], memory_order_relaxed);
}

void trainer_cheat_set(int slot, int value) {
    if ((unsigned)slot >= CHEAT_COUNT) return;
    int allowed;
    switch (slot) {
    case CHEAT_GROWTH_BONUS: allowed = value == 0 || value == 1 || value == 3; break;
    case CHEAT_MOVEMENT_BONUS: allowed = value == 0 || value == 2 || value == 5 || value == 16; break;
    case CHEAT_DAMAGE_BONUS: allowed = value == 0 || value == 2 || value == 5 || value == 8; break;
    default: allowed = value == 0 || value == 1; break;
    }
    if (allowed) atomic_store_explicit(&options[slot], value, memory_order_relaxed);
}
