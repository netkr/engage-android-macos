#include <assert.h>
#include <string.h>
#include "engage_version.h"

int main(void) {
    uint8_t launch[32] = {0xe7,0xe1,0x38,0x2d,0x5e,0xb9,0x31,0xb0,
                          0xd4,0xbd,0xa8,0x94,0xb7,0x07,0xac,0x92};
    uint8_t update[32] = {0x8c,0x08,0xb9,0x71,0x9e,0x08,0x5f,0x91,
                          0x84,0x7b,0x5e,0x0f,0x93,0x5d,0x94,0x88};
    assert(engage_version_of(launch) == ENGAGE_1_0_0);
    assert(strcmp(engage_version_name(engage_version_of(launch)), "1.0.0") == 0);
    assert(engage_version_of(update) == ENGAGE_2_0_0);
    assert(strcmp(engage_version_name(engage_version_of(update)), "2.0.0") == 0);
    launch[31] = update[31] = 1;
    assert(engage_version_of(launch) == ENGAGE_UNKNOWN);
    assert(engage_version_of(update) == ENGAGE_UNKNOWN);
    return 0;
}
