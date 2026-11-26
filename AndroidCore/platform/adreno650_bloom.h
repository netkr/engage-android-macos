/* Keep each cached entry's resource bindings. The menu blur and bloom use
 * different inputs and kernels, even though both fail on this system driver. */
static char *engage_cached_bloom(const char *key, int stage, uint8_t *original, size_t *size) {
    extern char g_gpu_driver_name[128];
    if (stage != 1 || g_gpu_driver_name[0])
        return (char *)original;

    const uint32_t *words;
    size_t bytes;
    if (strcmp(key, "1c1931b9fe634334") == 0) {
        words = engage_adreno650_bloom_spv;
        bytes = sizeof engage_adreno650_bloom_spv;
    } else if (strcmp(key, "6c83421497e64b2f") == 0 || strcmp(key, "6c83421497e64b2f_9cc4865d7cc5499e") == 0) {
        words = engage_adreno650_blur_x_spv;
        bytes = sizeof engage_adreno650_blur_x_spv;
    } else if (strcmp(key, "5de39a1d87e2a4df") == 0 || strcmp(key, "5de39a1d87e2a4df_9a29522000f3ef4e") == 0) {
        words = engage_adreno650_blur_y_spv;
        bytes = sizeof engage_adreno650_blur_y_spv;
    } else {
        return (char *)original;
    }
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(g_vkr.phys, &props);
    if (props.vendorID != 0x5143 || props.driverVersion != 0x801f6000u ||
        strcmp(props.deviceName, "Adreno (TM) 650") != 0)
        return (char *)original;

    /* The renderer patches descriptor sets in-place after loading. */
    uint8_t *code = realloc(original, bytes);
    if (!code) return (char *)original;
    memcpy(code, words, bytes);
    *size = bytes;
    som_log("vkr: selected Adreno 650 system-driver post-process shader %s", key);
    return (char *)code;
}
