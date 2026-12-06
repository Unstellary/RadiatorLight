package com.radiance.mixins.mod_support.sable;

import com.radiance.client.mod_support.sable.SableBlockGeometry;
import com.radiance.compat.RadiatorLightCompat;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import dev.ryanhcode.sable.sublevel.render.SubLevelRenderData;
import dev.ryanhcode.sable.sublevel.render.dispatcher.VanillaSubLevelRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes Sable sub-level (physics ship / contraption) block geometry into the ray-traced world.
 *
 * <p>Sable only uses {@link VanillaSubLevelRenderDispatcher} when Sodium is absent, which RadiatorLight requires
 * anyway (Sodium keeps RadiatorLight inert). Applied only when {@link RadiatorLightCompat#SABLE} passed the version
 * and API checks; {@code require = 0} so a renamed target never crashes the game, and any linkage error at runtime
 * hands the sub-level back to Sable's own renderer.</p>
 */
@Mixin(value = VanillaSubLevelRenderDispatcher.class, remap = false)
public class SubLevelRenderDispatcherMixins {
    @Inject(method = "createRenderData", at = @At("HEAD"), cancellable = true, require = 0)
    private void radiance$createSource(ClientSubLevel subLevel, CallbackInfoReturnable<SubLevelRenderData> cir) {
        if (!RadiatorLightCompat.sableActive()) return;
        try {
            cir.setReturnValue(new SableBlockGeometry(subLevel));
        } catch (LinkageError | RuntimeException error) {
            RadiatorLightCompat.sableFailure(error);
        }
    }

    @Inject(method = "resize", at = @At("HEAD"), cancellable = true, require = 0)
    private void radiance$resizeSource(ClientSubLevel subLevel, SubLevelRenderData data,
        CallbackInfoReturnable<SubLevelRenderData> cir) {
        if (data instanceof SableBlockGeometry source) {
            try {
                source.resize();
            } catch (LinkageError | RuntimeException error) {
                RadiatorLightCompat.sableFailure(error);
            }
            cir.setReturnValue(data);
        }
    }
}
