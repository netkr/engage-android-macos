#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif
struct Cpu;
int trainer_snapshot(int values[5], uint64_t *token);
int trainer_apply(int field, int value, uint64_t token);
int trainer_status(void);
void trainer_game_event(struct Cpu *cpu, uint64_t pc);
#ifdef __cplusplus
}
#endif
