package com.radiance.mixins.mod_support.createtickcontroller;

import com.radiance.client.proxy.world.EntityProxy;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Create Tick Controller compatibility.
 *
 * <p>CTC's draw merging records {@code RenderType.draw(MeshData)} calls inside its merge windows and redraws them
 * later, merged, with its own OpenGL calls. Inside a world render stage captured by RadiatorLight, the draw must reach
 * {@code RenderType.draw} so it can be copied into the ray-traced frame: otherwise it is lost, or comes back later
 * with a buffer that was already reused. During a RadiatorLight capture only, {@code DrawMerge.record} answers
 * "not merged" and CTC performs the normal draw. CTC stays enabled everywhere else.</p>
 */
@Pseudo
@Mixin(targets = "com.example.createtickcontroller.client.drawmerge.DrawMerge", remap = false)
public abstract class DrawMergeCaptureMixins {

    @Inject(method = "record(Lnet/minecraft/client/renderer/RenderType;Lcom/mojang/blaze3d/vertex/MeshData;)Z",
        at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void radiance$drawNormallyDuringCapture(net.minecraft.client.renderer.RenderType type,
        com.mojang.blaze3d.vertex.MeshData mesh, CallbackInfoReturnable<Boolean> cir) {
        if (EntityProxy.isWorldRenderCaptureActive()) {
            cir.setReturnValue(false);
        }
    }
}
