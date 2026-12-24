package com.ultikits.ultitools.testkit;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.api.parallel.Isolated;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.testkit.config.ConfigOverride;
import com.ultikits.ultitools.testkit.internal.InProcessExtension;

/**
 * Boots real UltiTools on one MockBukkit server per annotated Jupiter test class.
 * Use the framework's {@code @Autowired} on non-static test fields for beans from listed modules, and request
 * {@code ServerMock}, {@link com.ultikits.ultitools.testkit.log.CapturedLog} or
 * {@link com.ultikits.ultitools.testkit.data.StorageFaults} as a test or lifecycle method parameter. List all modules
 * and external plugins here: MockBukkit fires the Paper command registration event on its first command dispatch.
 * To replace a module dependency before assembly, declare a static method annotated with
 * {@link com.ultikits.ultitools.testkit.beans.ConfigureTestBeans} on the test class.
 * Tests needing bootstrap content channels must use real Paper instead.
 */
@ApiStatus.Experimental
@Inherited
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(InProcessExtension.class)
@Isolated
@Execution(ExecutionMode.SAME_THREAD)
public @interface UltiToolsTest {

    /** @return class-path modules, in registration order */
    Class<? extends UltiToolsPlugin>[] value() default {};

    /**
     * @return ordinary plugin main classes, in enable order after UltiTools and the listed modules;
     *         at least one module or external plugin must be listed
     */
    Class<? extends JavaPlugin>[] externalPlugins() default {};

    /** @return settings applied before the listed modules load, never to an existing server */
    ConfigOverride[] config() default {};

    /**
     * Declares additional compiled class directories whose contents are packaged into a listed
     * module's production JAR. Only the module's configured scan packages are searched for
     * components and entities. Undeclared sibling outputs are never searched.
     *
     * @return additional directories, identified by a class defined in each directory
     */
    ModuleCodeSource[] additionalModuleCodeSources() default {};

    /** Assigns a sibling class directory to one module in this test, not to the entire class path. */
    @Target({})
    @Retention(RetentionPolicy.RUNTIME)
    @interface ModuleCodeSource {
        /** @return the owning module, also listed in {@link UltiToolsTest#value()} */
        Class<? extends UltiToolsPlugin> module();

        /** @return a class defined in the extra compiled directory, not a dependency JAR or a test output */
        Class<?> marker();
    }
}
