package com.radiance;

import com.radiance.client.RadianceClient;
import com.radiance.compat.IncompatibleRendererNotice;
import com.radiance.compat.RadiatorLightCompat;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = Radiance.MOD_ID, dist = Dist.CLIENT)
public final class Radiance {

    /** RadiatorLight mod id (the fork keeps upstream's "radiance" namespace for its assets). */
    public static final String MOD_ID = "radiatorlight";
    /** Resource namespace of the upstream Radiance assets bundled in this jar. */
    public static final String ASSET_NAMESPACE = "radiance";

    public Radiance(IEventBus modEventBus) {
        RadiatorLightCompat.touch();
        if (!RadiatorLightCompat.ACTIVE) {
            // Inert mode: no renderer, no native library, only a visible explanation.
            NeoForge.EVENT_BUS.addListener(IncompatibleRendererNotice::onScreenInit);
            return;
        }
        modEventBus.addListener(this::onClientSetup);
        NeoForge.EVENT_BUS.addListener(RadianceClient::onClientTick);
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(RadianceClient::initialize);
    }
}
