package com.radiance.client.opengl_ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.radiance.client.constant.VulkanConstants;
import com.radiance.client.proxy.vulkan.TextureProxy;
import com.radiance.client.texture.TextureTracker;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RadiatorLight: keeps the Vulkan copy of OpenGL textures in step with OpenGL, for the OpenGL UI backend.
 *
 * <ul>
 *     <li>Textures created before the native renderer is ready (possible since GL capabilities can be created
 *     during window creation for ImmediatelyFast) are remembered and fully resynchronised once it is ready:
 *     storage, every mip level read back from OpenGL, filter and wrap mode.</li>
 *     <li>Filter/wrap changes on a texture Vulkan does not know (raw GL textures from other mods) are skipped
 *     instead of reaching the native side, which aborts with "uninitialized texture".</li>
 *     <li>Uploads whose pixel format differs from the texture format are converted with OpenGL's rules
 *     (missing channels: G = B = 0, A = 1; extra channels dropped), so a 1-channel LUMINANCE glyph page
 *     is never read as RGBA.</li>
 * </ul>
 *
 * <p>Debug log, off by default: {@code -Dradiatorlight.debug.textures=true} logs, for every synchronised texture,
 * its format, size and each upload (full or partial; partial uploads are summarised after the first few).</p>
 */
public final class OpenGLUiTextureSync {
    public static final boolean DEBUG = Boolean.getBoolean("radiatorlight.debug.textures");
    private static final Logger LOGGER = LoggerFactory.getLogger("RadiatorLight/TextureSync");
    private static final int PARTIAL_LOG_FIRST = 6;
    private static final int PARTIAL_LOG_EVERY = 500;

    private static volatile boolean nativeReady;

    /** True while NativeImage._upload runs, so its own glTexSubImage2D is not mirrored twice. */
    public static final ThreadLocal<Boolean> UPLOAD_IN_PROGRESS = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<Integer, int[]> uploadsReceived = new java.util.concurrent.ConcurrentHashMap<>();
    private static long lastZeroUploadDump = System.nanoTime();

    private record Deferred(NativeImage.InternalGlFormat format, int mipLevels, int width, int height) {
    }

    private static final Map<Integer, Deferred> deferred = new LinkedHashMap<>();
    private static final Map<Integer, int[]> partialUploadCounts = new java.util.HashMap<>();

    private OpenGLUiTextureSync() {
    }

    public static boolean nativeReady() {
        return nativeReady;
    }

    // ---------------------------------------------------------------------------------------------------- storage

    /**
     * Callers whose textures are only ever drawn by the OpenGL UI (never sampled by the Vulkan world): no Vulkan copy
     * is made. Diorama's GPU map tiles are 512x512 with 6 mip levels, created and destroyed continuously while the
     * map moves; mirroring them cost a native allocation each and, through TextureUtil.releaseTextureId, they were
     * never released. Extra packages: {@code -Dradiatorlight.uiOnlyTexturePackages=a.b.,c.d.}
     */
    private static final java.util.List<String> UI_ONLY_CALLERS = uiOnlyCallers();

    private static java.util.List<String> uiOnlyCallers() {
        java.util.List<String> list = new java.util.ArrayList<>(java.util.List.of("dev.diorama.render.gpu."));
        for (String s : System.getProperty("radiatorlight.uiOnlyTexturePackages", "").split(",")) {
            if (!s.isBlank()) list.add(s.trim());
        }
        return java.util.List.copyOf(list);
    }

    private static String uiOnlyCaller() {
        return StackWalker.getInstance().walk(frames -> frames.limit(12)
            .map(StackWalker.StackFrame::getClassName)
            .filter(c -> UI_ONLY_CALLERS.stream().anyMatch(c::startsWith))
            .findFirst().orElse(null));
    }

    public static synchronized void prepareImage(NativeImage.InternalGlFormat format, int id, int mipLevels, int width,
        int height) {
        partialUploadCounts.remove(id);
        String uiOnly = uiOnlyCaller();
        if (uiOnly != null) {
            deferred.remove(id);
            if (TextureTracker.GLID2Texture.containsKey(id)) {
                TextureProxy.releaseTexture(id); // OpenGL reused the id of a texture Vulkan knew
            }
            if (DEBUG) {
                LOGGER.info("texture {} prepare {} {}x{} mips={} UI-ONLY (created by {}), no Vulkan copy", id, format,
                    width, height, mipLevels, uiOnly);
            }
            return;
        }
        if (!nativeReady) {
            deferred.put(id, new Deferred(format, mipLevels, width, height));
            if (DEBUG) {
                LOGGER.info("texture {} prepare {} {}x{} mips={} DEFERRED (native renderer not ready yet)", id, format,
                    width, height, mipLevels);
            }
            return;
        }
        deferred.remove(id);
        uploadsReceived.put(id, new int[1]);
        TextureProxy.prepareImage(format, id, mipLevels, width, height);
        if (DEBUG) {
            LOGGER.info("texture {} prepare {} -> {} {}x{} mips={}", id, format, vkFormat(format), width, height,
                mipLevels);
        }
    }

    public static synchronized void release(int id) {
        deferred.remove(id);
        uploadsReceived.remove(id);
        partialUploadCounts.remove(id);
        if (TextureTracker.GLID2Texture.containsKey(id)) {
            TextureProxy.releaseTexture(id);
        }
    }

    /** @return true when Vulkan holds a copy of this texture, so filter/wrap/content changes may be forwarded. */
    public static boolean tracked(int id) {
        return nativeReady && TextureTracker.GLID2Texture.containsKey(id);
    }

    public static void setFilter(int id, int samplingMode, int mipmapMode) {
        if (tracked(id)) {
            TextureProxy.setFilter(id, samplingMode, mipmapMode);
        } else if (DEBUG) {
            LOGGER.info("texture {} setFilter skipped (not known to Vulkan{})", id, nativeReady ? "" : " yet");
        }
    }

    public static void setClamp(int id, int addressMode) {
        if (tracked(id)) {
            TextureProxy.setClamp(id, addressMode);
        }
    }

    // ---------------------------------------------------------------------------------------------------- uploads

    /**
     * Converts a region to the texture's channel count when they differ.
     *
     * @return null when no conversion is needed, otherwise a buffer to free after the upload was submitted, holding
     *     exactly {@code regionWidth x regionHeight} pixels (row length = regionWidth, no skip).
     */
    public static ByteBuffer convertIfNeeded(long pixels, int imageWidth, int sourceChannels, int skipPixels,
        int skipRows, int regionWidth, int regionHeight, int destinationChannels) {
        if (sourceChannels == destinationChannels) {
            return null;
        }
        ByteBuffer out = MemoryUtil.memAlloc(regionWidth * regionHeight * destinationChannels);
        long dst = MemoryUtil.memAddress(out);
        for (int y = 0; y < regionHeight; y++) {
            long srcRow = pixels + ((long) (skipRows + y) * imageWidth + skipPixels) * sourceChannels;
            long dstRow = dst + (long) y * regionWidth * destinationChannels;
            for (int x = 0; x < regionWidth; x++) {
                long s = srcRow + (long) x * sourceChannels;
                long d = dstRow + (long) x * destinationChannels;
                for (int c = 0; c < destinationChannels; c++) {
                    byte v = c < sourceChannels ? MemoryUtil.memGetByte(s + c) : (c == 3 ? (byte) 0xFF : 0);
                    MemoryUtil.memPutByte(d + c, v);
                }
            }
        }
        return out;
    }

    public static void logUpload(int id, TextureTracker.Texture texture, NativeImage.Format source, int level,
        int offsetX, int offsetY, int width, int height, boolean converted) {
        uploadsReceived.computeIfAbsent(id, k -> new int[1])[0]++;
        if (!DEBUG) {
            return;
        }
        boolean full = level == 0 && offsetX == 0 && offsetY == 0 && width == texture.width()
            && height == texture.height();
        String conv = converted ? " converted " + source.components() + "->" + texture.channel() + " channels" : "";
        if (full) {
            LOGGER.info("texture {} upload FULL {} {}x{} mip={} from {}{}", id, texture.format(), width, height, level,
                source, conv);
            return;
        }
        int count;
        synchronized (OpenGLUiTextureSync.class) {
            count = ++partialUploadCounts.computeIfAbsent(id, k -> new int[1])[0];
        }
        if (count <= PARTIAL_LOG_FIRST || count % PARTIAL_LOG_EVERY == 0) {
            LOGGER.info("texture {} upload PARTIAL #{} {} {}x{} region {}x{} at {},{} mip={} from {}{}", id, count,
                texture.format(), texture.width(), texture.height(), width, height, offsetX, offsetY, level, source,
                conv);
        }
    }

    public static void noteRetarget(int id, TextureTracker.TextureTarget hinted) {
        if (DEBUG) {
            LOGGER.info("texture {} ({}) upload target taken from the OpenGL binding (attached target was {})", id, name(id),
                hinted == null ? "missing" : hinted.id() + "/gen " + hinted.generation());
        }
    }

    /** Texture name as registered in the TextureManager, for logs. */
    public static String name(int id) {
        for (Map.Entry<net.minecraft.resources.ResourceLocation, Integer> e : TextureTracker.textureID2GLID.entrySet()) {
            if (e.getValue() == id) return e.getKey().toString();
        }
        return "unnamed";
    }

    /**
     * Mirrors a raw glTexSubImage2D (a mod uploading without NativeImage) into the Vulkan copy of the bound texture.
     * Only 8-bit RGBA / RED data from client memory is handled; uploads from a pixel buffer object are skipped.
     */
    public static void mirrorRawSubImage(int target, int level, int x, int y, int width, int height, int format,
        int type, long pixels) {
        if (UPLOAD_IN_PROGRESS.get() || !nativeReady || target != GL11.GL_TEXTURE_2D || pixels == 0L
            || width <= 0 || height <= 0 || type != GL11.GL_UNSIGNED_BYTE) {
            return;
        }
        int bpp = format == GL11.GL_RGBA ? 4 : format == GL11.GL_RED ? 1 : 0;
        if (bpp == 0 || GL11.glGetInteger(GL30.GL_PIXEL_UNPACK_BUFFER_BINDING) != 0) {
            return;
        }
        int id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        TextureTracker.TextureTarget t = TextureTracker.captureTargetOrNull(id);
        if (t == null || !tracked(id)) {
            return;
        }
        TextureTracker.Texture texture = TextureTracker.currentTexture(t);
        if (texture == null || level > texture.maxLayer()
            || x + width > Math.max(1, texture.width() >> level) || y + height > Math.max(1, texture.height() >> level)) {
            return;
        }
        int rowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
        int skipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
        int skipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
        int alignment = Math.max(1, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
        int rowPixels = rowLength > 0 ? rowLength : width;
        long stride = ((long) rowPixels * bpp + alignment - 1) / alignment * alignment;
        java.nio.ByteBuffer tight = MemoryUtil.memAlloc(width * height * bpp);
        java.nio.ByteBuffer converted = null;
        try {
            long dst = MemoryUtil.memAddress(tight);
            for (int row = 0; row < height; row++) {
                MemoryUtil.memCopy(pixels + (skipRows + row) * stride + (long) skipPixels * bpp,
                    dst + (long) row * width * bpp, (long) width * bpp);
            }
            converted = convertIfNeeded(dst, width, bpp, 0, 0, width, height, texture.channel());
            long src = converted != null ? MemoryUtil.memAddress(converted) : dst;
            int channels = converted != null ? texture.channel() : bpp;
            TextureProxy.queueUploadRegion(new TextureProxy.TextureUploadRegion(src, width * height * channels, width,
                id, 0, 0, x, y, width, height, level, TextureProxy.UPLOAD_KIND_MAIN, channels, t.generation()));
            TextureProxy.flushUploadBatch();
            uploadsReceived.computeIfAbsent(id, k -> new int[1])[0]++;
            if (DEBUG) {
                LOGGER.info("texture {} ({}) raw glTexSubImage2D mirrored: {}x{} at {},{} mip={} {}", id, name(id), width,
                    height, x, y, level, bpp == 4 ? "RGBA" : "RED");
            }
        } finally {
            MemoryUtil.memFree(tight);
            if (converted != null) {
                MemoryUtil.memFree(converted);
            }
        }
    }

    /** Debug only, every 30 s: Vulkan textures that never received pixels (they show as noise if sampled). */
    public static void debugDumpNeverUploaded() {
        if (!DEBUG || System.nanoTime() - lastZeroUploadDump < 30_000_000_000L) {
            return;
        }
        lastZeroUploadDump = System.nanoTime();
        int listed = 0;
        for (Map.Entry<Integer, TextureTracker.Texture> e : TextureTracker.GLID2Texture.entrySet()) {
            int[] n = uploadsReceived.get(e.getKey());
            if (n == null || n[0] == 0) {
                if (listed++ < 40) {
                    LOGGER.info("texture {} ({}) {}x{} {}: 0 uploads received so far", e.getKey(), name(e.getKey()),
                        e.getValue().width(), e.getValue().height(), e.getValue().format());
                }
            }
        }
        LOGGER.info("texture summary: {} Vulkan textures, {} without any upload", TextureTracker.GLID2Texture.size(), listed);
    }

    // ------------------------------------------------------------------------------------------------ late resync

    /**
     * Called on the render thread once the native renderer is up and the OpenGL context is current again: every
     * texture created before is given Vulkan storage and its content, filter and wrap mode are copied from OpenGL.
     */
    public static synchronized void markNativeReady() {
        RenderSystem.assertOnRenderThreadOrInit();
        nativeReady = true;
        if (deferred.isEmpty()) {
            if (DEBUG) {
                LOGGER.info("native renderer ready, no texture was created before it");
            }
            return;
        }
        int done = 0;
        int previousBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int previousPackAlignment = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
        int previousPackBuffer = GL11.glGetInteger(GL30.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL30.glBindBuffer(GL30.GL_PIXEL_PACK_BUFFER, 0);
            for (Map.Entry<Integer, Deferred> entry : deferred.entrySet()) {
                int id = entry.getKey();
                Deferred d = entry.getValue();
                if (!GL11.glIsTexture(id)) {
                    continue;
                }
                try {
                    resync(id, d);
                    done++;
                } catch (RuntimeException e) {
                    LOGGER.error("[RadiatorLight] Could not resynchronise texture {} ({} {}x{}) created before the native renderer was ready",
                        id, d.format(), d.width(), d.height(), e);
                }
            }
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousBinding);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, previousPackAlignment);
            GL30.glBindBuffer(GL30.GL_PIXEL_PACK_BUFFER, previousPackBuffer);
            deferred.clear();
        }
        LOGGER.info("[RadiatorLight] {} texture(s) created before the native renderer was ready were resynchronised (content, filter, wrap).",
            done);
    }

    private static void resync(int id, Deferred d) {
        TextureProxy.prepareImage(d.format(), id, d.mipLevels(), d.width(), d.height());
        TextureTracker.Texture texture = TextureTracker.GLID2Texture.get(id);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        int channels = texture.channel();
        int glFormat = switch (channels) {
            case 1 -> GL11.GL_RED;
            case 2 -> GL30.GL_RG;
            case 3 -> GL11.GL_RGB;
            default -> GL11.GL_RGBA;
        };
        TextureProxy.beginUploadBatch();
        ByteBuffer[] buffers = new ByteBuffer[d.mipLevels()];
        try {
            for (int level = 0; level < d.mipLevels(); level++) {
                int w = Math.max(1, d.width() >> level);
                int h = Math.max(1, d.height() >> level);
                ByteBuffer pixels = MemoryUtil.memAlloc(w * h * channels);
                buffers[level] = pixels;
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, level, glFormat, GL11.GL_UNSIGNED_BYTE, pixels);
                TextureProxy.queueUploadRegion(new TextureProxy.TextureUploadRegion(MemoryUtil.memAddress(pixels),
                    pixels.capacity(), w, id, 0, 0, 0, 0, w, h, level, TextureProxy.UPLOAD_KIND_MAIN, channels,
                    texture.generation()));
            }
        } finally {
            TextureProxy.flushUploadBatch();
            TextureProxy.endUploadBatch();
            for (ByteBuffer b : buffers) {
                if (b != null) {
                    MemoryUtil.memFree(b);
                }
            }
        }
        int mag = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
        int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        int wrap = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
        boolean linearMip = min == GL11.GL_LINEAR_MIPMAP_LINEAR || min == GL11.GL_NEAREST_MIPMAP_LINEAR;
        TextureProxy.setFilter(id,
            (mag == GL11.GL_LINEAR ? VulkanConstants.VkFilter.VK_FILTER_LINEAR
                : VulkanConstants.VkFilter.VK_FILTER_NEAREST).getValue(),
            (linearMip ? VulkanConstants.VkSamplerMipmapMode.VK_SAMPLER_MIPMAP_MODE_LINEAR
                : VulkanConstants.VkSamplerMipmapMode.VK_SAMPLER_MIPMAP_MODE_NEAREST).getValue());
        TextureProxy.setClamp(id, (wrap == GL12.GL_CLAMP_TO_EDGE
            ? VulkanConstants.VkSamplerAddressMode.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE
            : VulkanConstants.VkSamplerAddressMode.VK_SAMPLER_ADDRESS_MODE_REPEAT).getValue());
        uploadsReceived.computeIfAbsent(id, k -> new int[1])[0]++;
        if (DEBUG) {
            LOGGER.info("texture {} RESYNC {} {}x{} mips={} filter mag=0x{} min=0x{} wrap=0x{}", id, texture.format(),
                d.width(), d.height(), d.mipLevels(), Integer.toHexString(mag), Integer.toHexString(min),
                Integer.toHexString(wrap));
        }
    }

    private static String vkFormat(NativeImage.InternalGlFormat format) {
        return switch (format) {
            case RGBA -> "R8G8B8A8_UNORM";
            case RGB -> "R8G8B8_UNORM";
            case RG -> "R8G8_UNORM";
            case RED -> "R8_UNORM (1 channel)";
        };
    }
}
