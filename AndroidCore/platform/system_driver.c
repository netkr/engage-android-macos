// This offline build uses the Vulkan driver exposed by the Android system.
#include <dlfcn.h>
#include <vulkan/vulkan.h>
#include "debug_socket.h"
SomStats g_som_stats;
char g_gpu_driver_name[128];
PFN_vkGetInstanceProcAddr gpu_driver_open(void) {
    static void *library;
    if (!library) library = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    return library ? (PFN_vkGetInstanceProcAddr)dlsym(library, "vkGetInstanceProcAddr") : 0;
}
