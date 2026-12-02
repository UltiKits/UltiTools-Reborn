package com.ultikits.ultitools.bootstrap;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.manager.ModuleJarAdmission;
import com.ultikits.ultitools.utils.ModuleFileTransactions;

/**
 * Internal handover from bootstrap to plugin enable; not an API for modules.
 * References and diagnostic snapshots never change. Transactions and admission retain the same
 * identity across both stages so load observation decides exactly the updates applied before load.
 */
@ApiStatus.Internal
public final class BootstrapResult {
    private final @Nullable ModuleFileTransactions transactions;
    private final ModuleJarAdmission admission;
    private final ModuleClassLoader classLoader;
    private final @Nullable IOException classPathFailure;
    private final Map<Path, Throwable> bootstrapFailures;
    private final int bootstrapsRun;
    private final ContributionRegistry contributions;
    private final ContributionLedger ledger;
    /** Absent on Paper; an empty blockers list denotes an in-process boot without content blockers. */
    private final @Nullable TestBootState testBoot;

    BootstrapResult(@Nullable ModuleFileTransactions transactions, ModuleJarAdmission admission, ModuleClassLoader classLoader,
                    @Nullable IOException classPathFailure, Map<Path, Throwable> failures, int bootstrapsRun,
                    ContributionRegistry contributions, ContributionLedger ledger) {
        this(transactions, admission, classLoader, classPathFailure, failures, bootstrapsRun, contributions, ledger, null);
    }

    BootstrapResult(@Nullable ModuleFileTransactions transactions, ModuleJarAdmission admission, ModuleClassLoader classLoader,
                    @Nullable IOException classPathFailure, Map<Path, Throwable> failures, int bootstrapsRun,
                    ContributionRegistry contributions, ContributionLedger ledger, @Nullable TestBootState testBoot) {
        this.transactions = transactions;
        this.admission = admission;
        this.classLoader = classLoader;
        this.classPathFailure = classPathFailure;
        this.bootstrapFailures = Collections.unmodifiableMap(new LinkedHashMap<>(failures));
        this.bootstrapsRun = bootstrapsRun;
        this.contributions = contributions;
        this.ledger = ledger;
        this.testBoot = testBoot;
    }

    /** Test-only preparation results and validated test configuration. */
    record TestBootState(List<String> blockers, Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements,
                         Map<Class<? extends UltiToolsPlugin>, List<PluginCodeSource>> additionalModuleCodeSources) {
        TestBootState {
            blockers = List.copyOf(blockers);
        }
    }

    /**
     * Returns the in-process replacement snapshot for exactly this module class, not another
     * module with the same name. Paper handovers always return an empty map.
     *
     * @param module the class being registered
     * @return the immutable replacement map keyed by dependency type
     */
    @ApiStatus.Internal
    public Map<Class<?>, Object> testBeanReplacements(Class<? extends UltiToolsPlugin> module) {
        return testBoot == null ? Map.of() : testBoot.replacements().getOrDefault(module, Map.of());
    }

    /** @return the additional class directories explicitly declared for this module's test boot */
    @ApiStatus.Internal
    public List<PluginCodeSource> testModuleCodeSources(Class<? extends UltiToolsPlugin> module) {
        return testBoot == null ? List.of() : testBoot.additionalModuleCodeSources().getOrDefault(module, List.of());
    }

    /** @return whether this handover came from the in-process test boot entry */
    public boolean isTestBoot() { return testBoot != null; }

    /**
     * @return the immutable list of modules that must be verified on a real Paper server;
     *         an empty list means no such block, not that preparation otherwise succeeded
     */
    public List<String> modulesRequiringRealServer() { return testBoot == null ? List.of() : testBoot.blockers(); }

    // A failed handover must not repeat filesystem work that may itself have caused the failure.
    static BootstrapResult failed(IOException failure) {
        ModuleJarAdmission admission = new ModuleJarAdmission();
        return new BootstrapResult(null, admission,
                ModuleClassLoader.create(new java.net.URL[0], BootstrapResult.class.getClassLoader()),
                failure, Collections.emptyMap(), 0, new ContributionRegistry(admission, Logger.getLogger("UltiTools")), ContributionLedger.EMPTY);
    }

    /**
     * @return the original transactions, for post-load observation and delayed translated reports
     * @throws IllegalStateException if preparation failed before transactions could be created or
     *         test preparation was blocked by an explicit module refusal or content that needs a real Paper server
     */
    public ModuleFileTransactions transactions() {
        if (transactions == null) {
            if (!modulesRequiringRealServer().isEmpty()) {
                throw new IllegalStateException("Verify bootstrap content on a real Paper server for: "
                        + String.join(", ", modulesRequiringRealServer()));
            }
            throw new IllegalStateException("Module transactions are unavailable after bootstrap failure", classPathFailure);
        }
        return transactions;
    }

    /** @return this start's admission decisions, shared with discovery */
    public ModuleJarAdmission admission() { return admission; }

    /** @return this start's shared module class loader, already closed if a test boot is blocked by
     *          an explicit module refusal or by content that requires real Paper */
    public ModuleClassLoader classLoader() { return classLoader; }

    /** @return a preparation failure (including an explicit class-directory module refusal in test boot),
     *          or {@code null} */
    public @Nullable IOException classPathFailure() { return classPathFailure; }

    /** @return an immutable snapshot of early-hook failures keyed by JAR in filename order,
     *          followed by any explicit class-directory failures in input order */
    public Map<Path, Throwable> bootstrapFailures() { return bootstrapFailures; }

    /** @return the number of declared hooks attempted, including failed hooks */
    public int bootstrapsRun() { return bootstrapsRun; }

    ContributionRegistry contributions() { return contributions; }

    ContributionLedger ledger() { return ledger; }

    /** Marks the start of enable, after which failed reload callbacks cannot refuse a running module. */
    public void beginEnable() {
        contributions().beginEnable();
    }

    /**
     * Emits the enable-time custom content report after the server language is initialized.
     *
     * @param logger the runtime console logger
     */
    public void reportContent(Logger logger) {
        BootstrapContentReport.enabled(contributions(), ledger(), logger);
    }
}
