/* The original Engage loader supports both lazy and immediate ELF binding.
 * MuMu libnb occasionally enters the lazy resolver with a GOT slot from a
 * different module. Select the loader's existing immediate-binding argument
 * before its unmodified relocation pass, while this private mapping is RW. */
#include <stdint.h>
#include <string.h>
#include "guest.h"
#include "debug_log.h"
#include "sha256.h"
#include <sys/system_properties.h>

static int known_text(const unsigned char *text, size_t size) {
    static const unsigned char expected[32] = {
        0x9a,0x9a,0xc8,0xcf,0x6b,0xeb,0x54,0x05,0x7e,0xf4,0x71,0xf3,0xa0,0xd7,0x55,0x2b,
        0xd2,0x04,0xe4,0x04,0x91,0x4e,0x6d,0x9c,0x53,0xcf,0xe0,0xea,0xb7,0x7e,0x8b,0x56
    };
    unsigned char actual[32];
    sha256(text, size, actual);
    return memcmp(actual, expected, sizeof actual) == 0;
}

void engage_configure_rtld(const NsoModule *m) {
    static const unsigned char id[32] = {
        0xe7,0x9a,0xb9,0xaf,0x2a,0xb0,0x51,0x74,0x96,0xb6,
        0xc5,0x63,0x0b,0x5c,0x7a,0x69,0x76,0x98,0x06,0xd4
    };
    if (strcmp(m->name, "rtld") != 0) return;
    char abi[PROP_VALUE_MAX] = {0}, bridge[PROP_VALUE_MAX] = {0};
    __system_property_get("ro.product.cpu.abi", abi);
    __system_property_get("ro.dalvik.vm.native.bridge", bridge);
    if (strcmp(abi, "x86_64") != 0 || strcmp(bridge, "libnb.so") != 0) return;
    unsigned char *text = (unsigned char *)(uintptr_t)m->base;
    if (m->text_off || m->text_size != 0x1710 || m->image_size < m->text_size ||
        memcmp(m->build_id, id, sizeof id) || !known_text(text, m->text_size)) {
        som_log("rtld: unrecognized image on libnb; keeping original binding mode");
        return;
    }
    /* rtld+0x758: relocate(module, lazy). x0 already contains this module.
     * mov w1,#0 requests its eager symbol lookup and JUMP_SLOT relocation. */
    uint32_t eager = UINT32_C(0x52800001);
    memcpy(text + 0x75c, &eager, sizeof eager);
    som_log("rtld: using original eager JUMP_SLOT relocation on x86_64 libnb (verified text SHA-256)");
}
