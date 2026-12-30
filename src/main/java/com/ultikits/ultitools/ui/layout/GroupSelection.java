package com.ultikits.ultitools.ui.layout;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Validate snapshots once and reduce clicks against the latest snapshot. */
final class GroupSelection {
    enum Mode { ACTIONS, SINGLE, MULTIPLE }

    private final Set<String> ids;
    private final Set<String> disabled;
    private final Set<String> active;
    private final Mode mode;

    GroupSelection(List<? extends GroupItem<?>> entries, Mode mode, Set<String> active) {
        var keys = new HashSet<String>();
        ids = new HashSet<>();
        disabled = new HashSet<>();
        for (var entry : entries) {
            if (!ids.add(entry.id())) throw new IllegalArgumentException("Use a unique GroupItem.id: " + entry.id());
            if (!keys.add(entry.key())) throw new IllegalArgumentException("Use a unique GroupItem.key: " + entry.key());
            if (entry.action() == null) disabled.add(entry.id());
        }
        this.mode = mode;
        this.active = Set.copyOf(active);
        for (var id : active) requireItem(id);
        if (mode == Mode.SINGLE && active.size() > 1) {
            throw new IllegalArgumentException("Single mode accepts at most one ID. Call multiple() before expanded()");
        }
    }

    private void requireItem(String id) {
        if (!ids.contains(id)) throw new IllegalArgumentException("Unknown group ID " + id + ". Use a GroupItem.id from this group");
    }

    Mode mode() { return mode; }
    Set<String> active() { return active; }

    Set<String> toggle(String id, boolean collapsible) {
        requireItem(id);
        if (mode == Mode.ACTIONS) throw new IllegalArgumentException("ButtonGroup.toggle needs single(id) or multiple(ids)");
        if (disabled.contains(id)) return active;
        if (mode == Mode.SINGLE) return collapsible && active.contains(id) ? Set.of() : Set.of(id);
        var updated = new HashSet<>(active);
        if (!updated.add(id)) updated.remove(id);
        return Set.copyOf(updated);
    }
}
