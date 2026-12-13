package app.mikeneko.desktop.vulkan

import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin
import org.lwjgl.sdl.SDLError.SDL_GetError
import org.lwjgl.sdl.SDLVulkan.SDL_Vulkan_CreateSurface
import org.lwjgl.sdl.SDLVulkan.SDL_Vulkan_GetInstanceExtensions
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryStack.stackPush
import org.lwjgl.vulkan.KHRSurface.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR
import org.lwjgl.vulkan.KHRSurface.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR
import org.lwjgl.vulkan.KHRSurface.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
import org.lwjgl.vulkan.KHRSurface.VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR
import org.lwjgl.vulkan.KHRSurface.VK_PRESENT_MODE_FIFO_KHR
import org.lwjgl.vulkan.KHRSurface.vkDestroySurfaceKHR
import org.lwjgl.vulkan.KHRSurface.vkGetPhysicalDeviceSurfaceCapabilitiesKHR
import org.lwjgl.vulkan.KHRSurface.vkGetPhysicalDeviceSurfaceFormatsKHR
import org.lwjgl.vulkan.KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR
import org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR
import org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR
import org.lwjgl.vulkan.KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME
import org.lwjgl.vulkan.KHRSwapchain.VK_SUBOPTIMAL_KHR
import org.lwjgl.vulkan.KHRSwapchain.vkAcquireNextImageKHR
import org.lwjgl.vulkan.KHRSwapchain.vkCreateSwapchainKHR
import org.lwjgl.vulkan.KHRSwapchain.vkDestroySwapchainKHR
import org.lwjgl.vulkan.KHRSwapchain.vkGetSwapchainImagesKHR
import org.lwjgl.vulkan.KHRSwapchain.vkQueuePresentKHR
import org.lwjgl.vulkan.VK
import org.lwjgl.vulkan.VK10.*
import org.lwjgl.vulkan.VK11.VK_API_VERSION_1_1
import org.lwjgl.vulkan.VkApplicationInfo
import org.lwjgl.vulkan.VkCommandBuffer
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo
import org.lwjgl.vulkan.VkCommandBufferBeginInfo
import org.lwjgl.vulkan.VkCommandPoolCreateInfo
import org.lwjgl.vulkan.VkDevice
import org.lwjgl.vulkan.VkDeviceCreateInfo
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo
import org.lwjgl.vulkan.VkFenceCreateInfo
import org.lwjgl.vulkan.VkImageMemoryBarrier
import org.lwjgl.vulkan.VkInstance
import org.lwjgl.vulkan.VkInstanceCreateInfo
import org.lwjgl.vulkan.VkPhysicalDevice
import org.lwjgl.vulkan.VkPhysicalDeviceProperties
import org.lwjgl.vulkan.VkPresentInfoKHR
import org.lwjgl.vulkan.VkQueue
import org.lwjgl.vulkan.VkQueueFamilyProperties
import org.lwjgl.vulkan.VkSemaphoreCreateInfo
import org.lwjgl.vulkan.VkSubmitInfo
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR
import org.lwjgl.vulkan.VkSurfaceFormatKHR
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR

/**
 * Le rendu de la fenêtre en Vulkan : Skia (celui que Compose utilise déjà) dessine directement dans les images de la
 * chaîne d'affichage de la fenêtre SDL. Une image par passage : on la demande ([frame]), Skia y dessine l'interface,
 * puis on la rend à l'écran au rythme de l'écran (FIFO : pas de déchirure, pas d'images en trop).
 *
 * Skiko n'expose pas la remise d'une image « prête à afficher » : après le dessin de Skia, une barrière à nous la
 * fait passer à PRESENT_SRC. Chaque image est enveloppée à neuf à chaque passage, déclarée UNDEFINED : l'interface
 * est redessinée en entier, l'ancien contenu ne sert pas.
 */
class VulkanRenderer(window: Long, private val transparent: Boolean) : AutoCloseable {
    private val instance: VkInstance
    private val surface: Long
    private val physical: VkPhysicalDevice
    private val device: VkDevice
    private val queue: VkQueue
    private val queueFamily: Int
    val context: DirectContext
    val gpuName: String
    private val commandPool: Long
    private val acquireFence: Long

    private var swapchain = VK_NULL_HANDLE
    private var images = LongArray(0)
    private var commands = emptyArray<VkCommandBuffer>()
    private var fences = LongArray(0)
    private var renderDone = LongArray(0)
    private var format = VK_FORMAT_B8G8R8A8_UNORM
    private var usage = 0
    var width = 0
        private set
    var height = 0
        private set
    /** La chaîne est à refaire (taille changée, ou l'écran l'a déclarée périmée). */
    var stale = true

    init {
        stackPush().use { s ->
            val extensions = SDL_Vulkan_GetInstanceExtensions() ?: error("Vulkan indisponible : ${SDL_GetError()}")
            val app = VkApplicationInfo.calloc(s).`sType$Default`()
                .pApplicationName(s.UTF8("MikeTune")).pEngineName(s.UTF8("Skia")).apiVersion(VK_API_VERSION_1_1)
            val info = VkInstanceCreateInfo.calloc(s).`sType$Default`().pApplicationInfo(app).ppEnabledExtensionNames(extensions)
            val handle = s.mallocPointer(1)
            vk(vkCreateInstance(info, null, handle), "vkCreateInstance")
            instance = VkInstance(handle[0], info)

            val surfaceHandle = s.mallocLong(1)
            check(SDL_Vulkan_CreateSurface(window, instance, null, surfaceHandle)) { "Surface Vulkan : ${SDL_GetError()}" }
            surface = surfaceHandle[0]

            val (gpu, family) = pickDevice(s)
            physical = gpu
            queueFamily = family
            val properties = VkPhysicalDeviceProperties.calloc(s)
            vkGetPhysicalDeviceProperties(physical, properties)
            gpuName = properties.deviceNameString()

            val queueInfo = VkDeviceQueueCreateInfo.calloc(1, s).`sType$Default`().queueFamilyIndex(family).pQueuePriorities(s.floats(1f))
            val deviceInfo = VkDeviceCreateInfo.calloc(s).`sType$Default`().pQueueCreateInfos(queueInfo)
                .ppEnabledExtensionNames(s.pointers(s.UTF8(VK_KHR_SWAPCHAIN_EXTENSION_NAME)))
            vk(vkCreateDevice(physical, deviceInfo, null, handle), "vkCreateDevice")
            device = VkDevice(handle[0], physical, deviceInfo, VK_API_VERSION_1_1)
            vkGetDeviceQueue(device, family, 0, handle)
            queue = VkQueue(handle[0], device)

            val pool = s.mallocLong(1)
            vk(vkCreateCommandPool(device, VkCommandPoolCreateInfo.calloc(s).`sType$Default`()
                .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(family), null, pool), "vkCreateCommandPool")
            commandPool = pool[0]
            vk(vkCreateFence(device, VkFenceCreateInfo.calloc(s).`sType$Default`(), null, pool), "vkCreateFence")
            acquireFence = pool[0]
        }
        context = DirectContext.makeVulkan(
            instance.address(), physical.address(), device.address(), queue.address(), queueFamily,
            VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr"),
            VK.getFunctionProvider().getFunctionAddress("vkGetDeviceProcAddr"),
            VK_API_VERSION_1_1,
        )
    }

    /** La carte graphique (la dédiée d'abord) et une famille de files qui dessine et affiche dans la fenêtre. */
    private fun pickDevice(s: MemoryStack): Pair<VkPhysicalDevice, Int> {
        val count = s.mallocInt(1)
        vkEnumeratePhysicalDevices(instance, count, null)
        val handles = s.mallocPointer(count[0])
        vkEnumeratePhysicalDevices(instance, count, handles)
        val candidates = (0 until count[0]).mapNotNull { index ->
            val gpu = VkPhysicalDevice(handles[index], instance)
            val families = s.mallocInt(1)
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, families, null)
            val list = VkQueueFamilyProperties.malloc(families[0], s)
            vkGetPhysicalDeviceQueueFamilyProperties(gpu, families, list)
            val supported = s.mallocInt(1)
            val family = (0 until families[0]).firstOrNull { f ->
                vkGetPhysicalDeviceSurfaceSupportKHR(gpu, f, surface, supported)
                list[f].queueFlags() and VK_QUEUE_GRAPHICS_BIT != 0 && supported[0] == VK_TRUE
            } ?: return@mapNotNull null
            val properties = VkPhysicalDeviceProperties.malloc(s)
            vkGetPhysicalDeviceProperties(gpu, properties)
            val rank = when (properties.deviceType()) {
                VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 0
                VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 1
                else -> 2
            }
            Triple(gpu, family, rank)
        }
        val best = candidates.minByOrNull { it.third } ?: error("Aucune carte graphique Vulkan n'affiche dans cette fenêtre")
        return best.first to best.second
    }

    /** (Re)fait la chaîne d'images à la taille de la fenêtre, en pixels. */
    fun resize(pixelWidth: Int, pixelHeight: Int) {
        vkDeviceWaitIdle(device)
        stackPush().use { s ->
            val caps = VkSurfaceCapabilitiesKHR.malloc(s)
            vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical, surface, caps)
            val current = caps.currentExtent()
            // Wayland laisse l'appli choisir (0xFFFFFFFF) : la taille de la fenêtre
            val (w, h) = if (current.width() != -1) current.width() to current.height()
            else pixelWidth.coerceIn(caps.minImageExtent().width(), caps.maxImageExtent().width()) to
                pixelHeight.coerceIn(caps.minImageExtent().height(), caps.maxImageExtent().height())
            if (w <= 0 || h <= 0) { width = 0; height = 0; return }

            val formatCount = s.mallocInt(1)
            vkGetPhysicalDeviceSurfaceFormatsKHR(physical, surface, formatCount, null)
            val formats = VkSurfaceFormatKHR.malloc(formatCount[0], s)
            vkGetPhysicalDeviceSurfaceFormatsKHR(physical, surface, formatCount, formats)
            val chosen = formats.firstOrNull { it.format() == VK_FORMAT_B8G8R8A8_UNORM && it.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR }
                ?: formats.firstOrNull { it.format() == VK_FORMAT_R8G8B8A8_UNORM && it.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR }
                ?: error("Pas de format 8 bits BGRA/RGBA pour la fenêtre")
            format = chosen.format()

            // Coins arrondis : l'alpha de l'image passe au compositeur (prémultiplié, comme Skia dessine)
            val alphas = caps.supportedCompositeAlpha()
            val alpha = when {
                transparent && alphas and VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR != 0 -> VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR
                alphas and VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR != 0 -> VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                else -> VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR
            }
            usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT or
                (caps.supportedUsageFlags() and (VK_IMAGE_USAGE_TRANSFER_SRC_BIT or VK_IMAGE_USAGE_TRANSFER_DST_BIT or VK_IMAGE_USAGE_SAMPLED_BIT))
            var imageCount = caps.minImageCount() + 1
            if (caps.maxImageCount() != 0) imageCount = imageCount.coerceAtMost(caps.maxImageCount())

            val info = VkSwapchainCreateInfoKHR.calloc(s).`sType$Default`()
                .surface(surface)
                .minImageCount(imageCount)
                .imageFormat(format)
                .imageColorSpace(chosen.colorSpace())
                .imageExtent { it.width(w).height(h) }
                .imageArrayLayers(1)
                .imageUsage(usage)
                .imageSharingMode(VK_SHARING_MODE_EXCLUSIVE)
                .preTransform(caps.currentTransform())
                .compositeAlpha(alpha)
                .presentMode(VK_PRESENT_MODE_FIFO_KHR)
                .clipped(true)
                .oldSwapchain(swapchain)
            val handle = s.mallocLong(1)
            vk(vkCreateSwapchainKHR(device, info, null, handle), "vkCreateSwapchainKHR")
            releaseImages()
            if (swapchain != VK_NULL_HANDLE) vkDestroySwapchainKHR(device, swapchain, null)
            swapchain = handle[0]
            width = w
            height = h

            val count = s.mallocInt(1)
            vkGetSwapchainImagesKHR(device, swapchain, count, null)
            val list = s.mallocLong(count[0])
            vkGetSwapchainImagesKHR(device, swapchain, count, list)
            images = LongArray(count[0]) { list[it] }

            val buffers = s.mallocPointer(images.size)
            vk(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(s).`sType$Default`()
                .commandPool(commandPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(images.size), buffers), "vkAllocateCommandBuffers")
            commands = Array(images.size) { VkCommandBuffer(buffers[it], device) }
            fences = LongArray(images.size) {
                vk(vkCreateFence(device, VkFenceCreateInfo.calloc(s).`sType$Default`().flags(VK_FENCE_CREATE_SIGNALED_BIT), null, handle), "vkCreateFence")
                handle[0]
            }
            renderDone = LongArray(images.size) {
                vk(vkCreateSemaphore(device, VkSemaphoreCreateInfo.calloc(s).`sType$Default`(), null, handle), "vkCreateSemaphore")
                handle[0]
            }
        }
        stale = false
    }

    private fun releaseImages() {
        if (commands.isNotEmpty()) {
            stackPush().use { s ->
                val list = s.mallocPointer(commands.size)
                commands.forEach { list.put(it) }
                list.flip()
                vkFreeCommandBuffers(device, commandPool, list)
            }
        }
        fences.forEach { vkDestroyFence(device, it, null) }
        renderDone.forEach { vkDestroySemaphore(device, it, null) }
        commands = emptyArray()
        fences = LongArray(0)
        renderDone = LongArray(0)
        images = LongArray(0)
    }

    /**
     * Une image : [draw] dessine sur le Canvas de Skia (déjà vidé), puis l'image part à l'écran. Attend que l'écran
     * en libère une (c'est ce qui cale la boucle sur sa fréquence). Faux si rien n'a été affiché (chaîne à refaire).
     */
    fun frame(capture: ((Surface) -> Unit)? = null, draw: (Canvas) -> Unit): Boolean {
        if (stale || width == 0 || height == 0) return false
        stackPush().use { s ->
            val index = s.mallocInt(1)
            vkResetFences(device, acquireFence)
            val acquired = vkAcquireNextImageKHR(device, swapchain, -1L, VK_NULL_HANDLE, acquireFence, index)
            if (acquired == VK_ERROR_OUT_OF_DATE_KHR) { stale = true; return false }
            if (acquired != VK_SUCCESS && acquired != VK_SUBOPTIMAL_KHR) vk(acquired, "vkAcquireNextImageKHR")
            vkWaitForFences(device, acquireFence, true, -1L)
            val i = index[0]
            vkWaitForFences(device, fences[i], true, -1L)
            vkResetFences(device, fences[i])

            val target = BackendRenderTarget.makeVulkan(width, height, images[i], VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_LAYOUT_UNDEFINED, format, usage, 1, 1)
            val skia = Surface.makeFromBackendRenderTarget(
                context, target, SurfaceOrigin.TOP_LEFT,
                if (format == VK_FORMAT_B8G8R8A8_UNORM) SurfaceColorFormat.BGRA_8888 else SurfaceColorFormat.RGBA_8888,
                ColorSpace.sRGB,
            ) ?: error("Skia refuse l'image de la fenêtre")
            skia.canvas.clear(0)
            draw(skia.canvas)
            capture?.invoke(skia)
            context.flushAndSubmit(skia, false)
            skia.close()
            target.close()

            // Après Skia (même file : la barrière attend ses écritures), l'image passe en état d'affichage
            val cmd = commands[i]
            vkResetCommandBuffer(cmd, 0)
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(s).`sType$Default`().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT))
            val barrier = VkImageMemoryBarrier.calloc(1, s).`sType$Default`()
                .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                .dstAccessMask(0)
                .oldLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .newLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(images[i])
                .subresourceRange { it.aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1) }
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, null, null, barrier)
            vkEndCommandBuffer(cmd)
            val submit = VkSubmitInfo.calloc(s).`sType$Default`()
                .pCommandBuffers(s.pointers(cmd))
                .pSignalSemaphores(s.longs(renderDone[i]))
            vk(vkQueueSubmit(queue, submit, fences[i]), "vkQueueSubmit")

            val present = VkPresentInfoKHR.calloc(s).`sType$Default`()
                .pWaitSemaphores(s.longs(renderDone[i]))
                .swapchainCount(1)
                .pSwapchains(s.longs(swapchain))
                .pImageIndices(s.ints(i))
            val presented = vkQueuePresentKHR(queue, present)
            if (presented == VK_ERROR_OUT_OF_DATE_KHR || presented == VK_SUBOPTIMAL_KHR || acquired == VK_SUBOPTIMAL_KHR) stale = true
            else if (presented != VK_SUCCESS) vk(presented, "vkQueuePresentKHR")
        }
        return true
    }

    override fun close() {
        vkDeviceWaitIdle(device)
        context.abandon()
        context.close()
        releaseImages()
        if (swapchain != VK_NULL_HANDLE) vkDestroySwapchainKHR(device, swapchain, null)
        vkDestroyFence(device, acquireFence, null)
        vkDestroyCommandPool(device, commandPool, null)
        vkDestroyDevice(device, null)
        vkDestroySurfaceKHR(instance, surface, null)
        vkDestroyInstance(instance, null)
    }

    private fun vk(result: Int, what: String) {
        check(result == VK_SUCCESS) { "$what : erreur Vulkan $result" }
    }
}
