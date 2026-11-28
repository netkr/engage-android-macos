#ifndef ENGAGE_VERSION_H
#define ENGAGE_VERSION_H

#include <stdint.h>
#include <string.h>

typedef enum { ENGAGE_UNKNOWN, ENGAGE_1_0_0, ENGAGE_2_0_0 } EngageVersion;

static inline EngageVersion engage_version_of(const uint8_t build_id[32]) {
    static const uint8_t launch[32] = {0xe7,0xe1,0x38,0x2d,0x5e,0xb9,0x31,0xb0,
                                       0xd4,0xbd,0xa8,0x94,0xb7,0x07,0xac,0x92};
    static const uint8_t update[32] = {0x8c,0x08,0xb9,0x71,0x9e,0x08,0x5f,0x91,
                                       0x84,0x7b,0x5e,0x0f,0x93,0x5d,0x94,0x88};
    if (memcmp(build_id, launch, sizeof launch) == 0) return ENGAGE_1_0_0;
    if (memcmp(build_id, update, sizeof update) == 0) return ENGAGE_2_0_0;
    return ENGAGE_UNKNOWN;
}

static inline const char *engage_version_name(EngageVersion version) {
    switch (version) {
        case ENGAGE_1_0_0: return "1.0.0";
        case ENGAGE_2_0_0: return "2.0.0";
        default: return "";
    }
}

EngageVersion engage_active_version(void);

#endif
