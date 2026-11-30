package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.UltiTools;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.lang.reflect.Field;

/** Preserves the two inputs to the panel receiver gate around each test's setup and teardown. */
public final class PanelReceiverStateExtension implements BeforeEachCallback, AfterEachCallback {
    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(PanelReceiverStateExtension.class);

    @Override
    public void beforeEach(ExtensionContext context) throws ReflectiveOperationException {
        // isAcceptingPanelMessages() combines the raw flag with the framework's enabled state.
        Field flag = field(PluginInitiationUtils.class, "acceptingPanelMessages");
        Field singleton = field(UltiTools.class, "ultiTools");
        context.getStore(NAMESPACE).put(Snapshot.class,
                new Snapshot(flag, flag.getBoolean(null), singleton, UltiTools.getInstance()));
    }

    @Override
    public void afterEach(ExtensionContext context) throws IllegalAccessException {
        Snapshot snapshot = context.getStore(NAMESPACE).remove(Snapshot.class, Snapshot.class);
        if (snapshot != null) {
            snapshot.flag().setBoolean(null, snapshot.accepting());
            snapshot.singleton().set(null, snapshot.framework());
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Restore the raw test state without triggering production shutdown.
    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private record Snapshot(Field flag, boolean accepting, Field singleton, UltiTools framework) { }
}
