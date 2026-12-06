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
            RadiatorLightCompat.LOGGER.warn("[RadiatorLight] Test mode: MeshCapture self-test PASSED "
                + "(stale mesh reproduces the crash and is skipped; captured copy survives builder reuse)");
        } catch (Throwable t) {
            RadiatorLightCompat.LOGGER.error("[RadiatorLight] Test mode: MeshCapture self-test FAILED", t);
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
