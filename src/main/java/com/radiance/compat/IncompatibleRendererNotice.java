package com.radiance.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Title-screen toast shown once per session when RadiatorLight stays inert. */
public final class IncompatibleRendererNotice {
    private static boolean shown;

    private IncompatibleRendererNotice() {
    }

    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (shown || !(event.getScreen() instanceof TitleScreen)) return;
        shown = true;
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getToasts().addToast(SystemToast.multiline(minecraft, SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
            Component.translatable("radiatorlight.incompatible.title"),
            Component.translatable("radiatorlight.incompatible.body", RadiatorLightCompat.shortBlockerList())));
    }
}
