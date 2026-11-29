package fixture.classpathboot;

import java.util.List;

import com.ultikits.ultitools.bootstrap.ModuleBootstrap;
import com.ultikits.ultitools.bootstrap.ModuleBootstrapContext;

import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.key.Key;

/** A module hook written against the public bootstrap API only. */
public final class ClasspathProbeBootstrap implements ModuleBootstrap {
    @Override
    public void bootstrap(ModuleBootstrapContext context) {
        context.logger().info("Bootstrap source: " + context.moduleJar());
        if ("ClasspathPack".equals(context.moduleName())) {
            context.datapacks().embedded("classpath-probe");
        } else if (!"WithoutContent".equals(context.moduleName())) {
            context.tags().addToTag(RegistryKey.ITEM, Key.key("minecraft:planks"),
                    List.of(Key.key("minecraft:oak_planks")));
        }
    }
}
