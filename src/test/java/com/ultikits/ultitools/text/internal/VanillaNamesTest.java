package com.ultikits.ultitools.text.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.ultitools.text.internal.FakeMojang.Fault;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

@Timeout(30)
class VanillaNamesTest {
    private static final String SWORD = "item.minecraft.diamond_sword";
    private static final String CHINESE = "{\"" + SWORD + "\":\"钻石剑\",\"block.minecraft.stone\":\"石头\",\"gui.ok\":\"好\"}";
    private static final String GERMAN = "{\"" + SWORD + "\":\"Diamantschwert\"}";
    private static final String ARABIC = "{\"" + SWORD + "\":\"سيف\",\"item.minecraft.stick\":\"عصا\",\"item.minecraft.a\":\"A\"}";
    private static final String MIXED = "{\"" + SWORD + "\":\"Idà\",\"item.minecraft.stick\":\"Igi\",\"item.minecraft.a\":\"ẹ̀\"}";

    @TempDir Path root;
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<String> warnings = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AtomicLong clock = new AtomicLong();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private FakeMojang mojang;
    private VanillaNames names;

    @BeforeEach
    void start() throws Exception {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord line) { warnings.add(line.getMessage()); }
            @Override public void flush() { /* Lines are kept in memory. */ }
            @Override public void close() { /* No resource is held. */ }
        });
        mojang = new FakeMojang(Map.of("zh_cn", CHINESE, "de_de", GERMAN, "ar_sa", ARABIC, "yo_ng", MIXED));
        names = create(Duration.ofSeconds(10));
    }

    @AfterEach
    void stop() {
        names.close();
        mojang.close();
    }

    private VanillaNames create(Duration timeout) {
        return new VanillaNames(root, FakeMojang.VERSION, mojang.source(timeout), enabled::get, LayoutFonts::drawable,
                clock::get, logger);
    }

    private Map<String, String> settled(Locale locale) throws InterruptedException {
        names.lookup(locale);
        names.awaitIdle();
        return names.lookup(locale);
    }

    private List<Path> cached() throws Exception {
        Path directory = root.resolve(FakeMojang.VERSION);
        if (!Files.exists(directory)) return List.of();
        try (Stream<Path> files = Files.list(directory)) { return files.toList(); }
    }

    @Test
    void theFirstLookupIsEnglishAndALaterOneHasTheDownloadedNames() throws Exception {
        assertThat(names.lookup(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        names.awaitIdle();

        assertThat(names.lookup(Locale.SIMPLIFIED_CHINESE)).containsOnlyKeys(SWORD, "block.minecraft.stone")
                .containsEntry(SWORD, "钻石剑");
        assertThat(mojang.requests).hasSize(4);
        assertThat(mojang.agents).containsOnly("UltiTools");
        assertThat(cached()).singleElement().satisfies(file -> assertThat(file.getFileName().toString())
                .isEqualTo("zh_cn." + FakeMojang.sha1(CHINESE.getBytes(StandardCharsets.UTF_8)) + ".json"));
        assertThat(warnings).isEmpty();
    }

    @Test
    void aSecondLanguageNeedsOneMoreRequestAndARestartNeedsNone() throws Exception {
        settled(Locale.SIMPLIFIED_CHINESE);
        assertThat(settled(Locale.GERMANY)).containsEntry(SWORD, "Diamantschwert");
        assertThat(mojang.requests).hasSize(5);
        names.close();

        names = create(Duration.ofSeconds(10));
        assertThat(settled(Locale.GERMANY)).containsEntry(SWORD, "Diamantschwert");
        assertThat(mojang.requests).hasSize(5);
    }

    @Test
    void concurrentLookupsDownloadOnce() throws Exception {
        var go = new CountDownLatch(1);
        var threads = Stream.generate(() -> Thread.ofPlatform().unstarted(() -> {
            try { go.await(); } catch (InterruptedException interrupted) { return; }
            for (int i = 0; i < 50; i++) names.lookup(Locale.SIMPLIFIED_CHINESE);
        })).limit(16).toList();
        threads.forEach(Thread::start);
        go.countDown();
        for (var thread : threads) thread.join();

        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isNotEmpty();
        assertThat(mojang.requests).hasSize(4).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @EnumSource(value = Fault.class, names = {"NONE", "HELD"}, mode = EnumSource.Mode.EXCLUDE)
    void aFaultyLanguageFileLeavesEnglishAndIsReplacedAfterTheWait(Fault fault) throws Exception {
        names.close();
        names = create(Duration.ofMillis(fault == Fault.STALLED ? 300 : 10_000));
        mojang.languageFault = fault;
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(settled(Locale.GERMANY)).isEmpty();
        assertThat(cached()).isEmpty();
        assertThat(warnings).singleElement().asString().contains("stay English");
        int before = mojang.requests.size();
        // The JDK may repeat a request whose connection broke.
        assertThat(java.util.Set.copyOf(mojang.requests)).hasSize(4).doesNotContain("/elsewhere");

        mojang.languageFault = Fault.NONE;
        clock.set(VanillaNames.RETRY_NANOS - 1);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(mojang.requests).hasSize(before);

        clock.set(VanillaNames.RETRY_NANOS);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).containsEntry(SWORD, "钻石剑");
        assertThat(settled(Locale.GERMANY)).containsEntry(SWORD, "Diamantschwert");
        assertThat(warnings).hasSize(1);
    }

    @Test
    void anUnreachableServerIsAskedOnceForAllLanguages() throws Exception {
        mojang.manifestFault = Fault.UNAVAILABLE;
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(settled(Locale.GERMANY)).isEmpty();
        assertThat(mojang.requests).containsExactly("/manifest.json");

        names.reload();
        mojang.manifestFault = Fault.NONE;
        assertThat(settled(Locale.GERMANY)).isNotEmpty();
    }

    @Test
    void switchedOffSendsNothingAndStaysEnglish() throws Exception {
        enabled.set(false);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(mojang.requests).isEmpty();
        assertThat(root).isEmptyDirectory();
    }

    /** German waits behind a slow download when the operator switches names off. */
    @Test
    void aLanguageThatWaitsIsNotDownloadedAfterSwitchingOff() throws Exception {
        mojang.languageFault = Fault.HELD;
        names.lookup(Locale.SIMPLIFIED_CHINESE);
        names.lookup(Locale.GERMANY);
        awaitRequests(4);
        enabled.set(false);
        names.reload();
        mojang.release();
        names.awaitIdle();

        assertThat(mojang.requests).hasSize(4);
        assertThat(cached()).hasSize(1);
    }

    @Test
    void aFailureFromBeforeAReloadDoesNotHoldBackTheNextAttempt() throws Exception {
        mojang.languageFault = Fault.STALLED;
        names.close();
        names = create(Duration.ofMillis(500));
        names.lookup(Locale.SIMPLIFIED_CHINESE);
        awaitRequests(4);
        names.reload();
        names.awaitIdle();
        mojang.languageFault = Fault.NONE;

        assertThat(settled(Locale.GERMANY)).containsEntry(SWORD, "Diamantschwert");
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).containsEntry(SWORD, "钻石剑");
        assertThat(warnings).isEmpty();
    }

    @Test
    void anUnexpectedErrorAlsoWaitsBeforeTheNextAttempt() throws Exception {
        names.close();
        names = new VanillaNames(root, FakeMojang.VERSION, mojang.source(Duration.ofSeconds(10)), enabled::get,
                text -> { throw new IllegalStateException("fonts"); }, clock::get, logger);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        Files.delete(cached().getFirst());
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(mojang.requests).hasSize(4);
        assertThat(warnings).singleElement().asString().contains("fonts");
    }

    private void awaitRequests(int count) throws InterruptedException {
        while (mojang.requests.size() < count) Thread.sleep(5);
    }

    @Test
    void switchingOffHidesNamesThatWereLoaded() throws Exception {
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isNotEmpty();
        enabled.set(false);
        assertThat(names.lookup(Locale.SIMPLIFIED_CHINESE)).isEmpty();
    }

    @Test
    void englishAndHostileLanguageCodesSendNothing() throws Exception {
        for (Locale locale : List.of(Locale.US, Locale.ENGLISH, Locale.ROOT, Locale.of("..", "/../etc"),
                Locale.of("zh", "../../config"), Locale.of("zh", "cn/../../x"), Locale.of("zh", "c*"),
                Locale.of("zh\0", "cn"), Locale.of("a".repeat(5000)))) {
            assertThat(settled(locale)).isEmpty();
        }
        assertThat(mojang.requests).isEmpty();
        assertThat(root).isEmptyDirectory();
    }

    @Test
    void aLanguageMojangDoesNotHaveIsNotAskedForAgain() throws Exception {
        assertThat(settled(Locale.of("qq", "QQ"))).isEmpty();
        clock.set(VanillaNames.RETRY_NANOS * 5);
        assertThat(settled(Locale.of("qq", "QQ"))).isEmpty();
        assertThat(settled(Locale.of("qq", "XX"))).isEmpty();
        assertThat(mojang.requests).hasSize(3);
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"zh,zh_cn", "en,en_us", "pt,pt_br", "de,de_de", "ja,ja_jp", "zh-Hant-TW,zh_tw", "nb-NO,no_no", "lzh,lzh",
            "de-CH,de_ch", "es-419,", "ka,ka_ge", "sr,sr_sp", "be,be_by", "fil,fil_ph", "fr,fr_fr", "con,", "nul,"})
    void aLocaleMapsToMinecraftsFileName(String tag, String code) {
        assertThat(VanillaNames.code(Locale.forLanguageTag(tag))).isEqualTo(code);
    }

    @Test
    void aMostlyUndrawableLanguageIsEnglishAndOtherwiseOnlyTheUndrawableNamesAre() throws Exception {
        assertThat(settled(Locale.of("ar", "SA"))).isEmpty();
        assertThat(settled(Locale.of("yo", "NG"))).containsOnlyKeys(SWORD, "item.minecraft.stick");
    }

    @Test
    void anOperatorsFileWinsWithoutANetworkRequest() throws Exception {
        Files.createDirectories(root.resolve("custom"));
        Files.writeString(root.resolve("custom/zh_cn.json"), "{\"" + SWORD + "\":\"宝剑\"}");
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEqualTo(Map.of(SWORD, "宝剑"));
        assertThat(mojang.requests).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{\"item.a\":", "{\"gui.ok\":\"x\"}", "LARGE"})
    void aBadOperatorFileIsNamedOnceAndAReloadPicksUpTheCorrection(String content) throws Exception {
        Files.createDirectories(root.resolve("custom"));
        Path file = root.resolve("custom/zh_cn.json");
        Files.writeString(file, "LARGE".equals(content) ? " ".repeat(LanguageFiles.MAX_FILE_BYTES) + CHINESE : content);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        clock.set(VanillaNames.RETRY_NANOS);
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isEmpty();
        assertThat(warnings).singleElement().asString().contains(file.toString());
        assertThat(mojang.requests).isEmpty();

        Files.writeString(file, CHINESE);
        names.reload();
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isNotEmpty();
    }

    @Test
    void aDamagedCacheFileIsReplaced() throws Exception {
        settled(Locale.SIMPLIFIED_CHINESE);
        Files.writeString(cached().getFirst(), "{\"" + SWORD + "\":\"half");
        names.reload();
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).containsEntry(SWORD, "钻石剑");
        assertThat(mojang.requests).hasSize(5);
        assertThat(cached()).singleElement().satisfies(file -> assertThat(file).hasContent(CHINESE));
    }

    @Test
    void anUnwritableCacheStillGivesNames() throws Exception {
        Files.writeString(root.resolve(FakeMojang.VERSION), "not a directory");
        assertThat(settled(Locale.SIMPLIFIED_CHINESE)).isNotEmpty();
        assertThat(warnings).singleElement().asString().contains("Cannot save");
    }

    @Test
    void closingInterruptsADownloadAndLeavesNoThread() throws Exception {
        mojang.languageFault = Fault.STALLED;
        names.lookup(Locale.SIMPLIFIED_CHINESE);
        awaitRequests(4);
        long started = System.nanoTime();
        names.close();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        assertThat(names.isStopped()).isTrue();
        assertThat(names.lookup(Locale.GERMANY)).isEmpty();
        assertThat(warnings).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"https://piston-meta.mojang.com/a,true", "https://resources.download.minecraft.net/a,true",
            "http://piston-meta.mojang.com/a,false", "https://piston-meta.mojang.com:444/a,false",
            "https://piston-meta.mojang.com@evil.example/a,false", "https://u@piston-meta.mojang.com/a,false",
            "https://piston-meta.mojang.com.evil.example/a,false", "file:///etc/passwd,false"})
    void onlyMojangsHttpsAddressesAreAllowed(String address, boolean allowed) {
        assertThat(LanguageFiles.Source.official(URI.create(address))).isEqualTo(allowed);
    }

    @ParameterizedTest
    @CsvSource({"/manifest.json, 0", "/26.3.json, 1", "/index.json, 2", "/assets/, 3"})
    void anAddressThatIsNotAllowedIsNeverOpened(String refused, int requestsBefore) {
        var open = mojang.source(Duration.ofSeconds(10));
        var limited = new LanguageFiles.Source(open.manifest(), open.assets(),
                address -> !address.getPath().startsWith(refused), open.timeout());
        var files = new LanguageFiles(root, FakeMojang.VERSION, limited, warnings::add);
        assertThatThrownBy(() -> files.read("zh_cn", true)).isInstanceOf(java.io.IOException.class)
                .hasMessageStartingWith("Refused the address ").hasMessageContaining(refused);
        assertThat(mojang.requests).hasSize(requestsBefore).noneMatch(path -> path.startsWith(refused));
    }

    @Test
    void theOfficialSourceStartsAtAnAllowedAddress() {
        var source = LanguageFiles.Source.mojang();
        assertThat(source.allowed()).accepts(source.manifest(), URI.create(source.assets() + "ab/abcd"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"a: 1|true", "item-names: {enabled: true}|true", "item-names: {enabled: 'on'}|true",
            "item-names: {enabled: false}|false", "item-names: {enabled: off}|false", "item-names: {enabled: 'false'}|false",
            "item-names: {enabled: maybe}|false", "item-names: false|false"})
    void onlyAClearYesAllowsDownloads(String yaml, boolean expected) throws Exception {
        var config = new YamlConfiguration();
        config.loadFromString(yaml);
        assertThat(VanillaNames.enabled(config)).isEqualTo(expected);
    }

    @Test
    void argumentsAreFilledInAndAMissingPartGivesNoName() {
        var table = Map.of("head", "%s的头", "swap", "%2$s-%1$s 100%% %3$s", "part", "$1\\");
        assertThat(VanillaNames.translate(Component.translatable("head", Component.text("Notch")), table)).isEqualTo("Notch的头");
        assertThat(VanillaNames.translate(Component.translatable("swap", Component.translatable("part"), Component.text("b")), table))
                .isEqualTo("b-$1\\ 100% ");
        assertThat(VanillaNames.translate(Component.translatable("head", Component.translatable("none")), table)).isNull();
        assertThat(VanillaNames.translate(Component.keybind("key.jump"), table)).isNull();
    }
}
