#pragma once
#include <pthread.h>
#include <stdint.h>
#include <string.h>
#include <time.h>
#include "guest.h"

/* Only the Engage 2.0.0 image's static addresses are relocated. IL2CPP object
 * pointers and return values already refer to this process's guest mappings. */
extern uint64_t engage_trainer_main_base;
static inline uint64_t trainer_main_address(uint64_t desktop_address) {
    return engage_trainer_main_base + (desktop_address - UINT64_C(0x7000000000));
}

uint64_t rt_call(GuestCtx *, uint64_t, int, ...);
#define trainer_call(c, pc, ...) rt_call((c), trainer_main_address(pc), __VA_ARGS__)

static inline uint64_t trainer_millis(void) {
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (uint64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

/* Each property/roster sample runs on the game thread. Most consecutive
 * UnitPool reads share one IL2CPP heap region. Drop the cached region as soon
 * as the guest changes memory protections, unmaps pages or shrinks the heap. */
static inline int trainer_readable(uint64_t address, size_t size) {
    static _Thread_local MemInfo region;
    static _Thread_local uint64_t last_epoch;
    if (!address || !size || address > UINT64_MAX - size) return 0;
    uint64_t epoch = __atomic_load_n(&g_map_epoch, __ATOMIC_ACQUIRE);
    if (!(region.perm & PERM_R) || epoch != last_epoch || address < region.base ||
        address - region.base >= region.size) {
        guest_query(address, &region);
        last_epoch = epoch;
    }
    if (!(region.perm & PERM_R) || address < region.base) return 0;
    uint64_t offset = address - region.base;
    return offset < region.size && size <= region.size - offset;
}

static inline uint64_t trainer_load(uint64_t address, size_t size) {
    uint64_t value = 0;
    if (trainer_readable(address, size)) memcpy(&value, (const void *)(uintptr_t)address, size);
    return value;
}

#define LD8(address) ((uint8_t)trainer_load((address), 1))
#define LD32(address) ((uint32_t)trainer_load((address), 4))
#define LD64(address) trainer_load((address), 8)
