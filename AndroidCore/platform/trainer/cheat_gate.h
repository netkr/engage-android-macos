#pragma once
#include <stdint.h>

enum { GATE_WORDS = 24, GATE_CALLBACK = 10, GATE_EXITS = 12 };
int engage_make_cheat_gate(uint32_t *words, uint64_t gate, uint64_t site,
                           uint32_t original, uint64_t option, uint64_t alternate);
uint32_t engage_gate_branch(uint64_t from, uint64_t to);
