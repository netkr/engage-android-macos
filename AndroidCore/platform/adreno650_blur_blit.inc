/* The stock Xiaomi 12X driver produces NaNs in the repeated horizontal and
 * vertical blur of a captured menu background. Filter each axis through a
 * smaller GPU image. The game's subsequent HDR composite still sets the color. */
typedef struct {
    VkImage image;
    VkDeviceMemory memory;
} EngageBlurScratch;

static EngageBlurScratch engage_blur_scratch[NFRAME];

/* vkr_submit_begin has waited for the reusable frame context's previous fence.
 * No other context ever references this image. All blur draws in one submit
 * share it, and normal gameplay leaves both slots empty. */
static void engage_blur_retire(void) {
    EngageBlurScratch *slot = &engage_blur_scratch[fr_cur];
    if (slot->image) {
        vkDestroyImage(g_vkr.dev, slot->image, NULL);
        vkFreeMemory(g_vkr.dev, slot->memory, NULL);
        *slot = (EngageBlurScratch){0};
    }
}

static int engage_blur_supported(void) {
    static int supported = -1;
    if (supported >= 0) return supported;
    extern char g_gpu_driver_name[128];
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(g_vkr.phys, &props);
    if (g_gpu_driver_name[0] || props.vendorID != 0x5143 || props.driverVersion != 0x801f6000u ||
        strcmp(props.deviceName, "Adreno (TM) 650")) return supported = 0;
    VkFormatProperties format;
    vkGetPhysicalDeviceFormatProperties(g_vkr.phys, VK_FORMAT_B10G11R11_UFLOAT_PACK32, &format);
    VkFormatFeatureFlags required = VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK_FORMAT_FEATURE_BLIT_DST_BIT |
                                    VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
    return supported = (format.optimalTilingFeatures & required) == required;
}

/* Called outside a render pass. Publish the new image only after binding succeeds.
 * A failed allocation leaves the existing shader path available for the draw. */
static VkImage engage_blur_intermediate(void) {
    EngageBlurScratch *slot = &engage_blur_scratch[fr_cur];
    if (slot->image) return slot->image;
    VkImageCreateInfo ci = {VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ci.imageType = VK_IMAGE_TYPE_2D;
    ci.format = VK_FORMAT_B10G11R11_UFLOAT_PACK32;
    ci.extent = (VkExtent3D){960, 540, 1};
    ci.mipLevels = ci.arrayLayers = 1;
    ci.samples = VK_SAMPLE_COUNT_1_BIT;
    ci.usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    VkImage image;
    if (vkCreateImage(g_vkr.dev, &ci, NULL, &image) != VK_SUCCESS) return VK_NULL_HANDLE;
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(g_vkr.dev, image, &req);
    uint32_t type = find_mem(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (type == UINT32_MAX) type = find_mem(req.memoryTypeBits, 0);
    VkMemoryAllocateInfo ai = {VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, NULL, req.size, type};
    VkDeviceMemory memory = VK_NULL_HANDLE;
    if (type == UINT32_MAX || vkAllocateMemory(g_vkr.dev, &ai, NULL, &memory) != VK_SUCCESS ||
        vkBindImageMemory(g_vkr.dev, image, memory, 0) != VK_SUCCESS) {
        vkDestroyImage(g_vkr.dev, image, NULL);
        if (memory) vkFreeMemory(g_vkr.dev, memory, NULL);
        return VK_NULL_HANDLE;
    }
    VkImageMemoryBarrier b = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    b.image = image;
    b.subresourceRange = (VkImageSubresourceRange){VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(R.cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                         0, 0, NULL, 0, NULL, 1, &b);
    *slot = (EngageBlurScratch){image, memory};
    return image;
}

static void engage_blur_blit(VkImage src, int32_t sw, int32_t sh, VkImage dst, int32_t dw, int32_t dh) {
    VkImageSubresourceLayers plane = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    VkImageBlit region = {plane, {{0, 0, 0}, {sw, sh, 1}}, plane, {{0, 0, 0}, {dw, dh, 1}}};
    vkCmdBlitImage(R.cb, src, VK_IMAGE_LAYOUT_GENERAL, dst, VK_IMAGE_LAYOUT_GENERAL, 1, &region, VK_FILTER_LINEAR);
    barrier_all(R.cb);
}

static int engage_blur_transfer(const char *key, int count) {
    if ((count != 3 && count != 4 && count != 6) || R.n_color != 1 || !R.color[0] ||
        R.color_level[0] || R.color_layer[0]) return 0;
    int horizontal = !strncmp(key, "6c83421497e64b2f", 16);
    if ((!horizontal && strncmp(key, "5de39a1d87e2a4df", 16)) || !engage_blur_supported()) return 0;
    Img *dst = R.color[0];
    uint64_t handle = R.texh[1][0];
    const tex_t *tex = handle ? tex_by_id[handle & 0xfffff] : NULL;
    Img *src = tex ? img_get(tex) : NULL;
    if (!src || !src->inited || !src->is_rt || src == dst || src->fmt != VK_FORMAT_B10G11R11_UFLOAT_PACK32 ||
        dst->fmt != src->fmt || dst->w != src->w || dst->h != src->h || src->depth != 1 || dst->depth != 1 ||
        src->layers != 1 || dst->layers != 1 || src->levels != 1 || src->w < 160 || src->w > 960 ||
        src->h < 80 || src->h > 540) return 0;

    end_pass();
    VkImage scratch = engage_blur_intermediate();
    if (!scratch) return 0;
    img_init(dst);
    dst->is_rt = 1;
    barrier_all(R.cb);
    int32_t w = (int32_t)dst->w, h = (int32_t)dst->h;
    int32_t small_w = horizontal ? (w + 3) / 4 : w;
    int32_t small_h = horizontal ? h : (h + 3) / 4;
    engage_blur_blit(src->image, w, h, scratch, small_w, small_h);
    engage_blur_blit(scratch, small_w, small_h, dst->image, w, h);
    static int logged;
    if (!logged) {
        logged = 1;
        som_log("vkr: selected Adreno 650 Vulkan transfer blur for the menu background");
    }
    return 1;
}
