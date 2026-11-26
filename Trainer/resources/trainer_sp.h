#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

enum { TRAINER_SP_CAPACITY = 256, TRAINER_SP_MAX = 9999 };
typedef struct {
    uint64_t id;
    int sp;
    char name[160];
} TrainerSpRow;

// Returns the copied count. A command must use the token and ID from that
// snapshot. The game thread resolves the unit again before setting its SP.
int trainer_sp_roster(TrainerSpRow *rows, int capacity, uint64_t *token);
int trainer_sp_apply(uint64_t token, uint64_t id, int value);
// 0 idle, 1 queued, 2 read back from the game, -1 rejected or expired.
int trainer_sp_status(void);

#ifdef __cplusplus
}
#endif
