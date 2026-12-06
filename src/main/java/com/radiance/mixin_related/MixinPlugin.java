package com.radiance.mixin_related;

import com.radiance.client.mod_support.ModSupport;
import com.radiance.compat.RadiatorLightCompat;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public class MixinPlugin implements IMixinConfigPlugin {

    public static boolean ENABLED = true;

    @Override
    public void onLoad(String mixinPackage) {
        // RadiatorLight: stay fully inert (no mixin at all) when an incompatible renderer is installed.
        ENABLED = RadiatorLightCompat.ACTIVE;
        if (ENABLED && RadiatorLightCompat.isLoaded("createtickcontroller")
            && System.getProperty("ctc.statueBake") == null) {
            // Create Tick Controller's "Straw Statues bake" replays statues from its own GL buffers and shaders,
            // which the path tracer never sees (statues invisible, only their shadow). Its documented switch is a
            // system property read once when CTC's class loads, which is later than this. Set explicitly by the
            // user (true or false), it is left alone.
            System.setProperty("ctc.statueBake", "false");
            org.slf4j.LoggerFactory.getLogger("RadiatorLight").info(
                "[RadiatorLight] Create Tick Controller statue bake turned off (-Dctc.statueBake=false): its replayed "
                    + "statues are not visible to the path tracer. Add -Dctc.statueBake=true to keep it.");
        }
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.startsWith("com.radiance.mixins.mod_support.sable.")) {
            return ENABLED && ModSupport.SABLE;
        }
        if (mixinClassName.startsWith("com.radiance.mixins.mod_support.distant_horizons.")) {
            return ENABLED && ModSupport.DISTANT_HORIZONS;
        }
        if (mixinClassName.startsWith("com.radiance.mixins.mod_support.createtickcontroller.")) {
            return ENABLED && RadiatorLightCompat.isLoaded("createtickcontroller");
        }
        if (mixinClassName.startsWith("com.radiance.mixins.mod_support.flywheel.")) {
            return ENABLED && ModSupport.FLYWHEEL;
        }
        return ENABLED;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
        IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
        IMixinInfo mixinInfo) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }
}
