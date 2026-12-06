package com.radiance.compat;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.language.IModInfo;

/**
 * Lets mods that declare a hard dependency on Sodium run with RadiatorLight.
 *
 * <p>RadiatorLight renders the world itself, so it cannot share the frame with Sodium's chunk renderer. Keeping
 * Sodium installed but switched off is not enough either: Sable, Veil, Flywheel and others pick their Sodium code
 * path as soon as Sodium is present (Sable decides in its mixin plugin, before any mod can intervene), and ships
 * would stop rendering.</p>
 *
 * <p>Some mods only <em>declare</em> Sodium as required but contain a full vanilla code path. For those, NeoForge's
 * own {@code config/fml.toml} {@code dependencyOverrides} ("-sodium") removes the dependency, and the mod then runs
 * exactly as it would without Sodium. When Sodium is present, this class writes those overrides for the installed
 * mods it knows to be safe, so removing Sodium is the only step left for the player.</p>
 */
public final class SodiumBridge {
    /** Mods verified to have a working path without Sodium, with what was checked. */
    private static final Map<String, String> RUN_WITHOUT_SODIUM = new LinkedHashMap<>();

    static {
        // Create: Deep Seas 3.4.x: CompatMixinPlugin applies vanilla fallback mixins when Sodium is absent and
        // CompatUtil.isSodiumLoaded() guards every Sodium call.
        RUN_WITHOUT_SODIUM.put("create_submarine", "Create: Deep Seas");
    }

    /** Result of the check, for the log and the title-screen notice. */
    public static final List<String> CONFIGURED;
    public static final List<String> NEED_SODIUM;
    public static final String WRITE_ERROR;

    static {
        List<String> configured = new ArrayList<>();
        List<String> needSodium = new ArrayList<>();
        String error = null;
        if (present("sodium")) {
            for (IModInfo mod : FMLLoader.getLoadingModList().getMods()) {
                boolean requiresSodium = mod.getDependencies().stream()
                    .anyMatch(d -> d.getModId().equals("sodium") && d.getType() == IModInfo.DependencyType.REQUIRED
                        && d.getSide().isCorrectSide());
                if (!requiresSodium) continue;
                String name = RUN_WITHOUT_SODIUM.get(mod.getModId());
                if (name != null) configured.add(name + " (" + mod.getModId() + ")");
                else needSodium.add(mod.getDisplayName() + " (" + mod.getModId() + ")");
            }
            List<String> ids = RUN_WITHOUT_SODIUM.keySet().stream().filter(SodiumBridge::present).toList();
            if (!ids.isEmpty()) {
                try {
                    writeOverrides(FMLPaths.FMLCONFIG.get(), ids);
                } catch (Throwable t) {
                    error = t.toString();
                }
            }
        }
        CONFIGURED = Collections.unmodifiableList(configured);
        NEED_SODIUM = Collections.unmodifiableList(needSodium);
        WRITE_ERROR = error;
    }

    private SodiumBridge() {
    }

    /** Adds "-sodium" to {@code dependencyOverrides.<mod>} for each mod, keeping every other setting and comment. */
    static void writeOverrides(Path fmlToml, List<String> modIds) {
        if (!Files.exists(fmlToml)) {
            throw new IllegalStateException(fmlToml + " does not exist yet");
        }
        try (CommentedFileConfig cfg = CommentedFileConfig.builder(fmlToml).preserveInsertionOrder().build()) {
            cfg.load();
            boolean changed = false;
            for (String id : modIds) {
                List<String> path = List.of("dependencyOverrides", id);
                Object current = cfg.get(path);
                List<String> list = new ArrayList<>();
                if (current instanceof List<?> l) {
                    for (Object o : l) list.add(String.valueOf(o));
                }
                if (!list.contains("-sodium")) {
                    list.add("-sodium");
                    cfg.set(path, list);
                    changed = true;
                }
            }
            if (changed) cfg.save();
        }
    }

    private static boolean present(String id) {
        try {
            return FMLLoader.getLoadingModList().getModFileById(id) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Log lines explaining what to do; empty when Sodium is not installed. */
    public static List<String> report() {
        List<String> out = new ArrayList<>();
        if (!present("sodium")) return out;
        out.add("Sodium is installed. RadiatorLight renders the world itself and needs Sodium to be removed.");
        if (!CONFIGURED.isEmpty()) {
            if (WRITE_ERROR == null) {
                out.add("These mods were set to run without Sodium in config/fml.toml (NeoForge dependencyOverrides): "
                    + String.join(", ", CONFIGURED));
            } else {
                out.add("Could not write config/fml.toml (" + WRITE_ERROR + "). Add by hand under [dependencyOverrides]: "
                    + String.join(", ", RUN_WITHOUT_SODIUM.keySet().stream().filter(SodiumBridge::present)
                    .map(id -> id + " = [\"-sodium\"]").toList()));
            }
        }
        if (!NEED_SODIUM.isEmpty()) {
            out.add("These mods truly need Sodium and must be removed too to use RadiatorLight: " + String.join(", ", NEED_SODIUM));
        }
        out.add("Then remove the Sodium jar and restart the game.");
        return out;
    }
}
