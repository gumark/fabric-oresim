package dev.gumark.oresim;

import java.util.Arrays;
import java.util.EnumSet;

/** Which overlay categories are currently visible. All enabled by default. */
public final class OverlayToggles {
    private static final EnumSet<OreType> DISABLED = EnumSet.noneOf(OreType.class);
    /** Render-side snapshot, updated when a toggle changes instead of every frame. */
    private static final boolean[] SNAPSHOT = new boolean[OreType.values().length];

    static {
        Arrays.fill(SNAPSHOT, true);
    }

    private OverlayToggles() {
    }

    /** Per-frame render state: one boolean per {@link OreType#ordinal()}, indexed directly in the render loop. */
    public static boolean[] snapshot() {
        return SNAPSHOT;
    }

    public static boolean isEnabled(OreType type) {
        return !DISABLED.contains(type);
    }

    public static void toggle(OreType type) {
        if (!DISABLED.remove(type)) {
            DISABLED.add(type);
        }
        SNAPSHOT[type.ordinal()] = !DISABLED.contains(type);
    }
}
