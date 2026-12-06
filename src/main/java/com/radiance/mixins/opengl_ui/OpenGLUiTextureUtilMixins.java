package com.radiance.mixins.opengl_ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.radiance.client.opengl_ui.OpenGLUiTextureSync;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureUtil.class)
public class OpenGLUiTextureUtilMixins {

    @Inject(method = "prepareImage(Lcom/mojang/blaze3d/platform/NativeImage$InternalGlFormat;IIII)V",
        at = @At(value = "TAIL"),
        remap = false)
    private static void prepareNativeImage(NativeImage.InternalGlFormat internalFormat,
        int id,
        int maxLevel,
        int width,
        int height,
        CallbackInfo ci) {
        OpenGLUiTextureSync.prepareImage(internalFormat, id, maxLevel + 1, width, height);
    }

    /** RadiatorLight: textures freed directly with TextureUtil (not through AbstractTexture) also free their Vulkan copy. */
    @Inject(method = "releaseTextureId(I)V", at = @At(value = "HEAD"), remap = false)
    private static void releaseNativeCopy(int id, CallbackInfo ci) {
        OpenGLUiTextureSync.release(id);
    }
}
