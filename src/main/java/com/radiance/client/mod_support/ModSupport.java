package com.radiance.client.mod_support;

import com.radiance.client.mod_support.flywheel.FlywheelSupport;
import com.radiance.compat.RadiatorLightCompat;

public class ModSupport {
    // RadiatorLight: all integration switches come from the start-up compatibility gate.
    public static final boolean FLYWHEEL = RadiatorLightCompat.FLYWHEEL;
    public static final boolean SABLE = RadiatorLightCompat.SABLE;
    public static final String DISTANT_HORIZONS_VERSION = RadiatorLightCompat.DISTANT_HORIZONS_VERSION;
    public static final boolean DISTANT_HORIZONS = RadiatorLightCompat.DISTANT_HORIZONS;

    public static void initialize() {
        // An unsupported Distant Horizons version no longer throws here: the compatibility gate keeps
        // RadiatorLight inert and explains why (see RadiatorLightCompat).
        if (FLYWHEEL) FlywheelSupport.initialize();
    }
}
