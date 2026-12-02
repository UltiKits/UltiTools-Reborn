package com.ultikits.ultitools.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.external.AuthorHandlers;
import fixture.external.AuthorPluginBase;
import fixture.external.ExternalFixturePlugin;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventOwner;
import java.util.stream.Stream;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.description.modifier.Visibility;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.dynamic.scaffold.subclass.ConstructorStrategy;
import net.bytebuddy.implementation.MethodCall;
import net.kyori.adventure.key.Namespaced;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.TabCompleter;
import org.bukkit.command.TabExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginBase;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

@UltiToolsTest(externalPlugins = ExternalFixturePlugin.class)
public class ExternalPluginTypeInjectionTest {
    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The shared assertions also run against a plugin JAR.
    void pluginClassChainAndPluginInterfaceReceiveTheConnectingInstance(ServerMock server) {
        assertPluginTypes((ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture"));
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The shared assertions check each superinterface.
    void pluginSuperinterfacesReceiveTheAuthorsService(ServerMock server) {
        assertSuperinterfaces((ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture"), true);
    }

    public static void assertPluginTypes(ExternalFixturePlugin plugin) {
        // MockBukkit's generated runtime class is distinct from the descriptor's located main class.
        assertThat(plugin.getClass().getSuperclass()).isEqualTo(ExternalFixturePlugin.class);
        assertRecipients(plugin, plugin, plugin.getClass(), ExternalFixturePlugin.class, AuthorPluginBase.class,
                JavaPlugin.class, PluginBase.class, Plugin.class);
    }

    public static void assertSuperinterfaces(ExternalFixturePlugin plugin, boolean withService) {
        var component = UltiToolsAPI.getAdapter(plugin).getContext().getBean(AuthorHandlers.class);
        if (withService) {
            assertThat(component).as("the author's scanned service").isNotNull();
        } else {
            assertThat(component).isNull();
            var context = UltiToolsAPI.getAdapter(plugin).getContext();
            assertAll(
                    () -> assertThat(context.getBean(CommandExecutor.class)).isNull(),
                    () -> assertThat(context.getBean(TabExecutor.class)).isNull(),
                    () -> assertThat(context.getBean(TabCompleter.class)).isNull());
            assertRecipients(plugin, UltiTools.getInstance(), LifecycleEventOwner.class, Namespaced.class);
            return;
        }
        assertRecipients(plugin, component, CommandExecutor.class,
                TabExecutor.class, TabCompleter.class, LifecycleEventOwner.class, Namespaced.class);
    }

    private static void assertRecipients(ExternalFixturePlugin plugin, Object expected, Class<?>... types) {
        assertAll(Stream.of(types).map(type -> () -> assertInjection(plugin, type, expected)));
    }

    /** The generated runtime type cannot be named in source. Use its actual Class, not a generic parameter erased to Object. */
    private static void assertInjection(ExternalFixturePlugin plugin, Class<?> type, Object expected) throws Exception {
        var context = UltiToolsAPI.getAdapter(plugin).getContext();
        var receiver = new ByteBuddy().subclass(ConstructorValue.class, ConstructorStrategy.Default.NO_CONSTRUCTORS)
                .defineConstructor(Visibility.PUBLIC).withParameters(type)
                .intercept(MethodCall.invoke(ConstructorValue.class.getConstructor(Object.class)).withArgument(0))
                .defineField("fieldValue", type, Visibility.PUBLIC)
                .annotateField(AnnotationDescription.Builder.ofType(Autowired.class).build())
                // Define the probe locally: the MockBukkit loader has no backing JAR to search for its new name.
                .make().load(plugin.getClass().getClassLoader(),
                        ClassLoadingStrategy.Default.CHILD_FIRST).getLoaded();
        context.registerBean(receiver);
        assertAll(type.getName(),
                () -> assertThat(context.getBean(receiver).value).as("constructor: %s", type).isSameAs(expected),
                () -> {
                    // Exercise the required field even when constructor injection failed for this same type.
                    var instance = receiver.getConstructor(type).newInstance(new Object[]{null});
                    context.getAutowireCapableBeanFactory().autowireBean(instance);
                    assertThat(receiver.getField("fieldValue").get(instance)).as("field: %s", type).isSameAs(expected);
                });
    }

    public static class ConstructorValue {
        final Object value;

        public ConstructorValue(Object value) {
            this.value = value;
        }
    }
}
