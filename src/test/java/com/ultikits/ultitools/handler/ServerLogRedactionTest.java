package com.ultikits.ultitools.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.async.StubAsyncLoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.ConfigurationSource;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.config.xml.XmlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/**
 * The server's own {@code issued server command} line in a private Log4j context, configured like Paper's: the root
 * logger writes to a file through an asynchronous appender. The registry is used as a module or an external plugin
 * uses it.
 */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ServerLogRedactionTest {

    private static final String PLAYER = "net.minecraft.server.network.ServerGamePacketListenerImpl";
    private static final String SIGN = "net.minecraft.world.level.block.entity.SignBlockEntity";
    private static final String FORMAT = "{} issued server command: {}";
    private static final String ROOT_LOGGER = "<Root level=\"info\"><AppenderRef ref=\"Async\"/></Root>";

    @TempDir
    private Path logs;

    private final SensitiveCommandRegistry registry = new SensitiveCommandRegistry();
    private final CollectingAppender otherPlugin = new CollectingAppender();
    private LoggerContext context;

    @BeforeEach
    void startServerLog() {
        context = new LoggerContext("server");
        context.start(configuration("latest.log", ROOT_LOGGER));
        attachOtherPlugin();
        registry.register("login", "example:register");
    }

    @AfterEach
    void stopServerLog() {
        ServerLogRedaction.uninstall();
        context.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = {PLAYER, SIGN})
    void registeredCommandIsRedactedForEveryAppender(String loggerName) throws IOException {
        assertThat(ServerLogRedaction.install(() -> context, registry)).isTrue();
        long before = System.currentTimeMillis();

        context.getLogger(loggerName).info(FORMAT, "Steve", "/login hunter2");

        LogEvent seen = otherPlugin.only();
        assertThat(seen.getMessage().getFormattedMessage()).isEqualTo("Steve issued server command: /login ***");
        assertThat(seen.getMessage().getParameters()).as("parameters another appender could read").isNullOrEmpty();
        assertThat(seen.getLevel()).isEqualTo(Level.INFO);
        assertThat(seen.getLoggerName()).isEqualTo(loggerName);
        assertThat(seen.getThreadName()).isEqualTo(Thread.currentThread().getName());
        assertThat(seen.getTimeMillis()).isBetween(before, System.currentTimeMillis());
        assertThat(written("latest.log")).containsExactly("INFO Steve issued server command: /login ***");
    }

    @Test
    void theLineIsRecognizedWhenItIsNotParameterized() {
        ServerLogRedaction.install(() -> context, registry);

        context.getLogger(PLAYER).info("Steve issued server command: /example:REGISTER a b");

        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: /example:REGISTER ***");
    }

    @Test
    void everythingElseIsLoggedAsBefore() {
        ServerLogRedaction.install(() -> context, registry);
        Logger player = context.getLogger(PLAYER);

        player.info(FORMAT, "Steve", "/loginfo hunter2");
        player.info(FORMAT, "Steve", "/login");
        player.warn("{} lost connection: /login hunter2", "Steve");
        context.getLogger("example.OtherPlugin").info(FORMAT, "Steve", "/login hunter2");

        assertThat(otherPlugin.texts()).containsExactly(
                "Steve issued server command: /loginfo hunter2",
                "Steve issued server command: /login",
                "Steve lost connection: /login hunter2",
                "Steve issued server command: /login hunter2");
        assertThat(otherPlugin.events.getFirst().getMessage().getParameters())
                .containsExactly("Steve", "/loginfo hunter2");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/msg Alex type /login to get in, then meet me at 100 64",
            "/ban Alex told people to use \"/register name\" on another server",
            "/execute as @s run say use /login hunter2"})
    void aCommandThatOnlyMentionsARegisteredOneIsKeptWhole(String command) {
        ServerLogRedaction.install(() -> context, registry);

        context.getLogger(PLAYER).info(FORMAT, "Steve", command);

        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: " + command);
        assertThat(otherPlugin.only().getMessage().getParameters()).containsExactly("Steve", command);
    }

    @ParameterizedTest
    @CsvSource({
            "/example:login hunter2, /example:login ***",
            "/LOGIN hunter2 /login again, /LOGIN ***",
            "/l hunter2, /l ***",
            "/execute as @s run login hunter2, /execute as @s run login ***",
            "/minecraft:execute as @s run example:l hunter2, /minecraft:execute as @s run example:l ***"})
    void everySpellingThatRunsARegisteredCommandIsRedacted(String typed, String logged) {
        registry.register("l");
        ServerLogRedaction.install(() -> context, registry);

        context.getLogger(PLAYER).info(FORMAT, "Steve", typed);

        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: " + logged);
    }

    @Test
    void aFailureToFindTheServerLogIsOneWarning() throws ReflectiveOperationException {
        List<LogRecord> warnings = captureWarnings();

        assertThat(ServerLogRedaction.install(() -> {
            throw new NoClassDefFoundError("org/apache/logging/log4j/core/LoggerContext");
        }, registry)).isFalse();

        assertThat(ServerLogRedaction.isInstalled()).isFalse();
        assertThat(warnings).singleElement().satisfies(warning -> assertThat(warning.getMessage())
                .startsWith("Could not redact registered commands in the server log: "));
    }

    @Test
    void registrationAppliesToLinesLoggedAfterIt() {
        ServerLogRedaction.install(() -> context, registry);
        Logger player = context.getLogger(PLAYER);

        player.info(FORMAT, "Steve", "/pin 1234");
        registry.register("pin");
        player.info(FORMAT, "Steve", "/pin 1234");

        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: /pin 1234",
                "Steve issued server command: /pin ***");
    }

    @Test
    void uninstallRestoresTheConfigurationEvenAfterRepeatedInstalls() {
        LoggerConfig root = context.getConfiguration().getRootLogger();
        var original = root.getLogEventFactory();
        int loggers = context.getConfiguration().getLoggers().size();

        ServerLogRedaction.install(() -> context, registry);
        var installed = root.getLogEventFactory();
        ServerLogRedaction.install(() -> context, registry);
        assertThat(root.getLogEventFactory()).as("not wrapped twice").isSameAs(installed).isNotSameAs(original);

        ServerLogRedaction.uninstall();

        assertThat(root.getLogEventFactory()).isSameAs(original);
        assertThat(context.getConfiguration().getLoggers()).hasSize(loggers);
        context.getLogger(PLAYER).info(FORMAT, "Steve", "/login hunter2");
        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: /login hunter2");
        context.setConfiguration(configuration("later.log", ROOT_LOGGER));
        assertThat(context.getConfiguration().getRootLogger().getLogEventFactory())
                .as("a later configuration is left alone").isSameAs(original);
    }

    @Test
    void aNewConfigurationIsRedactedToo() throws IOException {
        ServerLogRedaction.install(() -> context, registry);

        context.setConfiguration(configuration("custom.log", """
                <Logger name="net.minecraft.server.network" level="info" additivity="false">
                  <AppenderRef ref="Async"/>
                </Logger>""" + ROOT_LOGGER));
        context.getLogger(PLAYER).info(FORMAT, "Steve", "/login hunter2");
        context.getLogger(SIGN).info(FORMAT, "Alex", "/login hunter3");

        assertThat(written("custom.log")).containsExactly("INFO Steve issued server command: /login ***",
                "INFO Alex issued server command: /login ***");
        Configuration custom = context.getConfiguration();
        var own = custom.getLoggerConfig(PLAYER);
        ServerLogRedaction.uninstall();
        assertThat(own.getLogEventFactory()).isSameAs(new LoggerConfig().getLogEventFactory());
        assertThat(custom.getRootLogger().getLogEventFactory()).isSameAs(own.getLogEventFactory());
    }

    @Test
    void aMoreSpecificLoggerAddedWhileRunningIsRedactedToo() {
        ServerLogRedaction.install(() -> context, registry);

        context.getConfiguration().addLogger("net.minecraft", new LoggerConfig("net.minecraft", Level.DEBUG, true));
        context.updateLoggers();
        context.getLogger(PLAYER).info(FORMAT, "Steve", "/login hunter2");

        assertThat(otherPlugin.texts()).containsExactly("Steve issued server command: /login ***");
    }

    @Test
    void anAsynchronousContextLogsAsBeforeAndWarnsOnce() throws ReflectiveOperationException {
        List<LogRecord> warnings = captureWarnings();
        LoggerContext asynchronous = new StubAsyncLoggerContext("async");

        assertThat(ServerLogRedaction.install(() -> asynchronous, registry)).isFalse();
        assertThat(ServerLogRedaction.install(() -> asynchronous, registry)).isFalse();

        assertThat(ServerLogRedaction.isInstalled()).isFalse();
        assertThat(warnings).singleElement().satisfies(warning -> assertThat(warning.getMessage())
                .startsWith("Could not redact registered commands in the server log: "));
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // the warning is limited to one per server run
    private static List<LogRecord> captureWarnings() throws ReflectiveOperationException {
        List<LogRecord> warnings = new ArrayList<>();
        var logger = java.util.logging.Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new RecordingHandler(warnings));
        TestHelper.mockUltiToolsInstance(plugin -> lenient().when(plugin.getLogger()).thenReturn(logger));
        var warned = ServerLogRedaction.class.getDeclaredField("failureWarned");
        warned.setAccessible(true);
        warned.set(null, false);
        return warnings;
    }

    private void attachOtherPlugin() {
        otherPlugin.start();
        context.getConfiguration().getRootLogger().addAppender(otherPlugin, null, null);
        context.updateLoggers();
    }

    private Configuration configuration(String file, String loggers) {
        String xml = """
                <Configuration status="ERROR" shutdownHook="disable">
                  <Appenders>
                    <File name="File" fileName="%s"><PatternLayout pattern="%%level %%msg{nolookups}%%n"/></File>
                    <Async name="Async"><AppenderRef ref="File"/></Async>
                  </Appenders>
                  <Loggers>%s</Loggers>
                </Configuration>""".formatted(logs.resolve(file).toUri().getPath(), loggers);
        try {
            return new XmlConfiguration(context, new ConfigurationSource(
                    new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Stops the current configuration, which flushes its asynchronous appender, and reads the file. */
    private List<String> written(String file) throws IOException {
        context.getConfiguration().getAppender("Async").stop();
        return Files.readAllLines(logs.resolve(file));
    }

    private static final class CollectingAppender extends AbstractAppender {

        private final List<LogEvent> events = new ArrayList<>();

        CollectingAppender() {
            super("OtherPlugin", null, null, true, Property.EMPTY_ARRAY);
        }

        @Override
        public void append(LogEvent event) {
            events.add(event.toImmutable());
        }

        LogEvent only() {
            assertThat(events).hasSize(1);
            return events.getFirst();
        }

        List<String> texts() {
            return events.stream().map(event -> event.getMessage().getFormattedMessage()).toList();
        }
    }

    private static final class RecordingHandler extends Handler {

        private final List<LogRecord> records;

        RecordingHandler(List<LogRecord> records) {
            this.records = records;
        }

        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
            // nothing buffered
        }

        @Override
        public void close() {
            // nothing to release
        }
    }
}
