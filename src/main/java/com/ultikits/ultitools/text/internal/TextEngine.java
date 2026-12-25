package com.ultikits.ultitools.text.internal;

import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import java.io.IOException;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.translation.GlobalTranslator;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Framework-owned registry and rendering engine. */
@ApiStatus.Internal
public final class TextEngine implements AutoCloseable {
    private final ConcurrentMap<String, Published> published = new ConcurrentHashMap<>();
    // One opaque token covers nested message keys across namespaces without retaining old owners.
    private volatile Object catalogueVersion = new Object();
    private final LocaleResolver resolver;
    private final MessageRenderer renderer;
    private final UltiToolsTranslator translator;
    private final CatalogueLoader loader;
    private final Logger logger;
    private List<String> startupDiagnostics = List.of();

    /**
     * A read-only preparation result: constructing it neither registers nor writes anything.
     * @param pluginName the unnormalized catalogue owner name, used in diagnostics
     * @param codeSource the owner's resource source, never a shared-loader lookup
     * @param overrideDirectory the operator-owned messages directory
     * @param loaded parsed shipped resources and deferred diagnostics
     */
    @ApiStatus.Internal
    public record Prepared(String pluginName, @Nullable URL codeSource, Path overrideDirectory,
            CatalogueLoader.Loaded loaded) { }

    /** Creates an engine over the current locale configuration. */
    public TextEngine(LocaleResolver resolver, Logger logger) {
        this(resolver, logger, new CatalogueLoader());
    }

    /** Publishes the framework catalogue, deferring diagnostics until locale initialization. */
    public TextEngine(LocaleResolver resolver, Logger logger, @Nullable URL codeSource, Path overrideDirectory) {
        this(resolver, logger, new FrameworkCatalogueSource(codeSource, overrideDirectory), new CatalogueLoader());
    }

    TextEngine(LocaleResolver resolver, Logger logger, CatalogueLoader loader) {
        this(resolver, logger, null, loader);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private TextEngine(LocaleResolver resolver, Logger logger, @Nullable FrameworkCatalogueSource source,
            CatalogueLoader loader) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.loader = Objects.requireNonNull(loader, "loader");
        this.renderer = new MessageRenderer(this::catalogue, resolver, logger);
        this.translator = new UltiToolsTranslator(this, renderer);
        if (source != null) {
            CatalogueLoader.Loaded loaded = loader.withOverrides(
                    loader.load(MessageKey.FRAMEWORK_NAMESPACE, Locale.ENGLISH, source.codeSource()),
                    source.overrideDirectory());
            publishPrepared(new Prepared("UltiTools framework", source.codeSource(), source.overrideDirectory(), loaded),
                    this);
            startupDiagnostics = new ArrayList<>(loaded.diagnostics());
            try {
                startupDiagnostics.addAll(loader.writeReferences(loaded, source.overrideDirectory()));
            } catch (RuntimeException failure) {
                startupDiagnostics.add("Could not refresh message references for UltiTools framework: " + failure);
            }
        }
        GlobalTranslator.translator().addSource(translator);
    }

    UltiToolsTranslator translator() { return translator; }

    /** Returns the current fallback locale for the retained legacy-language seam. */
    public Locale fallback() { return resolver.fallback(); }

    /** Refreshes the locale snapshot, reports its fallback choice, and drains startup diagnostics once. */
    public synchronized void reloadLocaleConfiguration() {
        if (resolver instanceof ConfiguredLocaleResolver configured) {
            configured.reload();
            Locale fallback = configured.fallback();
            Text selection = configured.automaticZone().<Text>map(zone -> Text.of(FrameworkKeys.FALLBACK_TIME_ZONE,
                    Arg.string("language", fallback.toLanguageTag()), Arg.string("zone", zone.getId())))
                    .orElseGet(() -> Text.of(FrameworkKeys.FALLBACK_CONFIGURED,
                            Arg.string("language", fallback.toLanguageTag())));
            logger.info(PlainTextComponentSerializer.plainText().serialize(renderer.render(selection, fallback)));
        }
        flushStartupDiagnostics();
    }

    /**
     * Logs pending catalogue warnings once, even if startup cannot initialize the fallback locale.
     * @since 7.6.0
     */
    public synchronized void flushStartupDiagnostics() {
        List<String> pending = startupDiagnostics;
        startupDiagnostics = List.of();
        pending.forEach(logger::warning);
    }

    /** Returns a namespace-bound view; lookups always use the latest published snapshot. */
    public Messages messagesFor(String namespace) {
        return new ModuleMessages(namespace, this, renderer, resolver);
    }

    /** Parses a module's resources without logging, publishing or changing the filesystem. */
    public Prepared prepare(String namespace, String pluginName, @Nullable URL codeSource,
            Path overrideDirectory, Locale sourceLocale) {
        checkModulePreparation(namespace, pluginName);
        return prepareCatalogue(namespace, pluginName, codeSource, overrideDirectory, sourceLocale, false);
    }

    /** Prepares resources using plugin.yml's optional source-language, defaulting to English. */
    public Prepared prepare(String namespace, String pluginName, @Nullable URL codeSource,
            Path overrideDirectory, @Nullable String sourceLanguage) {
        checkModulePreparation(namespace, pluginName);
        return prepareCatalogue(namespace, pluginName, codeSource, overrideDirectory, sourceLanguage, false);
    }

    /** Prepares a catalogue only if the external plugin's own JAR supplies a recognized locale file. */
    public @Nullable Prepared prepareExternal(String pluginName, @Nullable URL codeSource, Path overrideDirectory) {
        CatalogueLoader.ExternalSource source;
        try {
            source = loader.inspectExternal(codeSource);
        } catch (IOException unreadable) {
            logger.log(Level.WARNING, "Could not inspect the message catalogue of external plugin '" + pluginName + "'", unreadable);
            return null;
        }
        if (source == null) {
            return null;
        }
        Prepared prepared = prepareCatalogue(MessageKey.namespaceFor(pluginName), pluginName,
                codeSource, overrideDirectory, source.sourceLanguage(), true);
        return source.descriptorProblem() == null ? prepared : new Prepared(pluginName, codeSource, overrideDirectory,
                withDiagnostic(prepared.loaded(), catalogueOwner(pluginName, true) + " has " + source.descriptorProblem()
                        + "; using en as the source language of its messages"));
    }

    private void checkModulePreparation(String namespace, String pluginName) {
        if (MessageKey.FRAMEWORK_NAMESPACE.equals(namespace)) {
            throw conflict(namespace, pluginName, "UltiTools framework");
        }
        checkNamespace(namespace, pluginName);
    }

    private Prepared prepareCatalogue(String namespace, String pluginName, @Nullable URL codeSource,
            Path overrideDirectory, @Nullable String sourceLanguage, boolean external) {
        var parsed = sourceLanguage == null ? Optional.<Locale>empty() : LocaleNames.parse(sourceLanguage);
        Prepared prepared = prepareCatalogue(namespace, pluginName, codeSource, overrideDirectory,
                parsed.orElse(Locale.ENGLISH), external);
        if (sourceLanguage == null || parsed.isPresent()) {
            return prepared;
        }
        return new Prepared(pluginName, codeSource, overrideDirectory, withDiagnostic(prepared.loaded(),
                catalogueOwner(pluginName, external) + " has invalid source-language '" + sourceLanguage + "'; using en"));
    }

    private Prepared prepareCatalogue(String namespace, String pluginName, @Nullable URL codeSource,
            Path overrideDirectory, Locale sourceLocale, boolean external) {
        CatalogueLoader.Loaded loaded = loader.load(namespace, sourceLocale, codeSource, external);
        if (!loaded.catalogue().hasLocale(sourceLocale)) {
            loaded = withDiagnostic(loaded, catalogueOwner(pluginName, external)
                    + " has no shipped messages catalogue for source language '" + sourceLocale.toLanguageTag() + "'");
        }
        return new Prepared(pluginName, codeSource, overrideDirectory, loader.withOverrides(loaded, overrideDirectory));
    }

    private static String catalogueOwner(String pluginName, boolean external) {
        return (external ? "External plugin" : "Module") + " '" + pluginName + "'";
    }

    private static CatalogueLoader.Loaded withDiagnostic(CatalogueLoader.Loaded loaded, String message) {
        List<String> diagnostics = new ArrayList<>(loaded.diagnostics());
        diagnostics.add(message);
        return new CatalogueLoader.Loaded(loaded.catalogue(), diagnostics, loaded.shippedFiles());
    }

    /** Publishes accepted module resources, retaining the prior owner until activation succeeds or rolls back. */
    public synchronized void publish(Prepared prepared, Object owner) {
        if (publishPrepared(prepared, owner)) {
            prepared.loaded().diagnostics().forEach(logger::warning);
        }
    }

    private boolean publishPrepared(Prepared prepared, Object owner) {
        String namespace = prepared.loaded().catalogue().namespace();
        checkNamespace(namespace, prepared.pluginName());
        Published current = published.get(namespace);
        if (current != null && ownedBy(current, owner)) {
            return false;
        }
        publishSnapshot(namespace, new Published(Objects.requireNonNull(owner, "owner"), prepared.pluginName(),
                prepared.loaded().catalogue(), prepared, current));
        return true;
    }

    /** Writes a successfully activated module's reference files if it still owns the publication. */
    @ApiStatus.Internal
    public synchronized void writeModuleReferences(String namespace, Object owner) {
        Published current = published.get(namespace);
        if (current != null && ownedBy(current, owner) && current.prepared() != null) {
            refreshReferences(current.prepared(), "module '" + current.pluginName() + "'");
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void refreshReferences(Prepared prepared, String ownerDescription) {
        try {
            loader.writeReferences(prepared.loaded(), prepared.overrideDirectory()).forEach(logger::warning);
        } catch (RuntimeException failure) {
            logger.log(Level.WARNING, "Could not refresh message references for " + ownerDescription, failure);
        }
    }

    /** Claims an exclusive namespace before bean creation, without writing any files. */
    public synchronized ExternalCatalogue publishExternal(Prepared prepared) {
        String namespace = prepared.loaded().catalogue().namespace();
        String pluginName = prepared.pluginName();
        if (MessageKey.FRAMEWORK_NAMESPACE.equals(namespace)) {
            throw externalConflict(namespace, pluginName, "the UltiTools framework");
        }
        Published current = published.get(namespace);
        if (current != null) {
            String kind = current.owner() instanceof ExternalCatalogue ? "external plugin" : "module";
            throw externalConflict(namespace, pluginName, kind + " '" + current.pluginName() + "'");
        }
        var owner = new ExternalCatalogue(namespace);
        publishSnapshot(namespace, new Published(owner, pluginName, prepared.loaded().catalogue(), prepared, null));
        return owner;
    }

    /** Lifecycle handle for one external publication; a stale handle never acts on a newer owner. */
    @ApiStatus.Internal
    public final class ExternalCatalogue {
        private final String namespace;

        private ExternalCatalogue(String namespace) {
            this.namespace = namespace;
        }

        /** Writes framework-owned reference files after external registration succeeds. */
        public void writeReferences() {
            synchronized (TextEngine.this) {
                Published current = published.get(namespace);
                if (current == null || !ownedBy(current, this)) {
                    return;
                }
                Prepared prepared = Objects.requireNonNull(current.prepared());
                prepared.loaded().diagnostics().forEach(logger::warning);
                refreshReferences(prepared, "external plugin '" + current.pluginName() + "'");
            }
        }

        /** Reloads this publication only while it still owns the namespace. */
        public void reload() {
            synchronized (TextEngine.this) {
                Published current = published.get(namespace);
                if (current != null && ownedBy(current, this)) {
                    reloadOverrides(current);
                }
            }
        }

        /** Withdraws this publication without changing files on disk. */
        public void withdraw() {
            TextEngine.this.withdraw(namespace, this);
        }
    }

    /** Atomically publishes a prebuilt immutable catalogue, used by framework-internal fixtures. */
    public synchronized void publish(Catalogue catalogue, Object owner) {
        Published current = published.get(catalogue.namespace());
        Published previous = current != null && ownedBy(current, owner) ? current.previous() : current;
        publishSnapshot(catalogue.namespace(), new Published(Objects.requireNonNull(owner, "owner"),
                catalogue.namespace(), catalogue, null, previous));
    }

    Object catalogueVersion() { return catalogueVersion; }

    private void publishSnapshot(String namespace, @Nullable Published snapshot) {
        if (snapshot == null) { published.remove(namespace); }
        else { published.put(namespace, snapshot); }
        catalogueVersion = new Object();
    }

    /** Withdraws an unloading owner, including any retained snapshot of a successfully superseded copy. */
    public synchronized void withdraw(String namespace, Object owner) {
        Published current = published.get(namespace);
        if (current == null) { return; }
        if (ownedBy(current, owner)) {
            publishSnapshot(namespace, null);
        } else {
            published.put(namespace, current.withPrevious(removePreviousOwner(current.previous(), owner)));
        }
    }

    /** Restores the prior catalogue only while the failed instance still owns the current publication. */
    public synchronized void rollback(String namespace, Object owner) {
        Published current = published.get(namespace);
        if (current != null && ownedBy(current, owner)) {
            publishSnapshot(namespace, current.previous());
        }
    }

    private static boolean ownedBy(Published current, Object owner) {
        return current.owner() == owner; // NOPMD - Only the publishing instance owns this registration.
    }

    private static @Nullable Published removePreviousOwner(@Nullable Published current, Object owner) {
        if (current == null) {
            return null;
        }
        if (ownedBy(current, owner)) {
            return removePreviousOwner(current.previous(), owner);
        }
        return current.withPrevious(removePreviousOwner(current.previous(), owner));
    }

    /** Reloads a prepared catalogue by replacing the entire immutable snapshot. */
    public synchronized void reloadOverrides(String namespace) {
        reloadOverrides(published.get(namespace));
    }

    private void reloadOverrides(@Nullable Published current) {
        if (current == null || current.prepared() == null) {
            return;
        }
        Prepared prepared = current.prepared();
        String namespace = current.catalogue().namespace();
        boolean external = current.owner() instanceof ExternalCatalogue;
        CatalogueLoader.Loaded loaded = loader.withOverrides(
                loader.load(namespace, current.catalogue().sourceLocale(), prepared.codeSource(), external),
                prepared.overrideDirectory());
        publishSnapshot(namespace, new Published(current.owner(), current.pluginName(), loaded.catalogue(), prepared,
                current.previous()));
        loaded.diagnostics().forEach(logger::warning);
    }

    @Nullable Catalogue catalogue(String namespace) {
        Published current = published.get(namespace);
        return current == null ? null : current.catalogue();
    }

    private void checkNamespace(String namespace, String pluginName) {
        Published current = published.get(namespace);
        if (current == null) {
            return;
        }
        if (current.owner() instanceof ExternalCatalogue) {
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Module '" + pluginName + "' cannot use message namespace '" + namespace
                            + "': it is already used by external plugin '" + current.pluginName() + "'");
        }
        if (!current.pluginName().equals(pluginName)) {
            throw conflict(namespace, pluginName, current.pluginName());
        }
    }

    /** Builds the connection refusal for an already-occupied external message namespace. */
    public static PluginModuleException externalConflict(String namespace, String pluginName, String existing) {
        return new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                "External plugin '" + pluginName + "' cannot use message namespace '" + namespace
                        + "': it is already used by " + existing);
    }

    private static PluginModuleException conflict(String namespace, String pluginName, String existing) {
        return new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                "Module '" + pluginName + "' and '" + existing + "' share message namespace '" + namespace + "'");
    }

    @Override
    @PreDestroy
    public void close() {
        GlobalTranslator.translator().removeSource(translator);
        synchronized (this) {
            published.clear();
            catalogueVersion = new Object();
        }
    }

    private record FrameworkCatalogueSource(@Nullable URL codeSource, Path overrideDirectory) { }

    private record Published(Object owner, String pluginName, Catalogue catalogue, @Nullable Prepared prepared,
            @Nullable Published previous) {
        Published withPrevious(@Nullable Published snapshot) {
            return new Published(owner, pluginName, catalogue, prepared, snapshot);
        }
    }
}
