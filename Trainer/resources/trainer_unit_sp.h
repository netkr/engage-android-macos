#pragma once
#include "trainer_sp.h"

struct Cpu;

// Called synchronously by the gameplay tick. A zero edit_id requests only a
// snapshot. A roster that cannot be fully validated returns zero without edits.
int trainer_unit_sp_read(struct Cpu *c, TrainerSpRow *rows, int capacity,
                         uint64_t edit_id, int edit_value, int *applied);
