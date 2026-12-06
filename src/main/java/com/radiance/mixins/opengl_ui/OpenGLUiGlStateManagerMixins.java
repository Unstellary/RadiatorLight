package com.radiance.mixins.opengl_ui;

import com.mojang.blaze3d.platform.GlStateManager;
import com.radiance.client.opengl_ui.OpenGLUiTextureSync;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** RadiatorLight: raw texture sub-uploads (without NativeImage) also reach the Vulkan copy of the bound texture. */
@Mixin(GlStateManager.class)
public class OpenGLUiGlStateManagerMixins {

    @Inject(method = "_texSubImage2D(IIIIIIIIJ)V", at = @At("TAIL"), remap = false)
    private static void radiatorlight$mirrorRawSubImage(int target, int level, int x, int y, int width, int height,
        int format, int type, long pixels, CallbackInfo ci) {
        OpenGLUiTextureSync.mirrorRawSubImage(target, level, x, y, width, height, format, type, pixels);
    }
}
