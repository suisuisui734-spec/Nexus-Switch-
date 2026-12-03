#include <jni.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>
#include <cstdint>
#include <cstring>
#include <vector>
#include <string>

namespace nexus::gpu {

struct VulkanCapabilities {
    std::string deviceName;
    uint32_t vendorId = 0;
    uint32_t apiVersion = 0;
    bool isMali = false;
    bool isAdreno = false;
    bool supportsPipelineCreationCacheControl = false;
};

// Probes VkPhysicalDevice properties to select Mali/Adreno pipeline cache & descriptor workarounds.
inline VulkanCapabilities ProbePhysicalDevice(VkPhysicalDevice physDevice) {
    VulkanCapabilities caps{};
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(physDevice, &props);

    caps.deviceName = props.deviceName;
    caps.vendorId = props.vendorID;
    caps.apiVersion = props.apiVersion;
    caps.isMali = (props.vendorID == 0x13B5);   // ARM Ltd. (Mali)
    caps.isAdreno = (props.vendorID == 0x5143); // Qualcomm (Adreno)
    caps.supportsPipelineCreationCacheControl = (props.apiVersion >= VK_API_VERSION_1_3);
    return caps;
}

// Creates a disk-restorable VkPipelineCache to mitigate Mali/Adreno shader hitching.
inline VkPipelineCache CreatePipelineCache(VkDevice device, const std::vector<uint8_t>& blob) {
    VkPipelineCacheCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO;
    info.initialDataSize = blob.size();
    info.pInitialData = blob.empty() ? nullptr : blob.data();

    VkPipelineCache cache = VK_NULL_HANDLE;
    if (vkCreatePipelineCache(device, &info, nullptr, &cache) != VK_SUCCESS) {
        return VK_NULL_HANDLE;
    }
    return cache;
}

} // namespace nexus::gpu
