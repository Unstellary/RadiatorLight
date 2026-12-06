package com.radiance.compat;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.radiance.client.vertex.MeshCapture;
import java.nio.ByteBuffer;

/**
 * Developer self-test ({@code -Dradiatorlight.test.meshcapture=true}): reproduces "Buffer is no longer valid" with a
 * shared ByteBufferBuilder reused by the next batch, as MultiBufferSource.BufferSource does, and checks MeshCapture.
 */
final class MeshCaptureSelfTest {
    private MeshCaptureSelfTest() {
    }

    static void run() {
        try (ByteBufferBuilder shared = new ByteBufferBuilder(1024)) {
            MeshData first = quad(shared, 1.0f);
            byte[] expected = bytes(first.vertexBuffer());
            check(MeshCapture.isValid(first), "fresh mesh must be valid");

            // Upstream behaviour: keep 'first' and read it after the builder served another batch.
            shared.clear();
            MeshData second = quad(shared, 2.0f);
            boolean upstreamWouldCrash;
            try {
                first.vertexBuffer();
                upstreamWouldCrash = false;
            } catch (IllegalStateException e) {
                upstreamWouldCrash = e.getMessage().contains("no longer valid");
            }
            check(upstreamWouldCrash, "reading the stale mesh must reproduce 'Buffer is no longer valid'");
            check(!MeshCapture.isValid(first), "MeshCapture.isValid must report the stale mesh as invalid");
            check(MeshCapture.copy(first, "SELF_TEST") == null, "copying a stale mesh must be skipped, not crash");

            // RadiatorLight behaviour: copy at draw time, then the builder is reused.
            byte[] expectedSecond = bytes(second.vertexBuffer());
            MeshData copy = MeshCapture.copy(second, "SELF_TEST");
            check(copy != null, "copy of a valid mesh");
            shared.clear();
            MeshData third = quad(shared, 3.0f);
            check(MeshCapture.isValid(copy), "copy must stay valid after the shared builder is reused");
            check(java.util.Arrays.equals(bytes(copy.vertexBuffer()), expectedSecond), "copy must hold the original vertices");
            check(!java.util.Arrays.equals(expected, expectedSecond), "test quads differ");
            third.close();
            copy.close();
            teleportBursts();
            RadiatorLightCompat.LOGGER.warn("[RadiatorLight] Test mode: MeshCapture self-test PASSED "
                + "(stale mesh reproduces the crash and is skipped; captured copy survives builder reuse)");
        } catch (Throwable t) {
            RadiatorLightCompat.LOGGER.error("[RadiatorLight] Test mode: MeshCapture self-test FAILED", t);
        }
    }

    /**
     * Real path: MultiBufferSource.BufferSource with a shared builder, RenderType.draw intercepted by RadiatorLight's
     * mixin, world stage capture. One "teleport" = a burst of entity/block entity batches alternating render types in
     * one stage (each switch makes the BufferSource reuse its shared builder). Then every captured layer is read the
     * way EntityProxy.queueBuild reads it.
     */
    private static void teleportBursts() {
        // 1) Upstream behaviour (0.1.8): must reproduce the crash.
        String upstream = burst(true, 1);
        check(upstream != null && upstream.contains("no longer valid"),
            "upstream capture must reproduce 'Buffer is no longer valid' (got: " + upstream + ")");
        RadiatorLightCompat.LOGGER.warn("[RadiatorLight] Test mode: upstream capture reproduced: {}", upstream);
        // 2) RadiatorLight 0.1.9: 20 teleports in a row, no failure.
        for (int teleport = 1; teleport <= 20; teleport++) {
            String failure = burst(false, teleport);
            check(failure == null, "teleport " + teleport + ": " + failure);
        }
        RadiatorLightCompat.LOGGER.warn("[RadiatorLight] Test mode: 20 simulated teleport bursts through BufferSource + "
            + "RenderType.draw capture: all captured meshes readable");
    }

    /** @return null when every captured mesh could be read, otherwise the failure message. */
    private static String burst(boolean upstreamBehaviour, int seed) {
        net.minecraft.client.renderer.RenderType[] types = {
            net.minecraft.client.renderer.RenderType.debugQuads(),
            net.minecraft.client.renderer.RenderType.gui(),
            net.minecraft.client.renderer.RenderType.guiOverlay()};
        try (ByteBufferBuilder shared = new ByteBufferBuilder(256)) {
            net.minecraft.client.renderer.MultiBufferSource.BufferSource source =
                net.minecraft.client.renderer.MultiBufferSource.immediate(shared);
            java.util.List<com.radiance.client.proxy.world.EntityProxy.EntityRenderLayer> layers =
                com.radiance.client.proxy.world.EntityProxy.selfTestCapture("AFTER_BLOCK_ENTITIES", upstreamBehaviour, () -> {
                    int batches = 60 + seed * 7;
                    for (int i = 0; i < batches; i++) {
                        com.mojang.blaze3d.vertex.VertexConsumer vc = source.getBuffer(types[(i + seed) % types.length]);
                        int quads = 1 + (i % 5);
                        for (int q = 0; q < quads; q++) {
                            float z = i + q * 0.01f;
                            vc.addVertex(0, 0, z).setColor(-1);
                            vc.addVertex(1, 0, z).setColor(-1);
                            vc.addVertex(1, 1, z).setColor(-1);
                            vc.addVertex(0, 1, z).setColor(-1);
                        }
                    }
                    source.endBatch();
                });
            String failure = null;
            for (var layer : layers) {
                try {
                    if (failure == null) {
                        ByteBuffer b = layer.builtBuffer().vertexBuffer();
                        check(b.remaining() > 0, "empty captured mesh");
                    }
                } catch (IllegalStateException | AssertionError e) {
                    failure = e.getMessage();
                }
                try {
                    layer.builtBuffer().close();
                } catch (RuntimeException ignored) {
                }
            }
            if (failure == null && layers.isEmpty()) {
                failure = "nothing was captured (RenderType.draw mixin not active?)";
            }
            return failure;
        }
    }

    private static MeshData quad(ByteBufferBuilder builder, float z) {
        BufferBuilder b = new BufferBuilder(builder, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        b.addVertex(0, 0, z).setColor(-1);
        b.addVertex(1, 0, z).setColor(-1);
        b.addVertex(1, 1, z).setColor(-1);
        b.addVertex(0, 1, z).setColor(-1);
        return b.buildOrThrow();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] out = new byte[buffer.remaining()];
        buffer.duplicate().get(out);
        return out;
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
