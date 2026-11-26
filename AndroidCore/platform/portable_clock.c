#include "portable_clock.h"
#include "debug_log.h"
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <time.h>

static pthread_once_t clock_once = PTHREAD_ONCE_INIT;
static int translated;

static void detect_clock(void) {
    char abi[PROP_VALUE_MAX] = {0}, bridge[PROP_VALUE_MAX] = {0};
    __system_property_get("ro.product.cpu.abi", abi);
    __system_property_get("ro.dalvik.vm.native.bridge", bridge);
    translated = (!strcmp(abi, "x86_64") || !strcmp(abi, "x86")) &&
                 !strcmp(bridge, "libndk_translation.so");
    if (translated) som_log("ticks: Google x86 ARM translation uses CLOCK_MONOTONIC at 19.2 MHz");
}

int engage_clock_translated(void) {
    pthread_once(&clock_once, detect_clock);
    return translated;
}

uint64_t engage_counter_frequency(void) {
    if (engage_clock_translated()) return UINT64_C(19200000);
    uint64_t value;
    __asm__ volatile("mrs %0, cntfrq_el0" : "=r"(value));
    return value;
}

uint64_t engage_counter_read(void) {
    if (engage_clock_translated()) {
        struct timespec ts;
        if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
            som_log("ticks: CLOCK_MONOTONIC unavailable");
            abort();
        }
        return (uint64_t)ts.tv_sec * UINT64_C(19200000)
             + (uint64_t)ts.tv_nsec * 12 / 625;
    }
    uint64_t value;
    __asm__ volatile("isb; mrs %0, cntvct_el0" : "=r"(value));
    return value;
}
