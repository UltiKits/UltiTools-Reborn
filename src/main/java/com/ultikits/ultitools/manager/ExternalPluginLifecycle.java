package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.ModuleTexts;
import com.ultikits.ultitools.text.internal.TextEngine;

import java.net.URL;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;

import lombok.SneakyThrows;

final class ExternalPluginLifecycle {
    private final Supplier<SimpleContainer> parentContext;
    private final Predicate<JavaPlugin> isConnected;
    private final Supplier<ModuleLifecycle> lifecycle;

    ExternalPluginLifecycle(Supplier<SimpleContainer> parentContext, Predicate<JavaPlugin> isConnected,
            Supplier<ModuleLifecycle> lifecycle) {
        this.parentContext = parentContext;
        this.isConnected = isConnected;
        this.lifecycle = lifecycle;
    }

    static void rememberAssembly(PluginManager manager, HostAssembly assembly) {
        switch (assembly.host()) {
            case ModuleHost module -> manager.attachedModules.put(module.plugin(), assembly);
            case ExternalHost external -> {
                synchronized (manager.externalHosts) {
                    manager.externalHosts.put(external.adapter(), Optional.of(assembly));
                    manager.externalScanPackages = null;
                }
            }
        }
    }

    static List<HostAssembly> externalAssemblies(PluginManager manager) {
        synchronized (manager.externalHosts) {
            return manager.externalHosts.values().stream().flatMap(Optional::stream).toList();
        }
    }

    /** Returns the external plugins whose UltiTools connections have completed. */
    List<JavaPlugin> getConnectedExternalPlugins(PluginManager manager) {
        return externalAssemblies(manager).stream()
                .map(assembly -> ((ExternalHost) assembly.host()).adapter())
                .map(ExternalPluginAdapter::getJavaPlugin)
                .filter(isConnected)
                .sorted(Comparator.comparing(JavaPlugin::getName))
                .toList();
    }

    void registerExternal(PluginManager manager, ExternalPluginAdapter adapter, Class<?>[] additionalEntities) {
        if (manager.externalHosts.putIfAbsent(adapter, Optional.empty()) != null) {
            throw new IllegalStateException("External plugin adapter for " + adapter.getPluginName()
                    + " was already used; create a new ExternalPluginAdapter to connect again.");
        }
        try {
            var assembly = new HostAssembly(new ExternalHost(manager, adapter, additionalEntities), new SimpleContainer());
            bindExternalVersions(manager);
            assembly.attach();
        } catch (Exception | Error failure) {
            manager.startProblems.connectionFailed(adapter.getPluginName(), adapter.getVersion(), failure);
            throw failure;
        }
        manager.startProblems.connected(adapter.getPluginName());
    }

    private void bindExternalVersions(PluginManager manager) {
        SimpleContainer parent = parentContext.get();
        if (parent != null) {
            synchronized (manager.externalHosts) {
                String binding = "ultitools.internal.externalPluginVersions";
                if (!parent.containsBean(binding)) {
                    Supplier<Map<String, String>> versions = () -> connectedExternalVersions(manager);
                    parent.registerSupplier(binding, () -> versions);
                }
            }
        }
    }

    static @Nullable TextEngine.ExternalCatalogue registerExternalMessages(PluginManager manager, ExternalPluginAdapter adapter,
            SimpleContainer context, @Nullable SimpleContainer parent, @Nullable PluginCodeSource source,
            RegistrationLedger lifetime, Consumer<ModuleTexts> configTexts) {
        TextEngine engine = parent == null ? null : parent.getBean(TextEngine.class);
        if (engine == null) {
            return null;
        }
        URL location;
        try {
            location = source == null ? null : source.path().toUri().toURL();
        } catch (java.net.MalformedURLException invalidSource) {
            throw new IllegalStateException(invalidSource);
        }
        var prepared = engine.prepareExternal(adapter.getPluginName(), location,
                adapter.getDataFolder().toPath().resolve("messages"));
        if (prepared == null) {
            return null;
        }
        String namespace = prepared.loaded().catalogue().namespace();
        // A module created through the legacy connector constructor has no TextEngine publication.
        for (UltiToolsPlugin module : manager.pluginList) {
            if (namespace.equals(MessageKey.namespaceFor(module.getPluginName()))) {
                throw TextEngine.externalConflict(namespace, adapter.getPluginName(), "module '" + module.getPluginName() + "'");
            }
        }
        var catalogue = engine.publishExternal(prepared);
        adapter.setMessageCatalogue(catalogue);
        lifetime.push("withdraw the message catalogue", adapter::withdrawMessages);
        context.registerSingleton(Messages.class.getName(), engine.messagesFor(namespace));
        configTexts.accept(new ModuleTexts(engine, prepared));
        return catalogue;
    }

    static Map<String, String> getConnectedExternalScanPackages(PluginManager manager) {
        synchronized (manager.externalHosts) {
            if (manager.externalScanPackages == null) {
                Map<String, String> scanPackages = new LinkedHashMap<>();
                for (HostAssembly assembly : externalAssemblies(manager)) {
                    ExternalPluginAdapter adapter = ((ExternalHost) assembly.host()).adapter();
                    scanPackages.put(adapter.getPluginName(), adapter.getScanPackage());
                }
                manager.externalScanPackages = Collections.unmodifiableMap(scanPackages);
            }
            return manager.externalScanPackages;
        }
    }

    private static Map<String, String> connectedExternalVersions(PluginManager manager) {
        Map<String, String> versions = new HashMap<>();
        for (HostAssembly assembly : externalAssemblies(manager)) {
            PluginHost host = assembly.host();
            versions.put(host.name(), host.version());
        }
        return versions;
    }

    @SneakyThrows
    void unregisterExternal(PluginManager manager, ExternalPluginAdapter adapter) {
        Throwable failure;
        try {
            failure = manager.detachExternal(adapter, null);
        } catch (Throwable unexpectedFailure) {
            lifecycle.get().logPluginUnregistrationFailure(adapter.getPluginName(), unexpectedFailure);
            throw unexpectedFailure;
        }
        if (failure != null) {
            throw failure;
        }
    }
}
