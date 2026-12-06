package com.radiance.client.vertex;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.radiance.mixin_related.extensions.vulkan_render_integration.ICloseableBufferExt;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RadiatorLight: safe capture of {@link MeshData} handed to a cancelled draw.
 *
 * <p>A {@code MeshData} only borrows memory from a {@code ByteBufferBuilder}. The builders of
 * {@code MultiBufferSource.BufferSource} are shared and reused by the next batch, which makes every earlier
 * {@code ByteBufferBuilder.Result} invalid ("Buffer is no longer valid"). Upstream Radiance kept those meshes until the
 * end of the render stage and read them in {@code EntityProxy.queueBuild}; a mod drawing several batches in one stage
 * (or merging draws, as Create Tick Controller does) made the game crash.</p>
 *
 * <p>{@link #copy} copies the vertices and indices into a builder owned by RadiatorLight at the moment of the draw and
 * closes the original, as the vanilla draw would. The copy's builder is freed when the copy is closed (see
 * BuiltBufferMixins).</p>
 */
public final class MeshCapture {
    private static final Logger LOGGER = LoggerFactory.getLogger("RadiatorLight");
    private static final Set<ByteBufferBuilder> OWNED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private MeshCapture() {
    }

    public static boolean isValid(ByteBufferBuilder.Result result) {
        if (result == null) {
            return true;
        }
        if (result.closed) {
            return false;
        }
        return ((ICloseableBufferExt) result).radiance$getOwnerAllocator().isValid(result.generation);
    }

    /** @return true when the vertex and (if any) index memory of this mesh can still be read. */
    public static boolean isValid(MeshData mesh) {
        return mesh != null && isValid(mesh.vertexBuffer) && isValid(mesh.indexBuffer);
    }

    /**
     * Copies a mesh received by a draw call into memory owned by RadiatorLight and closes the original.
     *
     * @return the copy, or null when the mesh was already invalid (logged once per stage and emitter).
     */
    public static MeshData copy(MeshData mesh, String stage) {
        if (!isValid(mesh)) {
            warnOnce(stage, "a draw call received a mesh whose buffer is no longer valid; this draw is skipped for this frame");
            return null;
        }
        try {
            ByteBuffer vertices = mesh.vertexBuffer();
            ByteBuffer indices = mesh.indexBuffer != null ? mesh.indexBuffer() : null;
            int vertexBytes = vertices.remaining();
            int indexBytes = indices != null ? indices.remaining() : 0;
            ByteBufferBuilder owned = new ByteBufferBuilder(Math.max(256, vertexBytes + indexBytes));
            long v = owned.reserve(vertexBytes);
            MemoryUtil.memCopy(MemoryUtil.memAddress(vertices), v, vertexBytes);
            ByteBufferBuilder.Result vertexResult = owned.build();
            MeshData copy = new MeshData(vertexResult, mesh.drawState());
            if (indices != null && indexBytes > 0) {
                long i = owned.reserve(indexBytes);
                MemoryUtil.memCopy(MemoryUtil.memAddress(indices), i, indexBytes);
                copy.indexBuffer = owned.build();
            }
            synchronized (OWNED) {
                OWNED.add(owned);
            }
            return copy;
        } finally {
            mesh.close();
        }
    }

    /** Called when a MeshData is closed: frees the builder of a copy made by {@link #copy}. */
    public static void onClose(MeshData mesh) {
        ByteBufferBuilder.Result result = mesh.vertexBuffer;
        if (result == null) {
            return;
        }
        ByteBufferBuilder owner = ((ICloseableBufferExt) result).radiance$getOwnerAllocator();
        boolean ours;
        synchronized (OWNED) {
            ours = OWNED.remove(owner);
        }
        if (ours) {
            owner.close();
        }
    }

    /** One WARN per stage and emitting class, with the mod (module) that emitted the draw when it can be found. */
    public static void warnOnce(String stage, String what) {
        String emitter = emitter();
        if (WARNED.add(stage + "|" + emitter)) {
            LOGGER.warn("[RadiatorLight] {} (render stage {}, emitted by {}). Further identical warnings are hidden.",
                what, stage, emitter);
        }
    }

    private static final java.util.List<String> INTERNAL_PREFIXES = java.util.List.of(
        "net.minecraft.", "com.mojang.", "net.neoforged.", "com.radiance.", "java.", "jdk.", "sun.",
        "org.spongepowered.", "com.llamalad7.", "cpw.mods.");

    /** First caller outside Minecraft, NeoForge, Mixin and RadiatorLight: "class (module)". */
    public static String emitter() {
        try {
            return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
                .filter(f -> INTERNAL_PREFIXES.stream().noneMatch(p -> f.getClassName().startsWith(p)))
                .findFirst()
                .map(f -> {
                    Module module = f.getDeclaringClass().getModule();
                    String mod = module.isNamed() ? module.getName() : "unnamed module";
                    return f.getClassName() + "." + f.getMethodName() + " (" + mod + ")";
                })
                .orElse("vanilla / NeoForge code"));
        } catch (RuntimeException e) {
            return "unknown";
        }
    }
}
