package com.ultikits.ultitools.context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.bootstrap.BootstrapResult;

import org.jetbrains.annotations.Nullable;

final class ContainerComponentDiscovery {
    private final SimpleContainer container;

    ContainerComponentDiscovery(SimpleContainer container) {
        this.container = container;
    }

    void scanModuleComponentsFromSource(Class<? extends UltiToolsPlugin> module, @Nullable BootstrapResult testBoot,
            @Nullable PluginCodeSource source, String... basePackages) {
        var replacements = testBoot == null ? Map.<Class<?>, Object>of() : testBoot.testBeanReplacements(module);
        if (basePackages.length == 0 && replacements.isEmpty()) {
            return;
        }
        var plan = replacements.isEmpty() ? null : new TestBeanReplacements(container, module.getName(), replacements);
        var sources = new ArrayList<PluginCodeSource>();
        if (source != null) {
            sources.add(source);
            if (testBoot != null && source.isDirectory()) {
                testBoot.testModuleCodeSources(module).stream()
                        .filter(extra -> !extra.path().equals(source.path())).forEach(sources::add);
            }
        }
        var scanSources = List.copyOf(sources);
        container.testModuleScanSources = scanSources.size() > 1 ? scanSources : List.of();
        new ComponentScanner(container, plan).scanOwnedSources(scanSources, module.getClassLoader(),
                "Module '" + scanOwnerName(module.getName()) + "'", basePackages);
    }

    void scanExternalComponentsFromSource(@Nullable PluginCodeSource source, ClassLoader owner, String basePackage) {
        new ComponentScanner(container).scanOwnedSources(source == null ? List.of() : List.of(source), owner,
                "Plugin '" + scanOwnerName("external plugin") + "'", basePackage);
    }

    private String scanOwnerName(String fallback) {
        return container.displayName == null ? fallback : container.displayName;
    }

    void processConfigurationClass(Class<?> configClass) {
        ComponentScan merged = MergedAnnotationResolver.find(configClass, ComponentScan.class);
        if (merged == null) {
            return;
        }
        LinkedHashSet<String> basePackages = new LinkedHashSet<>();
        basePackages.addAll(Arrays.asList(merged.value()));
        basePackages.addAll(Arrays.asList(merged.basePackages()));
        for (Class<?> markerClass : merged.basePackageClasses()) {
            // Class.getPackage() is null for an array type/primitive/void -- skip rather than
            // fold a null entry into the scan set (T-03-31).
            Package markerPackage = markerClass.getPackage();
            if (markerPackage != null) {
                basePackages.add(markerPackage.getName());
            }
        }
        if (basePackages.isEmpty()) {
            // Default to the package of the configuration class, exactly as before.
            basePackages.add(configClass.getPackage().getName());
        }
        var sources = container.testModuleScanSources;
        if (sources.stream().noneMatch(source -> source.defines(configClass))) {
            var source = PluginCodeSource.resolve(configClass);
            sources = source == null ? List.of() : List.of(source);
        }
        new ComponentScanner(container).scanSources(sources, configClass.getClassLoader(),
                scanOwnerName(configClass.getName()), basePackages.toArray(String[]::new));
    }
}
