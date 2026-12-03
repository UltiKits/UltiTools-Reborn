package com.ultikits.ultitools.config.convert;

import com.ultikits.ultitools.context.PluginCodeSource;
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
            ClassLoader loader, @Nullable PluginCodeSource source) {
        if (source == null) {
            return Set.of();
        }
        Set<Class<?>> classes = new LinkedHashSet<>();
        try {
            for (String name : source.classNames(packageName)) {
                if (name.indexOf('$') < 0) {
                    addAnnotatedClass(classes, annotation, packageName, loader, source, name);
                }
            }
        } catch (IOException failure) {
            LOGGER.log(Level.WARNING, "Failed to scan configuration package " + packageName + " in " + source.path(),
                    failure);
        } finally {
            ModuleScanDiagnostics.emitSummary(packageName);
        }
        return classes;
    }

    private static void addAnnotatedClass(Set<Class<?>> classes, Class<? extends Annotation> annotation,
            String packageName, ClassLoader loader, PluginCodeSource source, String name) {
        try {
            Class<?> candidate = loader.loadClass(name);
            if (source.defines(candidate) && Class.forName(name, true, loader).isAnnotationPresent(annotation)) {
                classes.add(candidate);
            }
        } catch (ClassNotFoundException | LinkageError failure) {
            ModuleScanDiagnostics.recordSkippedClass(packageName, name, failure);
            LOGGER.log(Level.WARNING, "Failed to load scanned class: " + name, failure);
        }
    }
}
