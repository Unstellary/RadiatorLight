package com.radiance.client.mod_support.sable;

import com.radiance.client.proxy.world.EntityProxy;
import com.radiance.compat.RadiatorLightCompat;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.SubLevelRenderData;
import net.minecraft.client.Camera;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.core.BlockPos;

public final class SableBlockGeometry extends EntityProxy.BlockGeometrySource implements SubLevelRenderData {
    private final ClientSubLevel subLevel;

    public SableBlockGeometry(ClientSubLevel subLevel) {
        super(subLevel.getLevel());
        this.subLevel = subLevel;
        resize();
    }

    public void resize() {
        var bounds = subLevel.getPlot().getBoundingBox();
        if (bounds == null || bounds.volume() <= 0) setBounds(null, null);
        else setBounds(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()),
            new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
    }

    @Override
    protected boolean ready() {
        // RadiatorLight: once the integration has failed, stop drawing instead of crashing every frame.
        if (!RadiatorLightCompat.sableActive()) return false;
        try {
            return subLevel.isFinalized() && !subLevel.isRemoved();
        } catch (LinkageError error) {
            RadiatorLightCompat.sableFailure(error);
            return false;
        }
    }

    @Override
    protected void updateTransform(float partialTick) {
        try {
            var pose = subLevel.renderPose(partialTick);
            var center = pose.rotationPoint();
            localToWorld.translation(pose.position()).rotate(pose.orientation()).scale(pose.scale())
                .translate(-center.x(), -center.y(), -center.z());
        } catch (LinkageError error) {
            RadiatorLightCompat.sableFailure(error);
        }
    }

    @Override
    public ClientSubLevel getSubLevel() { return subLevel; }

    @Override
    public void compileSections(PrioritizeChunkUpdates updates, RenderRegionCache regions, Camera camera) {
        compileSections(8);
    }
}
