package scripts;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.discovery.LauncherDiscoveryListeners;

/** Discover Surefire's default top-level suites, including the separate isolated run. */
final class DiscoverTests {
    private static final Pattern SUITE = Pattern.compile("(?:Test[^$]*|[^$]*(?:Test|Tests|TestCase))\\.class");

    public static void main(String[] args) throws IOException {
        Path root = Path.of("target/test-classes");
        var request = LauncherDiscoveryRequestBuilder.request()
                .listeners(LauncherDiscoveryListeners.abortOnFailure());
        // Classpath scanning can silently skip a class whose dependencies cannot load.
        try (var files = Files.walk(root)) {
            request.selectors(files.filter(path -> SUITE.matcher(path.getFileName().toString()).matches())
                    .map(root::relativize)
                    .map(path -> path.toString().replace('/', '.').replace('\\', '.'))
                    .map(name -> DiscoverySelectors.selectClass(name.substring(0, name.length() - ".class".length())))
                    .toList());
        }
        var plan = LauncherFactory.create().discover(request.build());
        var classes = plan.getRoots().stream().flatMap(engine -> plan.getChildren(engine).stream())
                .map(test -> (ClassSource) test.getSource().orElseThrow())
                .map(ClassSource::getClassName).sorted().toList();
        Files.writeString(Path.of("target/expected.json"), new Gson().toJson(classes));
    }
}
