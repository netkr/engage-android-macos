"""Adapt the pinned Somniel renderer to Vulkan 1.1–1.3 during APK builds."""

from hashlib import sha256


_VERSION = """    const uint32_t loader_api = volkGetInstanceVersion();
    if (loader_api < VK_API_VERSION_1_1) {
        som_log("Vulkan: the renderer requires at least 1.1");
        return false;
    }
    app.apiVersion = loader_api < VK_API_VERSION_1_3 ? loader_api : VK_API_VERSION_1_3;"""


_FEATURES = """    if (props.apiVersion < VK_API_VERSION_1_1) {
        som_log("Vulkan: the selected GPU does not support 1.1");
        return false;
    }
    const bool core13 = app.apiVersion >= VK_API_VERSION_1_3 && props.apiVersion >= VK_API_VERSION_1_3;
    VkPhysicalDeviceFeatures2 query = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    VkPhysicalDeviceVulkan13Features core_support = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
    VkPhysicalDevicePipelineCreationCacheControlFeaturesEXT pccf = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PIPELINE_CREATION_CACHE_CONTROL_FEATURES_EXT};
    VkPhysicalDeviceShaderDemoteToHelperInvocationFeaturesEXT demf = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_DEMOTE_TO_HELPER_INVOCATION_FEATURES_EXT};
    VkPhysicalDeviceDepthClipControlFeaturesEXT dccf = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_CLIP_CONTROL_FEATURES_EXT};
    if (core13) {
        query.pNext = &core_support;
    } else {
        if (has_pcc) { pccf.pNext = query.pNext; query.pNext = &pccf; }
        if (has_dem) { demf.pNext = query.pNext; query.pNext = &demf; }
    }
    if (has_dcc) { dccf.pNext = query.pNext; query.pNext = &dccf; }
    vkGetPhysicalDeviceFeatures2(g->phys, &query);
    has_dem = core13 ? core_support.shaderDemoteToHelperInvocation : has_dem && demf.shaderDemoteToHelperInvocation;
    has_pcc = core13 ? core_support.pipelineCreationCacheControl : has_pcc && pccf.pipelineCreationCacheControl;
    has_dcc = has_dcc && dccf.depthClipControl;

    /* Device creation enables only the features used by this renderer. */
    VkPhysicalDeviceVulkan13Features core_request = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
    VkPhysicalDevicePipelineCreationCacheControlFeaturesEXT pcc_request = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PIPELINE_CREATION_CACHE_CONTROL_FEATURES_EXT, NULL, VK_TRUE};
    VkPhysicalDeviceShaderDemoteToHelperInvocationFeaturesEXT dem_request = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_DEMOTE_TO_HELPER_INVOCATION_FEATURES_EXT, NULL, VK_TRUE};
    VkPhysicalDeviceDepthClipControlFeaturesEXT dcc_request = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DEPTH_CLIP_CONTROL_FEATURES_EXT, NULL, VK_TRUE};
    const char *dev_exts[4] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    uint32_t n_exts = 1;
    void *optional = NULL;
    if (core13) {
        core_request.shaderDemoteToHelperInvocation = has_dem;
        core_request.pipelineCreationCacheControl = has_pcc;
        optional = &core_request;
    } else {
        if (has_pcc) {
            dev_exts[n_exts++] = VK_EXT_PIPELINE_CREATION_CACHE_CONTROL_EXTENSION_NAME;
            pcc_request.pNext = optional; optional = &pcc_request;
        }
        if (has_dem) {
            dev_exts[n_exts++] = VK_EXT_SHADER_DEMOTE_TO_HELPER_INVOCATION_EXTENSION_NAME;
            dem_request.pNext = optional; optional = &dem_request;
        }
    }
    if (has_dcc) {
        dev_exts[n_exts++] = VK_EXT_DEPTH_CLIP_CONTROL_EXTENSION_NAME;
        dcc_request.pNext = optional; optional = &dcc_request;
    }
    som_log("Vulkan device: feature path %s (instance %u.%u); shader demote to helper invocation %s",
            core13 ? "core 1.3" : "extensions", VK_VERSION_MAJOR(app.apiVersion),
            VK_VERSION_MINOR(app.apiVersion), has_dem ? "on" : "unsupported");
"""


def _replace_once(text: str, original: str, replacement: str) -> str:
    if text.count(original) != 1:
        raise ValueError(f"Unsupported Somniel main.c near {original.splitlines()[0].strip()}")
    return text.replace(original, replacement, 1)


def prepare_main(text: str) -> str:
    """Replace only the known device feature setup. Reject unfamiliar source."""
    text = text.replace("\r\n", "\n")
    text = _replace_once(text, "    app.apiVersion = VK_API_VERSION_1_1;", _VERSION)
    start = "    VkPhysicalDevicePipelineCreationCacheControlFeaturesEXT pccf ="
    end = "    VkPhysicalDeviceFeatures pf;"
    if text.count(start) != 1 or text.count(end) != 1:
        raise ValueError("Unsupported Somniel main.c Vulkan feature block")
    begin = text.index(start)
    finish = text.index(end)
    original = text[begin:finish]
    expected = "dbb9a9c0865879317c291e525700818bdac67a6455372ec187b9c784a1398dc6"
    if sha256(original.encode()).hexdigest() != expected:
        raise ValueError("Somniel main.c Vulkan feature block changed; review before replacing")
    text = text[:begin] + _FEATURES + text[finish:]
    old_chain = ("    sdp.pNext = has_dcc ? (void *)&dccf : has_pcc ? (void *)&pccf : NULL;\n"
                 "    if (has_dem) demf.pNext = sdp.pNext, sdp.pNext = &demf;")
    return _replace_once(text, old_chain, "    sdp.pNext = optional;")
