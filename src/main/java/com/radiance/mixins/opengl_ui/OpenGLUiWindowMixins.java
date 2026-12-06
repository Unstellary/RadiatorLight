package com.radiance.mixins.opengl_ui;

import com.mojang.blaze3d.platform.Window;
import com.radiance.client.opengl_ui.OpenGLUiBridge;
import com.radiance.client.proxy.vulkan.WindowProxy;
import com.radiance.compat.RadiatorLightCompat;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.neoforged.fml.loading.ImmediateWindowHandler;
import org.lwjgl.opengl.GLCapabilities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Window.class)
public class OpenGLUiWindowMixins {

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 0), remap = false)
    public void cancelGLFWWindowHint0(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 1, remap = false))
    public void cancelGLFWWindowHint1(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 2, remap = false))
    public void cancelGLFWWindowHint2(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 3, remap = false))
    public void cancelGLFWWindowHint3(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 4, remap = false))
    public void cancelGLFWWindowHint4(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwWindowHint(II)V",
            ordinal = 5, remap = false))
    public void cancelGLFWWindowHint5(int hint, int value) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE",
            target = "Lnet/neoforged/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J",
            remap = false))
    public long adoptEarlyDisplayWindow(IntSupplier width, IntSupplier height,
        Supplier<String> title, LongSupplier monitor) {
        long window = ImmediateWindowHandler.setupMinecraftWindow(width, height, title, monitor);
        if (window != 0L) {
            OpenGLUiBridge.adoptEarlyDisplayContext(window);
        }
        return window;
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwMakeContextCurrent(J)V",
            remap = false))
    public void cancelGLFWMakeContextCurrent(long window) {
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/opengl/GL;createCapabilities()Lorg/lwjgl/opengl/GLCapabilities;",
            remap = false))
    public GLCapabilities cancelGLCreateCapabilities() {
        // RadiatorLight compat: some mods (ImmediatelyFast) query GL at the end of Window.<init>. Upstream defers
        // GL capabilities to RenderSystem.initRenderer, which left LWJGL's caps NULL there and crashed natively in
        // glGetString. When such a mod is present, create the capabilities here on the adopted early-display context;
        // OpenGLUiBridge.initializeOpenGLContext() is idempotent, so the later call reuses them.
        if (RadiatorLightCompat.NEEDS_GL_AT_WINDOW_INIT) {
            OpenGLUiBridge.initializeOpenGLContext();
            return org.lwjgl.opengl.GL.getCapabilities();
        }
        return null;
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;maxSupportedTextureSize()I",
            remap = false))
    public int cancelGetMaxSupportedTextureSize() {
        return 0;
    }

    @Redirect(method =
        "<init>(Lcom/mojang/blaze3d/platform/WindowEventHandler;Lcom/mojang/blaze3d/platform/ScreenManager;Lcom/mojang/blaze3d/platform/DisplayData;Ljava/lang/String;Ljava/lang/String;)V",
        at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/glfw/GLFW;glfwSetWindowSizeLimits(JIIII)V",
            remap = false))
    public void cancelWindowSizeLimits(long window, int minwidth, int minheight,
        int maxwidth, int maxheight) {
    }

    @Inject(method = "onFramebufferResize(JII)V",
        at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/WindowEventHandler;resizeDisplay()V"))
    public void framebufferSizeChanged(long window, int width, int height, CallbackInfo ci) {
        OpenGLUiBridge.onFramebufferSizeChanged();
        WindowProxy.onFramebufferSizeChanged();
    }
}
