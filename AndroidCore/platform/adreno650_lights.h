#pragma once
#include "sha256.h"

typedef struct {
    size_t offset, remove;
    const uint32_t *data;
    size_t count;
} EngageLightEdit;

typedef enum {
    ENGAGE_HAS_LIGHTS, ENGAGE_ALL_DRAWS
} EngageLightSelection;

typedef struct EngageLightPatch {
    const char *key, *variant;
    size_t source_bytes, map_bytes;
    EngageLightSelection selection;
    size_t num_edits;
    uint8_t source_sha[32], map_sha[32];
    const EngageLightEdit *edits;
} EngageLightPatch;

#include "adreno650_lights_delta.h"

static const EngageLightPatch *engage_lights_lookup(const char *key) {
    for (size_t i = 0; i < sizeof engage_light_patches / sizeof engage_light_patches[0]; ++i) {
        const EngageLightPatch *p = &engage_light_patches[i];
        if (!strcmp(key, p->key) || !strcmp(key, p->variant)) return p;
    }
    return NULL;
}

/* Verify the unmodified translation before the renderer patches descriptor sets.
 * Loose overrides, precision modes and future translations retain their original
 * shader unless both the instructions and resource map match the tested input. */
static int engage_lights_verified(const EngageLightPatch *p, const void *spv, size_t n,
                                  const void *map, size_t map_len) {
    extern char g_gpu_driver_name[128];
    if (!spv || !map || n != p->source_bytes || map_len != p->map_bytes || g_gpu_driver_name[0]) return 0;
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(g_vkr.phys, &props);
    if (props.vendorID != 0x5143 || props.driverVersion != 0x801f6000u ||
        strcmp(props.deviceName, "Adreno (TM) 650")) return 0;
    uint8_t digest[32];
    sha256(spv, n, digest);
    if (memcmp(digest, p->source_sha, sizeof digest)) return 0;
    sha256(map, map_len, digest);
    return !memcmp(digest, p->map_sha, sizeof digest);
}

/* All instruction boundaries belong to the exact module checked above. */
static char *engage_lights_apply(const EngageLightPatch *p, const void *spv, size_t *n) {
    const uint32_t *src = spv;
    const size_t words = *n / sizeof(*src);
    size_t out_words = words;
    for (size_t k = 0; k < p->num_edits; ++k)
        out_words = out_words - p->edits[k].remove + p->edits[k].count;
    uint32_t *out = malloc(out_words * sizeof(*out));
    if (!out) return NULL;
    size_t at = 0, used = 0;
    for (size_t k = 0; k < p->num_edits; k++) {
        const EngageLightEdit *edit = &p->edits[k];
        size_t count = edit->offset - at;
        memcpy(out + used, src + at, count * sizeof(*out));
        used += count;
        memcpy(out + used, edit->data, edit->count * sizeof(*out));
        used += edit->count;
        at = edit->offset + edit->remove;
    }
    memcpy(out + used, src + at, (words - at) * sizeof(*out));
    /* Match the header of the module validated and tested on the phone. */
    out[2] = 0x00070000;
    *n = out_words * sizeof(*out);
    return (char *)out;
}

static int engage_read_light_count(const p_bind_buf *range, unsigned offset, float *value) {
    if (!range->addr || range->size < offset + sizeof(*value) || nvn_gpu_only(range->addr) ||
        !nvn_pool_find(range->addr, offset + sizeof(*value))) return 0;
    memcpy(value, (const void *)(uintptr_t)(range->addr + offset), sizeof(*value));
    return 1;
}

static Shader *engage_pick_lights(Shader *s, const p_bind_buf *scene, const p_bind_buf *object) {
    if (!s || !s->light_patch) return s;
    if (s->light_patch->selection == ENGAGE_HAS_LIGHTS) {
        float scene_count, object_count;
        if (!engage_read_light_count(scene, 48, &scene_count) ||
            !engage_read_light_count(object, 164, &object_count)) return s;
        if (!(scene_count >= 1.0f && object_count >= 1.0f)) return s;
    }
    if (!s->light_variant) s->light_variant = shader_load1(s->light_patch->variant, 1);
    return s->light_variant ? s->light_variant : s;
}
