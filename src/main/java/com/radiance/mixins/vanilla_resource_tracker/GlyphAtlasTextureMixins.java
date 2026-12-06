package com.radiance.mixins.vanilla_resource_tracker;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.font.SheetGlyphInfo;
import com.radiance.mixin_related.extensions.vanilla_resource_tracker.IGlyphAtlasTextureExt;
import com.radiance.mixin_related.extensions.vanilla_resource_tracker.IRenderableGlyphExt;
import net.minecraft.client.gui.font.FontTexture;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Glyph uploads into a font atlas page.
 *
 * <p>RadiatorLight: the vanilla {@code FontTexture.add} now runs unchanged; only the glyph upload call is wrapped so
 * the glyph also reaches the Vulkan copy of the page (it needs the texture id). Upstream Radiance replaced
 * {@code add} with its own copy that divided by a hard-coded 256: with ImmediatelyFast's font atlas resizing the
 * page is 2048x2048, so every glyph sampled an area 8x too large and all text turned into dots.</p>
 */
@Mixin(FontTexture.class)
public abstract class GlyphAtlasTextureMixins extends AbstractTextureMixins implements
    IGlyphAtlasTextureExt {

    @Shadow
    public abstract BakedGlyph add(SheetGlyphInfo glyphInfo);

    @WrapOperation(method = "add(Lcom/mojang/blaze3d/font/SheetGlyphInfo;)Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/font/SheetGlyphInfo;upload(II)V"))
    private void radiance$uploadWithTextureId(SheetGlyphInfo glyph, int x, int y, Operation<Void> original) {
        if (glyph instanceof IRenderableGlyphExt renderable) {
            renderable.upload(this.getId(), x, y);
        } else {
            // Glyph from another mod's provider: plain OpenGL upload, as vanilla.
            original.call(glyph, x, y);
        }
    }

    @Override
    public BakedGlyph radiance$getGlyphRenderer(IRenderableGlyphExt glyph) {
        return this.add(glyph);
    }
}
