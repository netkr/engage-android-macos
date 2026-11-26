#pragma once
#include "nvn_tex.h"
#include "portable_clock.h"
#include "astc_decode.h"
#include "host.h"
#include "debug_log.h"
#include <pthread.h>
#include <sys/system_properties.h>

/* The beginning of each software renderer upload ring is available for striped updates
 * even after the ordinary upload allocations in that submit exhaust the rest of it. */
#define ENGAGE_TEXTURE_STRIPE (1u << 20)
static pthread_once_t engage_texture_once = PTHREAD_ONCE_INIT;
static int engage_astc_on;

static void engage_detect_astc(void) {
    VkPhysicalDeviceProperties p;
    vkGetPhysicalDeviceProperties(g_vkr.phys, &p);
    char boot[PROP_VALUE_MAX] = {0}, kernel[PROP_VALUE_MAX] = {0};
    __system_property_get("ro.boot.qemu", boot);
    __system_property_get("ro.kernel.qemu", kernel);
    int translated_avd = engage_clock_translated() && (!strcmp(boot, "1") || !strcmp(kernel, "1"));
    engage_astc_on = translated_avd && (p.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU ||
        strstr(p.deviceName,"llvmpipe") || strstr(p.deviceName,"SwiftShader") || strstr(p.deviceName,"lavapipe"));
    if (engage_astc_on) som_log("vkr: software Vulkan uses RGBA8 uploads for sampled ASTC textures");
}

static int engage_software_astc(void) {
    if (g_vkr.phys) pthread_once(&engage_texture_once, engage_detect_astc);
    return engage_astc_on;
}

static int engage_astc_srgb(VkFormat f) { return (f - VK_FORMAT_ASTC_4x4_UNORM_BLOCK) & 1; }

static int engage_decode_texture(const nvn_texdesc *d, VkFormat f, uint32_t w, uint32_t h,
                                 uint32_t layers, uint32_t levels) {
    if (f < VK_FORMAT_ASTC_4x4_UNORM_BLOCK || f > VK_FORMAT_ASTC_12x12_SRGB_BLOCK ||
        !engage_software_astc() || !w || !h || w > 16384 || h > 16384 ||
        d->samples > 1 || (d->flags & (NVN_TEXTURE_FLAGS_DISPLAY | NVN_TEXTURE_FLAGS_VIDEO_DECODE |
        NVN_TEXTURE_FLAGS_IMAGE | NVN_TEXTURE_FLAGS_COMPRESSIBLE | NVN_TEXTURE_FLAGS_SPARSE |
        NVN_TEXTURE_FLAGS_LINEAR_RENDER_TARGET))) return 0;
    switch (d->target) {
        case NVN_TEXTURE_TARGET_2D:
        case NVN_TEXTURE_TARGET_2D_ARRAY:
        case NVN_TEXTURE_TARGET_CUBEMAP:
        case NVN_TEXTURE_TARGET_CUBEMAP_ARRAY: break;
        default: return 0;
    }
    /* Large expanded arrays on a memory-constrained AVD keep their native backing. */
    uint64_t pixels = 0;
    if (levels > 32 || layers > 2048) return 0;
    for (unsigned l = 0; l < levels; l++) {
        pixels += (uint64_t)w * h;
        if (w == 1 && h == 1) break;
        w = w > 1 ? w / 2 : 1;
        h = h > 1 ? h / 2 : 1;
    }
    return pixels * layers * 4 <= (128ull << 20);
}
