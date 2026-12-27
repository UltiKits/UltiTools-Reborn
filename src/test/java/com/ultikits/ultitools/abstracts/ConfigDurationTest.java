package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.durationconfig.HomeSettings;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.BareNumber;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConversionException;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/** A {@link Duration} setting is one short text in the file, such as {@code 5m} or {@code 1h30m}. */
class ConfigDurationTest {
    @TempDir Path directory;
    private Path file;
    private UltiToolsPlugin plugin;

    private ConfigWarningCapture log;

    @BeforeEach
    void setUp() {
        log = ConfigWarningCapture.install();
        file = directory.resolve("home.yml");
        plugin = Mockito.mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("Homes");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
    }

    @AfterEach
    void tearDown() {
        log.close();
    }

    @Test
    void theDefaultsAreWrittenAsUnitsAndReadBack() throws IOException {
        new HomeSettings().init(plugin);

        assertThat(Files.readString(file)).isEqualTo("""
                # Cooldown of /home, such as 30s or 5m
                cooldown: 5m
                # How often to back up, such as 30m or 1h30m
                backup-every: 1h30m
                tiers:
                  vip: 30s
                """);
        Files.writeString(file, "cooldown: 1d12h\nbackup-every: 2w\ntiers: {vip: 500ms}\n");
        HomeSettings settings = new HomeSettings();
        settings.init(plugin);
        assertThat(settings.cooldown).isEqualTo(Duration.ofHours(36));
        assertThat(settings.backupEvery).isEqualTo(Duration.ofDays(14));
        assertThat(settings.tiers).isEqualTo(Map.of("vip", Duration.ofMillis(500)));
    }

    @ParameterizedTest
    @CsvSource({"30, PT30S", "'\"30\"', PT30S", "0, PT0S", "0.5, PT0.5S", "1h, PT1H"})
    void aNumberFromAnOlderFileKeepsTheDeclaredUnitAndItsBytes(String written, Duration expected) throws IOException {
        String text = "# mine\r\ncooldown: " + written + "\r\nbackup-every: 1h\r\ntiers: {vip: 1s}\r\n";
        HomeSettings settings = load(text);
        assertThat(settings.cooldown).isEqualTo(expected);

        settings.save();
        settings.reload();
        settings.save();

        assertThat(settings.cooldown).isEqualTo(expected);
        assertThat(Files.readString(file)).isEqualTo(text);
        assertThat(log.messages()).isEmpty();
    }

    @Test
    void aChangeByTheModuleWritesTheUnitAndSurvivesAReload() throws IOException {
        HomeSettings settings = load("cooldown: 30\nbackup-every: 1h\ntiers: {}\n");
        settings.cooldown = Duration.ofMinutes(2);

        settings.reload();
        assertThat(settings.cooldown).isEqualTo(Duration.ofMinutes(2));
        settings.save();

        assertThat(Files.readString(file)).isEqualTo("cooldown: 2m\nbackup-every: 1h\ntiers: {}\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-PT1S", "PT0.0000015S"})
    void aLengthTheFileCannotHoldFailsTheSaveAndTheReloadAndKeepsTheFile(Duration length) throws IOException {
        String text = "cooldown: 30s\nbackup-every: 1h\ntiers: {}\n";
        HomeSettings settings = load(text);
        settings.cooldown = length;

        assertThatThrownBy(settings::save).hasMessageContainingAll("ULTI-5009", "cooldown");
        assertThatThrownBy(settings::reload).hasMessageContainingAll("ULTI-5009", "cooldown");
        assertThat(Files.readString(file)).isEqualTo(text);

        settings.cooldown = Duration.ofNanos(1_500_000).truncatedTo(ChronoUnit.MILLIS);
        settings.save();
        assertThat(Files.readString(file)).isEqualTo("cooldown: 1ms\nbackup-every: 1h\ntiers: {}\n");
    }

    @Test
    void aCommandDoesNotWriteOverALengthTheLoadCouldNotRead() throws IOException {
        String text = "cooldown: 30s\nbackup-every: 1h\ntiers: {vip: 5 minutes, mvp: 1s}\n";
        HomeSettings settings = load(text);
        settings.tiers.put("mvp", Duration.ofSeconds(2));

        assertThatThrownBy(() -> settings.saveOperatorChange("tiers"))
                .isInstanceOf(ConfigWriteRefusedException.class).hasMessageContaining("tiers.vip");
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "30 | Integer 30 | a number needs a unit, such as 30s or 5m",
        "'\"30\"' | text 30 | a number needs a unit, such as 30s or 5m",
        "-1 | Integer -1 | a duration cannot be negative",
        "5 minutes | text 5 minutes | write a number before each unit, largest unit first, such as 30s, 5m or 1h30m (units: w, d, h, m, s, ms)",
        "1h30 | text 1h30 | write a number before each unit, largest unit first, such as 30s, 5m or 1h30m (units: w, d, h, m, s, ms)",
        "1M | text 1M | write a number before each unit, largest unit first, such as 30s, 5m or 1h30m (units: w, d, h, m, s, ms)",
        "99999999999w | text 99999999999w | the duration is too long",
        "[5m] | a list [5m] | expected one text, such as 30s or 5m"})
    void anUnusableValueRunsOnTheDefaultAndTheWarningSaysHowToWriteIt(String written, String found, String reason) throws IOException {
        String text = "cooldown: 5m\nbackup-every: " + written + "\ntiers: {}\n";
        HomeSettings settings = load(text);

        assertThat(settings.backupEvery).isEqualTo(Duration.ofMinutes(90));
        assertThat(log.messages()).singleElement().asString().contains("ULTI-5024", "File 'home.yml', key 'backup-every', "
                + "declared as Duration: found " + found + " (reason: " + reason + ")", "using the declared default");
        settings.save();
        assertThat(Files.readString(file)).isEqualTo(text);

        Files.writeString(file, text.replace("backup-every: " + written, "backup-every: 2h"));
        settings.reload();
        assertThat(settings.backupEvery).isEqualTo(Duration.ofHours(2));
        Files.writeString(file, text);
        settings.reload();
        assertThat(settings.backupEvery).isEqualTo(Duration.ofMinutes(90));
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ~", " null"})
    void anEmptyValueRunsOnTheDefaultAndTheWarningSaysHowToWriteOne(String written) throws IOException {
        String text = "cooldown:" + written + "\nbackup-every: 2h\ntiers: {}\n";
        HomeSettings settings = load(text);

        assertThat(settings.cooldown).isEqualTo(Duration.ofMinutes(5));
        assertThat(log.messages()).singleElement().asString().contains("ULTI-5024", "File 'home.yml', key 'cooldown', "
                + "declared as Duration: no value (reason: write one, such as 30s or 5m)", "using the declared default");
        settings.save();
        assertThat(Files.readString(file)).isEqualTo(text);

        String emptied = "cooldown: 1h\nbackup-every:" + written + "\ntiers: {}\n";
        Files.writeString(file, emptied);
        settings.reload();
        settings.save();
        assertThat(settings.cooldown).isEqualTo(Duration.ofHours(1));
        assertThat(settings.backupEvery).isEqualTo(Duration.ofMinutes(90));
        assertThat(log.messages()).hasSize(2).last().asString().contains("key 'backup-every'", "no value");
        assertThat(Files.readString(file)).isEqualTo(emptied);
    }

    @Test
    void anEmptyValueStaysNullWhereTheDefaultIsNullAndForOtherTypes() throws IOException {
        String text = "expires:\nlimit:\n";
        Files.writeString(file, text);
        Optional settings = new Optional();
        settings.init(plugin);
        settings.reload();
        settings.save();

        assertThat(settings.expires).isNull();
        assertThat(settings.limit).isNull();
        assertThat(log.messages()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo(text);
        Files.writeString(file, "expires: 30\nlimit: 1\n");
        settings.reload();
        assertThat(settings.expires).isNull();
        assertThat(log.messages()).singleElement().asString().contains("expires", "a number needs a unit");
    }

    @Test
    void anOlderNumberCanCountTicksOrMilliseconds() throws IOException {
        String text = "ticks: 30\nmillis: 1500\n";
        Files.writeString(file, text);
        SmallUnits settings = new SmallUnits();
        settings.init(plugin);
        settings.save();

        assertThat(settings.ticks).isEqualTo(Duration.ofMillis(1500));
        assertThat(settings.millis).isEqualTo(Duration.ofMillis(1500));
        assertThat(log.messages()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    @Test
    void aWrongValueInAMapLeavesOutOnlyThatEntryAndTheUnitOfAnotherSettingDoesNotReachIt() throws IOException {
        HomeSettings settings = load("cooldown: 5m\nbackup-every: 0\ntiers: {vip: 30, mvp: 10s}\n");

        assertThat(settings.tiers).isEqualTo(Map.of("mvp", Duration.ofSeconds(10)));
        assertThat(settings.backupEvery).isZero();
        assertThat(log.messages()).singleElement().asString().contains("tiers.vip", "a number needs a unit");
    }

    @Test
    void aSecretSettingShowsNeitherItsValueNorItsReason() throws IOException {
        Files.writeString(file, "token-life: hunter2\n");
        new SecretLife().init(plugin);

        assertThat(log.messages()).singleElement().asString().contains("token-life", "<redacted>").doesNotContain("hunter2");
    }

    @ParameterizedTest
    @ValueSource(classes = {OnANumber.class, OnAList.class, OnAComponent.class})
    void aUnitForBareNumbersIsRefusedWhereItWouldNotApply(Class<? extends AbstractConfigEntity> type) throws Exception {
        AbstractConfigEntity settings = type.getDeclaredConstructor().newInstance();
        assertThatThrownBy(() -> settings.init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContainingAll("ULTI-5004", "key 'value'", "bareNumber");
        assertThat(file).doesNotExist();
    }

    @Test
    void aConverterOfTheModuleStillComesFirst() throws ConversionException {
        ConverterRegistry registry = new ConverterRegistry(ConverterRegistry.framework());
        registry.register(Duration.class, new ConfigConverter<Duration>() {
            @Override public Object toPlain(Duration value, ConversionContext context) { return value.toString(); }
            @Override public Duration fromPlain(Object plain, ConversionContext context) { return Duration.parse(plain.toString()); }
        }, true);

        assertThat(registry.<Duration>fromPlain("PT5M", Duration.class, "home.yml", List.of("cooldown"))).isEqualTo(Duration.ofMinutes(5));
        assertThatThrownBy(() -> registry.checkEntityFields(HomeSettings.class, "Homes", "home.yml"))
                .hasMessageContaining("bareNumber applies only to a Duration setting without a converter of its own");
    }

    private HomeSettings load(String text) throws IOException {
        Files.writeString(file, text);
        HomeSettings settings = new HomeSettings();
        settings.init(plugin);
        return settings;
    }

    static final class SecretLife extends AbstractConfigEntity {
        @ConfigEntry(path = "token-life") Duration value = Duration.ofHours(1);
        SecretLife() { super("home.yml"); }
    }

    static final class Optional extends AbstractConfigEntity {
        @ConfigEntry Duration expires;
        @ConfigEntry Integer limit = 3;
        Optional() { super("home.yml"); }
    }

    static final class SmallUnits extends AbstractConfigEntity {
        @ConfigEntry(bareNumber = BareNumber.TICKS) Duration ticks = Duration.ofSeconds(1);
        @ConfigEntry(bareNumber = BareNumber.MILLISECONDS) Duration millis = Duration.ofSeconds(1);
        SmallUnits() { super("home.yml"); }
    }

    static final class OnANumber extends AbstractConfigEntity {
        @ConfigEntry(bareNumber = BareNumber.SECONDS) int value = 1;
        OnANumber() { super("home.yml"); }
    }

    static final class OnAList extends AbstractConfigEntity {
        @ConfigEntry(bareNumber = BareNumber.SECONDS) List<Duration> value = List.of();
        OnAList() { super("home.yml"); }
    }

    record Step(@ConfigEntry(bareNumber = BareNumber.SECONDS) Duration pause) { }

    static final class OnAComponent extends AbstractConfigEntity {
        @ConfigEntry Step value = new Step(Duration.ofSeconds(1));
        OnAComponent() { super("home.yml"); }
    }
}
