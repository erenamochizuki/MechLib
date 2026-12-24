package org.moci.mechlib.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable configuration for one hull. Null docking or turret modes keep the last completed mode. */
public final class TransformProfile {
    private final Map<String, TransformMode> modes;
    private final String initialMode, dockingMode, turretMode;
    private final TransformPolicy policy;

    public TransformProfile(String initialMode, List<TransformMode> modes) {
        this(initialMode, modes, null, null, null);
    }

    public TransformProfile(String initialMode, List<TransformMode> modes, String dockingMode,
                            String turretMode, TransformPolicy policy) {
        Map<String, TransformMode> index = new LinkedHashMap<>();
        for (TransformMode mode : modes) {
            if (index.putIfAbsent(mode.id(), mode) != null) throw new IllegalArgumentException("Duplicate mode " + mode.id());
        }
        this.modes = Collections.unmodifiableMap(index);
        this.initialMode = requireMode(initialMode);
        this.dockingMode = dockingMode == null ? null : requireMode(dockingMode);
        this.turretMode = turretMode == null ? null : requireMode(turretMode);
        this.policy = policy;
    }

    private String requireMode(String id) {
        if (!modes.containsKey(id)) throw new IllegalArgumentException("Unknown transform mode " + id);
        return id;
    }

    public String initialMode() { return initialMode; }
    public String dockingMode() { return dockingMode; }
    public String turretMode() { return turretMode; }
    public TransformPolicy policy() { return policy; }
    /** Read-only, in declaration order. */
    public Map<String, TransformMode> modes() { return modes; }
}
