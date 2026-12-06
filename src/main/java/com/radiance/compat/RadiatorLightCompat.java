package com.radiance.compat;

import java.io.InputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.moddiscovery.ModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * RadiatorLight start-up compatibility gate.
 *
 * <p>Evaluated once, very early (from the mixin config plugin), using only the FML loading mod list and raw
 * class bytes. It never loads classes of other mods, so it is safe to call before any game class exists.</p>
 *
 * <ul>
 *     <li>If a mod that replaces the world renderer is present (Sodium, Iris, Voxy, Embeddium, ...), RadiatorLight
 *     stays completely inert: no mixin is applied, no native library is loaded, and the game runs with the other
 *     renderer. A clear message is logged and shown on the title screen.</li>
 *     <li>The Sable integration is enabled only for a tested Sable range whose client render API still matches what
 *     RadiatorLight implements. Otherwise only that integration is turned off, with a log message.</li>
 * </ul>
 */
public final class RadiatorLightCompat {
    public static final Logger LOGGER = LoggerFactory.getLogger("RadiatorLight");

    /** Escape hatch: {@code -Dradiatorlight.disabled=true} keeps RadiatorLight inert. */
    private static final String DISABLE_PROPERTY = "radiatorlight.disabled";
    /** Escape hatch: {@code -Dradiatorlight.sable.disabled=true} turns the Sable integration off. */
    private static final String DISABLE_SABLE_PROPERTY = "radiatorlight.sable.disabled";

    /** Sable versions whose client render API was compared against RadiatorLight (2.0.5 = upstream, 2.0.6 = pack). */
    private static final String SABLE_TESTED_RANGE = "[2.0.5,2.0.6]";
    /** Same major line: accepted after the structural API check, with a warning. */
    private static final String SABLE_ACCEPTED_RANGE = "[2.0.5,3.0)";
    private static final String FLYWHEEL_TESTED_RANGE = "[1.0.1,1.0.6-44]";
    private static final String FLYWHEEL_ACCEPTED_RANGE = "[1.0.1,1.1)";
    private static final Set<String> DISTANT_HORIZONS_SUPPORTED = Set.of("3.3.1", "3.3.2");

    /**
     * Mods that replace or take over the world renderer / GL context. RadiatorLight (like upstream Radiance) renders
     * the world with its own Vulkan path tracer and cannot share the frame with them.
     */
    private static final Map<String, String> INCOMPATIBLE_RENDERERS = new LinkedHashMap<>();

    static {
        INCOMPATIBLE_RENDERERS.put("sodium", "Sodium: replaces the vanilla chunk renderer (ViewArea is removed) and the GL context creation");
        INCOMPATIBLE_RENDERERS.put("embeddium", "Embeddium: Sodium-based chunk renderer");
        INCOMPATIBLE_RENDERERS.put("rubidium", "Rubidium: Sodium-based chunk renderer");
        INCOMPATIBLE_RENDERERS.put("magnesium", "Magnesium: Sodium-based chunk renderer");
        INCOMPATIBLE_RENDERERS.put("iris", "Iris: shader pack pipeline, replaces the world rendering passes");
        INCOMPATIBLE_RENDERERS.put("oculus", "Oculus: shader pack pipeline, replaces the world rendering passes");
        INCOMPATIBLE_RENDERERS.put("irisflw", "Iris & Flywheel Compat: requires Iris and Sodium");
        INCOMPATIBLE_RENDERERS.put("voxy", "Voxy: LOD renderer built on Sodium");
        INCOMPATIBLE_RENDERERS.put("nvidium", "Nvidium: replaces Sodium's terrain renderer");
        INCOMPATIBLE_RENDERERS.put("vulkanmod", "VulkanMod: replaces the whole OpenGL backend");
        INCOMPATIBLE_RENDERERS.put("radiance", "Radiance (upstream): RadiatorLight is a fork of it, keep only one of the two");
    }

    public static final boolean ACTIVE;
    public static final List<String> BLOCKERS;
    public static final boolean SABLE;
    public static final String SABLE_STATUS;
    public static final boolean FLYWHEEL;
    public static final String DISTANT_HORIZONS_VERSION;
    public static final boolean DISTANT_HORIZONS;
    /** Mods that call OpenGL at the end of Window.&lt;init&gt; (see OpenGLUiWindowMixins). */
    private static final List<String> GL_AT_WINDOW_INIT_MODS = List.of("immediatelyfast");
    public static final boolean NEEDS_GL_AT_WINDOW_INIT;

    static {
        List<String> blockers = new ArrayList<>();
        if (Boolean.getBoolean(DISABLE_PROPERTY)) {
            blockers.add("disabled with -D" + DISABLE_PROPERTY + "=true");
        }
        for (var entry : INCOMPATIBLE_RENDERERS.entrySet()) {
            mod(entry.getKey()).ifPresent(mod -> blockers.add(entry.getValue() + " [" + mod.getModId() + " "
                + mod.getVersion() + "]"));
        }

        String dhVersion = mod("distanthorizons").map(m -> m.getVersion().toString()).orElse(null);
        boolean dh = dhVersion != null && DISTANT_HORIZONS_SUPPORTED.contains(dhVersion);
        if (dhVersion != null && !dh) {
            blockers.add("Distant Horizons " + dhVersion + ": only 3.3.1 and 3.3.2 are supported on Minecraft 1.21.1");
        }

        boolean flywheel = false;
        Optional<IModInfo> flw = mod("flywheel");
        if (flw.isPresent()) {
            ArtifactVersion version = flw.get().getVersion();
            if (in(FLYWHEEL_ACCEPTED_RANGE, version)) {
                flywheel = true;
                if (!in(FLYWHEEL_TESTED_RANGE, version)) {
                    LOGGER.warn("[RadiatorLight] Flywheel {} is newer than the tested range {}; the Flywheel integration stays on (same 1.0 API line).",
                        version, FLYWHEEL_TESTED_RANGE);
                }
            } else {
                // Without the integration, Flywheel visuals (Create kinetics, contraptions) would be invisible.
                blockers.add("Flywheel " + version + ": RadiatorLight's Flywheel backend supports " + FLYWHEEL_ACCEPTED_RANGE);
            }
        }

        NEEDS_GL_AT_WINDOW_INIT = GL_AT_WINDOW_INIT_MODS.stream().anyMatch(id -> mod(id).isPresent());

        BLOCKERS = Collections.unmodifiableList(blockers);
        ACTIVE = blockers.isEmpty();
        DISTANT_HORIZONS_VERSION = dhVersion;
        DISTANT_HORIZONS = ACTIVE && dh;
        FLYWHEEL = ACTIVE && flywheel;

        String sableStatus;
        boolean sable = false;
        Optional<IModInfo> sableMod = mod("sable");
        if (sableMod.isEmpty()) {
            sableStatus = "Sable not installed: Sable integration off";
        } else if (Boolean.getBoolean(DISABLE_SABLE_PROPERTY)) {
            sableStatus = "Sable integration disabled with -D" + DISABLE_SABLE_PROPERTY + "=true";
        } else {
            ArtifactVersion version = sableMod.get().getVersion();
            if (!in(SABLE_ACCEPTED_RANGE, version)) {
                sableStatus = "Sable " + version + " is outside the supported range " + SABLE_ACCEPTED_RANGE
                    + ": Sable integration off (sub-levels will not appear in the ray-traced world)";
            } else {
                String apiProblem = checkSableApi();
                if (apiProblem != null) {
                    sableStatus = "Sable " + version + " render API changed (" + apiProblem
                        + "): Sable integration off (sub-levels will not appear in the ray-traced world)";
                } else {
                    sable = true;
                    sableStatus = in(SABLE_TESTED_RANGE, version)
                        ? "Sable " + version + ": integration on"
                        : "Sable " + version + ": integration on (newer than tested " + SABLE_TESTED_RANGE + ", API check passed)";
                }
            }
        }
        SABLE = ACTIVE && sable;
        SABLE_STATUS = sableStatus;

        report();
    }

    private RadiatorLightCompat() {
    }

    /** Called from the client mod constructor; forces the static report if not yet done. */
    public static void touch() {
    }

    private static void report() {
        if (!ACTIVE) {
            LOGGER.error("==============================================================================");
            LOGGER.error("[RadiatorLight] DISABLED for this session - the game continues with its normal renderer.");
            LOGGER.error("[RadiatorLight] RadiatorLight replaces the world renderer and cannot run together with:");
            for (String blocker : BLOCKERS) LOGGER.error("[RadiatorLight]   - {}", blocker);
            LOGGER.error("[RadiatorLight] Remove these mods (or RadiatorLight) to choose which renderer to use.");
            for (String line : SodiumBridge.report()) LOGGER.error("[RadiatorLight] {}", line);
            LOGGER.error("[RadiatorLight] No RadiatorLight mixin was applied and no native library was loaded.");
            LOGGER.error("==============================================================================");
            return;
        }
        LOGGER.info("[RadiatorLight] Active. {}", SABLE_STATUS);
        if (mod("create_submarine").isPresent()) {
            LOGGER.info("[RadiatorLight] Create: Deep Seas runs without Sodium (its vanilla render path, NeoForge dependency override).");
        }
        if (mod("sable").isPresent() && !SABLE) LOGGER.warn("[RadiatorLight] {}", SABLE_STATUS);
        if (NEEDS_GL_AT_WINDOW_INIT) {
            LOGGER.info("[RadiatorLight] ImmediatelyFast detected: GL capabilities are created during window init (compat patch).");
        }
        LOGGER.info("[RadiatorLight] Flywheel integration: {}, Distant Horizons integration: {}",
            FLYWHEEL ? "on" : "off", DISTANT_HORIZONS ? "on (" + DISTANT_HORIZONS_VERSION + ")" : "off");
    }

    /**
     * Developer test mode only ({@code -Dradiatorlight.test.audit=true}): applies every pending mixin of every mod
     * right away (loads all target classes), so conflicts are reported even on a GPU that cannot start the path tracer.
     */
    public static void runTestAuditIfRequested() {
        if (Boolean.getBoolean("radiatorlight.test.meshcapture")) MeshCaptureSelfTest.run();
        if (!Boolean.getBoolean("radiatorlight.test.audit")) return;
        LOGGER.warn("[RadiatorLight] Test mode: running Mixin audit");
        org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit();
        LOGGER.warn("[RadiatorLight] Test mode: Mixin audit finished");
    }

    /** Runtime safety net: turns the Sable integration off after an unexpected linkage error. */
    private static volatile boolean sableFailed;

    public static boolean sableActive() {
        return SABLE && !sableFailed;
    }

    public static void sableFailure(Throwable error) {
        if (!sableFailed) {
            sableFailed = true;
            LOGGER.error("[RadiatorLight] Sable integration failed at runtime and is now off (sub-levels fall back to Sable's own renderer, which is not visible in the ray-traced world).", error);
        }
    }

    public static String shortBlockerList() {
        List<String> ids = new ArrayList<>();
        for (var entry : INCOMPATIBLE_RENDERERS.entrySet()) {
            if (mod(entry.getKey()).isPresent()) ids.add(entry.getValue().substring(0, entry.getValue().indexOf(':')));
        }
        if (ids.isEmpty()) return String.join("; ", BLOCKERS);
        return String.join(", ", ids);
    }

    // ------------------------------------------------------------------------------------------------------------

    public static boolean isLoaded(String id) {
        return mod(id).isPresent();
    }

    private static Optional<IModInfo> mod(String id) {
        try {
            return FMLLoader.getLoadingModList().getMods().stream()
                .filter(mod -> mod.getModId().equals(id)).map(mod -> (IModInfo) mod).findFirst();
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    private static boolean in(String range, ArtifactVersion version) {
        try {
            return VersionRange.createFromVersionSpec(range).containsVersion(version);
        } catch (InvalidVersionSpecificationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String CLIENT_SUB_LEVEL = "dev/ryanhcode/sable/sublevel/ClientSubLevel";
    private static final String RENDER_DATA = "dev/ryanhcode/sable/sublevel/render/SubLevelRenderData";
    private static final String VANILLA_DISPATCHER = "dev/ryanhcode/sable/sublevel/render/dispatcher/VanillaSubLevelRenderDispatcher";

    /**
     * Abstract methods of {@code SubLevelRenderData} that RadiatorLight's {@code SableBlockGeometry} implements.
     * A new abstract method would make Sable call something RadiatorLight does not implement (AbstractMethodError).
     */
    private static Set<String> renderDataImplemented() {
        return Set.of(
        "close()V",
        "rebuild()V",
        "isSectionCompiled(III)Z",
        "setDirty(IIIZ)V",
        "compileSections(Lnet/minecraft/client/PrioritizeChunkUpdates;Lnet/minecraft/client/renderer/chunk/RenderRegionCache;Lnet/minecraft/client/Camera;)V",
        "getVisibleSectionCount()I",
        "getSubLevel()L" + CLIENT_SUB_LEVEL + ";"
        );
    }

    /** @return null when the Sable classes match what RadiatorLight hooks and calls, otherwise a short reason. */
    private static String checkSableApi() {
        try {
            ModFileInfo file = FMLLoader.getLoadingModList().getModFileById("sable");
            if (file == null) return "mod file not found";

            ClassNode dispatcher = read(file, VANILLA_DISPATCHER);
            if (dispatcher == null) return "VanillaSubLevelRenderDispatcher missing";
            if (!has(dispatcher, "createRenderData", "(L" + CLIENT_SUB_LEVEL + ";)L" + RENDER_DATA + ";"))
                return "VanillaSubLevelRenderDispatcher.createRenderData(ClientSubLevel) changed";
            if (!has(dispatcher, "resize", "(L" + CLIENT_SUB_LEVEL + ";L" + RENDER_DATA + ";)L" + RENDER_DATA + ";"))
                return "VanillaSubLevelRenderDispatcher.resize(ClientSubLevel, SubLevelRenderData) changed";

            ClassNode renderData = read(file, RENDER_DATA);
            if (renderData == null) return "SubLevelRenderData missing";
            Set<String> abstractMethods = new HashSet<>();
            for (MethodNode m : renderData.methods) {
                if ((m.access & Opcodes.ACC_ABSTRACT) != 0) abstractMethods.add(m.name + m.desc);
            }
            abstractMethods.removeAll(renderDataImplemented());
            if (!abstractMethods.isEmpty()) return "SubLevelRenderData has new abstract methods " + abstractMethods;
            if (!renderData.interfaces.isEmpty() && !renderData.interfaces.equals(List.of("java/io/Closeable")))
                return "SubLevelRenderData super-interfaces changed " + renderData.interfaces;

            ClassNode subLevel = read(file, CLIENT_SUB_LEVEL);
            if (subLevel == null) return "ClientSubLevel missing";
            if (!has(subLevel, "renderPose", "(F)Ldev/ryanhcode/sable/companion/math/Pose3dc;"))
                return "ClientSubLevel.renderPose(float) changed";
            if (!has(subLevel, "isFinalized", "()Z")) return "ClientSubLevel.isFinalized() changed";
            if (!has(subLevel, "getLevel", "()Lnet/minecraft/client/multiplayer/ClientLevel;"))
                return "ClientSubLevel.getLevel() changed";
            if (!has(subLevel, "getPlot", "()Ldev/ryanhcode/sable/sublevel/plot/ClientLevelPlot;"))
                return "ClientSubLevel.getPlot() changed";
            return null;
        } catch (Throwable t) {
            StackTraceElement[] st = t.getStackTrace();
            return "API check failed: " + t + (st.length > 0 ? " at " + st[0] : "");
        }
    }

    private static ClassNode read(ModFileInfo file, String internalName) throws Exception {
        String entry = internalName + ".class";
        // 1) Through FML's view of the mod file (may not be usable this early on some FML builds).
        try {
            Path path = file.getFile().findResource(entry.split("/"));
            if (path != null && Files.exists(path)) {
                try (InputStream in = Files.newInputStream(path)) {
                    return parse(in);
                }
            }
        } catch (Exception | LinkageError ignored) {
            // fall through to the raw jar
        }
        // 2) Straight from the jar file (works for top-level and jar-in-jar mod files).
        Path jar = file.getFile().getFilePath();
        try (FileSystem fs = FileSystems.newFileSystem(jar, (ClassLoader) null)) {
            Path path = fs.getPath(entry);
            if (!Files.exists(path)) return null;
            try (InputStream in = Files.newInputStream(path)) {
                return parse(in);
            }
        }
    }

    private static ClassNode parse(InputStream in) throws java.io.IOException {
        ClassNode node = new ClassNode();
        new ClassReader(in).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return node;
    }

    private static boolean has(ClassNode node, String name, String desc) {
        for (MethodNode m : node.methods) {
            if (m.name.equals(name) && m.desc.equals(desc)) return true;
        }
        return false;
    }
}
