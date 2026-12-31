package scripts;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/** Discover Surefire's default top-level suites, including the separate isolated run. */
final class DiscoverTests {
    public static void main(String[] args) throws IOException {
        var request = LauncherDiscoveryRequestBuilder.request()
                .selectors(DiscoverySelectors.selectClasspathRoots(Set.of(Path.of("target/test-classes"))))
                .filters(ClassNameFilter.includeClassNamePatterns("^(?:.*\\.)?(?:Test[^.$]*|[^.$]*(?:Test|Tests|TestCase))$"))
                .build();
        var plan = LauncherFactory.create().discover(request);
        var classes = plan.getRoots().stream().flatMap(root -> plan.getChildren(root).stream())
                .map(test -> (ClassSource) test.getSource().orElseThrow())
                .map(ClassSource::getClassName).sorted().toList();
        Files.writeString(Path.of("target/expected.json"), new Gson().toJson(classes));
    }
}
