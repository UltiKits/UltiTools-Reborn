package com.ultikits.ultitools.config.convert;

import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.PluginConditions;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

final class ConfigSourceScan {
    private static final Logger LOGGER = Logger.getLogger(ConfigSourceScan.class.getName());

    private ConfigSourceScan() {
        throw new AssertionError("Utility class");
    }

    static Set<Class<?>> scanAnnotatedClasses(Class<? extends Annotation> annotation, String packageName,
            ClassLoader loader, @Nullable PluginCodeSource source, String ownerLabel) {
        if (source == null) {
            return Set.of();
        }
        Set<Class<?>> classes = new LinkedHashSet<>();
        var conditions = new PluginConditions(loader);
        try {
            for (String name : source.classNames(packageName)) {
                if (name.indexOf('$') < 0 && conditions.missingPlugins(name).isEmpty()) {
                    addAnnotatedClass(classes, annotation, ownerLabel, loader, source, name);
                }
            }
        } catch (IOException failure) {
            LOGGER.log(Level.WARNING, "Failed to scan configuration package " + packageName + " in " + source.path(),
                    failure);
        } finally {
            ModuleScanDiagnostics.emitSummary(ownerLabel);
        }
        return classes;
    }

    private static void addAnnotatedClass(Set<Class<?>> classes, Class<? extends Annotation> annotation,
            String ownerLabel, ClassLoader loader, PluginCodeSource source, String name) {
        try {
            Class<?> candidate = loader.loadClass(name);
            if (!source.defines(candidate)) {
                if (annotation == ConfigEntity.class) {
                    LOGGER.fine(() -> "Skipped configuration scan candidate " + name
                            + ": it is shadowed by a definition outside " + source.path() + ".");
                }
            } else if (candidate.isAnnotationPresent(annotation)) {
                classes.add(candidate);
            }
        } catch (ClassNotFoundException | LinkageError failure) {
            ModuleScanDiagnostics.recordSkippedClass(ownerLabel, name, failure);
            LOGGER.log(Level.WARNING, ownerLabel + " could not load scanned class " + name, failure);
        }
    }
}
