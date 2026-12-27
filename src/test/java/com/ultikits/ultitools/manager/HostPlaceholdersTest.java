package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.Placeholder;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.events.ExpansionRegisterEvent;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import me.clip.placeholderapi.expansion.manager.LocalExpansionManager;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

/** Runs PlaceholderAPI's own registry and replacer; only its plugin class is a stand-in. */
class HostPlaceholdersTest {
    @TempDir File folder;
    private final Deque<Runnable> nextTick = new ArrayDeque<>();
    private final List<LogRecord> logged = new ArrayList<>();
    private final org.bukkit.plugin.PluginManager plugins = mock(org.bukkit.plugin.PluginManager.class);
    private final Plugin installed = mock(Plugin.class);
    private final RegistrationLedger ledger = new RegistrationLedger();
    private final Player online = mock(Player.class);
    private final OfflinePlayer offline = mock(OfflinePlayer.class);
    private MockedStatic<Bukkit> bukkit;
    /** The host of the last {@link #of}. */
    private PluginHost host;
    private PlaceholderApiStandIn papi;
    private LocalExpansionManager registry;

    @BeforeEach
    void installPlaceholderApi() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord entry) { logged.add(entry); }
            @Override public void flush() { /* Nothing is buffered. */ }
            @Override public void close() { /* Nothing to release. */ }
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
        when(plugins.getPlugin("PlaceholderAPI")).thenReturn(installed);
        when(installed.isEnabled()).thenReturn(true);
        when(online.isOnline()).thenReturn(true);
        when(online.getPlayer()).thenReturn(online);
        when(online.getName()).thenReturn("Alex");
        when(online.getUniqueId()).thenReturn(new UUID(0, 1));
        when(offline.getName()).thenReturn("Steve");

        Server server = mock(Server.class);
        when(server.getBukkitVersion()).thenReturn("26.3.build.258-stable");
        bukkit.when(Bukkit::getServer).thenReturn(server);
        papi = new PlaceholderApiStandIn(folder);
        registry = papi.registry;
    }

    @AfterEach
    void close() {
        papi.close();
        bukkit.close();
    }

    private HostPlaceholders of(String hostName, Object... beans) {
        return of(hostName, Plugin.class, beans);
    }

    private HostPlaceholders of(String hostName, Class<?> mainClass, Object... beans) {
        host = mock(ExternalHost.class);
        when(host.name()).thenReturn(hostName);
        when(host.version()).thenReturn("1.4.0");
        doReturn(mainClass).when(host).sourceType();
        TaskContext serverThread = mock(TaskContext.class);
        when(serverThread.run(any())).thenAnswer(call -> {
            nextTick.add(call.getArgument(0));
            return null;
        });
        IsolatedRun.schedule(host, serverThread);
        return new HostPlaceholders(host, Arrays.asList(beans));
    }

    private void tick() {
        List<Runnable> due = List.copyOf(nextTick);
        nextTick.clear();
        due.forEach(Runnable::run);
    }

    /** What another thread gets. The stand-ins only work on this one. */
    private String showElsewhere(OfflinePlayer viewer, String text) {
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(false);
        try {
            return show(viewer, text);
        } finally {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
        }
    }

    private String show(OfflinePlayer viewer, String text) {
        return papi.show(viewer, text);
    }

    static class Names {
        @Placeholder("coins") long coins() { return 7; }
        @Placeholder("top_{rank}") String top(int rank) { return "rank " + rank; }
        @Placeholder("top_{rank}_coins") String topCoins(int rank) { return "coins of " + rank; }
        @Placeholder("top_first") String first() { return "first"; }
        @Placeholder("between_{a}:{b}") String between(String a, String b) { return "<" + a + "><" + b + ">"; }
        @Placeholder("list_{name}_{page}") String list(String name, int page) { return "<" + name + "><" + page + ">"; }
        @Placeholder("big_{n}") long big(long n) { return n; }
        @Placeholder("{currency}_cash") String cash(String currency) { return "cash of " + currency; }
        @Placeholder("of_{player}") private String of(OfflinePlayer viewer, String name) { // NOPMD - called by reflection
            return viewer.getName() + " asks " + name;
        }
    }

    @ParameterizedTest
    @CsvSource({
        "%shop_coins%, 7", "%SHOP_Coins%, 7", "%shop_top_3%, rank 3", "%shop_top_-3%, rank -3",
        "%shop_top_3_COINS%, coins of 3", "%shop_top_first%, first", "%shop_between_x:y:z%, <x><y:z>",
        "%shop_between_a_b:c_d%, <a_b><c_d>", "%shop_list_a_b_3%, <a_b><3>", "%shop_gold_coin_cash%, cash of gold_coin",
        "%shop_of_Some_Player%, Alex asks Some_Player", "%shop_big_-9223372036854775808%, -9223372036854775808",
        // Not one of the names, so the text stays as written.
        "%shop_coin%, %shop_coin%", "%shop%, %shop%", "%shop_top_x%, %shop_top_x%", "%shop_top_+3%, %shop_top_+3%",
        "%shop_top_2147483648%, %shop_top_2147483648%", "%shop_top_%, %shop_top_%", "%shop_top_٣%, %shop_top_٣%",
        "%shop_big_9223372036854775808%, %shop_big_9223372036854775808%", "%shop_list_a_b_c%, %shop_list_a_b_c%",
        "%shop_between_x%, %shop_between_x%"
    })
    void namesMatch(String text, String shown) {
        of("Shop", new Names()).register(host, ledger);
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            assertThat(show(online, text)).isEqualTo(shown);
        } finally {
            Locale.setDefault(before);
        }
        assertThat(logged).isEmpty();
    }

    static class Order {
        @Placeholder("{a}_x") String ending(String a) { return "ending " + a; }
        @Placeholder("x_{a}") String beginning(String a) { return "beginning " + a; }
        @Placeholder("x_long_{a}") String longer(String a) { return "longer " + a; }
        @Placeholder("x_long_y") String exact() { return "exact"; }
    }

    @ParameterizedTest
    @CsvSource({"x_long_y, exact", "x_long_z, longer z", "x_y, beginning y", "y_x, ending y", "x_x, beginning x"})
    void theMostSpecificNameAnswers(String requested, String method) {
        of("Shop", new Order()).register(host, ledger);
        assertThat(show(null, "%shop_" + requested + "%")).isEqualTo(method);
    }

    static class Values {
        double value;
        @Placeholder("double") double number() { return value; }
        @Placeholder("boxed") Double boxed() { return value; }
        @Placeholder("null") String nothing() { return null; }
        @Placeholder("null_number") Long noNumber() { return null; }
        @Placeholder("true") boolean yes() { return true; }
        @Placeholder("false") Boolean no() { return false; }
    }

    @ParameterizedTest
    @CsvSource({"5.0,5", "0.30000000000000004,0.3", "1.005,1.01", "-2.345,-2.35", "-0.001,0", "100,100",
        "1e15,1000000000000000", "1234567.891,1234567.89", "NaN,''", "Infinity,''"})
    void numbersDoNotDependOnTheLanguage(double value, String shown) {
        Values values = new Values();
        values.value = value;
        of("Shop", values).register(host, ledger);
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            assertThat(show(null, "%shop_double%|%shop_boxed%")).isEqualTo(shown + "|" + shown);
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void nullIsEmptyAndBooleansUseTheOperatorsWords() {
        of("Shop", new Values()).register(host, ledger);
        assertThat(show(null, "[%shop_null%%shop_null_number%] %shop_true% %shop_false%")).isEqualTo("[] on off");
        assertThat(logged).isEmpty();
    }

    static class Viewers {
        final List<String> calls = new ArrayList<>();
        @Placeholder("any") String any(OfflinePlayer player) { calls.add("any"); return player.getName(); }
        @Placeholder("online") String online(Player player) { calls.add("online"); return player.getName(); }
        @Placeholder("none") String none() { return "none"; }
    }

    @Test
    void aMissingPlayerGivesEmptyTextWithoutACall() {
        Viewers viewers = new Viewers();
        of("Shop", viewers).register(host, ledger);
        String text = "[%shop_any%] [%shop_online%] [%shop_none%]";
        assertThat(show(online, text)).isEqualTo("[Alex] [Alex] [none]");
        assertThat(viewers.calls).containsExactly("any", "online");
        assertThat(show(offline, text)).isEqualTo("[Steve] [] [none]");
        assertThat(show(null, text)).isEqualTo("[] [] [none]");
        when(online.isOnline()).thenReturn(false); // A Player object that somebody kept after the player left.
        assertThat(show(online, text)).isEqualTo("[Alex] [] [none]");
        assertThat(viewers.calls).containsExactly("any", "online", "any", "any");
    }

    static class Threads {
        String value = "first";
        final List<String> calls = new ArrayList<>();
        @Placeholder("server") String server() { calls.add("server"); return value; }
        @Placeholder("of") String of(Player player) { calls.add(player.getName()); return player.getName() + " " + value; }
        @Placeholder(value = "any", anyThread = true) String any() { calls.add("any"); return value; }
    }

    @Test
    void anotherThreadGetsTheTextOfTheRequestBefore() {
        Threads threads = new Threads();
        of("Shop", threads).register(host, ledger);
        assertThat(showElsewhere(null, "[%shop_server%] %shop_wrong%")).isEqualTo("[] %shop_wrong%");
        assertThat(threads.calls).isEmpty();
        tick();
        assertThat(threads.calls).containsExactly("server");
        threads.value = "second";
        assertThat(showElsewhere(null, "%shop_server%")).isEqualTo("first");
        tick();
        assertThat(showElsewhere(null, "%shop_server%")).isEqualTo("second");
    }

    @Test
    void anyThreadMethodsRunWhereTheyAreAsked() {
        Threads threads = new Threads();
        of("Shop", threads).register(host, ledger);
        assertThat(showElsewhere(null, "%shop_any%")).isEqualTo("first");
        assertThat(threads.calls).containsExactly("any");
        assertThat(nextTick).isEmpty();
    }

    @Test
    void aRequestOnTheServerThreadRefreshesTheTextForOtherThreads() {
        Threads threads = new Threads();
        of("Shop", threads).register(host, ledger);
        showElsewhere(null, "%shop_server%");
        tick();
        threads.value = "second";
        assertThat(show(null, "%shop_server%")).isEqualTo("second");
        assertThat(showElsewhere(null, "%shop_server%")).isEqualTo("second");
    }

    @Test
    void requestsWithinATickAreComputedOnceForEachPlayer() {
        Threads threads = new Threads();
        of("Shop", threads).register(host, ledger);
        Player other = mock(Player.class);
        when(other.getUniqueId()).thenReturn(new UUID(0, 2));
        when(other.isOnline()).thenReturn(true);
        when(other.getPlayer()).thenReturn(other);
        when(other.getName()).thenReturn("Kim");
        for (int count = 0; count < 3; count++) {
            showElsewhere(online, "%shop_server% %shop_of%");
            showElsewhere(other, "%shop_server% %shop_of%");
        }
        assertThat(nextTick).hasSize(1);
        tick();
        assertThat(threads.calls).containsExactly("server", "Alex", "Kim");
        assertThat(showElsewhere(online, "%shop_of%")).isEqualTo("Alex first");
        assertThat(showElsewhere(other, "%shop_of%")).isEqualTo("Kim first");
    }

    @Test
    void theTextOfAPlayerWhoLeftIsKeptForTheirReturn() {
        Threads threads = new Threads();
        of("Shop", threads).register(host, ledger);
        showElsewhere(online, "%shop_of%");
        tick();
        showElsewhere(online, "%shop_of%");
        when(online.isOnline()).thenReturn(false);
        tick();
        assertThat(showElsewhere(online, "[%shop_of%]")).isEqualTo("[]");
        when(online.isOnline()).thenReturn(true);
        assertThat(showElsewhere(online, "%shop_of%")).isEqualTo("Alex first");
        assertThat(threads.calls).containsExactly("Alex");
    }

    @Test
    void nothingRunsForOtherThreadsAfterTheHostIsGone() {
        Threads threads = new Threads();
        HostPlaceholders placeholders = of("Shop", threads);
        placeholders.register(host, ledger);
        showElsewhere(null, "%shop_server%");
        ledger.unwind(new IllegalStateException());
        tick();
        assertThat(threads.calls).isEmpty();
        assertThat(placeholders.answer("shop", null, "server", String::valueOf)).isNull();
    }

    @Test
    void anExpansionThatIsStillReferencedDoesNotKeepTheHost() throws InterruptedException {
        HostPlaceholders placeholders = of("Shop", new Threads());
        placeholders.register(host, ledger);
        ledger.unwind(new IllegalStateException());
        WeakReference<PluginHost> gone = new WeakReference<>(host);
        host = null;
        for (int attempt = 0; attempt < 50 && gone.get() != null; attempt++) { System.gc(); Thread.sleep(20); }
        assertThat(gone.get()).isNull();
        assertThat(placeholders.hostName()).isEqualTo("Shop");
    }

    static class Failing {
        @Placeholder("throw") String fail() { throw new IllegalStateException("broken"); }
        @Placeholder("link_{x}") String link(String x) { throw new NoClassDefFoundError("broken"); }
        @Placeholder("endless") String endless() { return endless(); }
        @Placeholder("fine") String fine() { return "fine"; }
    }

    @Test
    void aFailureIsEmptyTextAndIsLoggedOnceAMinuteForEachMethod() {
        of("Shop", new Failing()).register(host, ledger);
        for (int count = 0; count < 3; count++) {
            assertThat(show(null, "%shop_throw%%shop_link_a%%shop_endless%%shop_fine%")).isEqualTo("fine");
        }
        assertThat(logged).hasSize(3).allSatisfy(entry -> assertThat(entry.getLevel()).isEqualTo(Level.WARNING));
        assertThat(logged.get(0).getMessage()).isEqualTo("[UltiTools-API] Shop: %shop_throw% failed in Failing#fail and "
                + "shows as empty text. Further failures of it are not logged for one minute.");
        assertThat(logged.get(0).getThrown()).isInstanceOf(IllegalStateException.class).hasMessage("broken");
        assertThat(logged.get(1).getMessage()).contains("%shop_link_{x}%", "Failing#link");
        assertThat(logged.get(2).getThrown()).isInstanceOf(StackOverflowError.class);
    }

    @Test
    void anotherFailureIsLoggedAfterTheMinute() throws Exception {
        PlaceholderMethod method = new PlaceholderMethod(new Failing(), Failing.class.getDeclaredMethod("fail"));
        assertThat(method.mayLogFailure()).isTrue();
        assertThat(method.mayLogFailure()).isFalse();
        method.quietUntil.set(System.nanoTime());
        assertThat(method.mayLogFailure()).isTrue();
    }

    static class Coins {
        @Placeholder("coins") long coins() { return 7; }
    }

    static class Kept {
        @Placeholder(value = "coins", prefix = "Old-Shop.2") long coins() { return 8; }
    }

    @ParameterizedTest
    @CsvSource({"My_Shop, myshop", "Shop-Plus, shopplus", "SHIP, ship", "商店 Shop2, shop2"})
    void theDefaultPrefixIsTheNameInLowerCaseLettersAndDigits(String hostName, String prefix) {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            of(hostName, new Coins(), new Kept()).register(host, ledger);
        } finally {
            Locale.setDefault(before);
        }
        assertThat(registry.getIdentifiers()).containsExactlyInAnyOrder(prefix, "old-shop.2");
        assertThat(show(null, "%" + prefix + "_coins% %Old-Shop.2_coins%")).isEqualTo("7 8");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Player", "server", "Math", "Vault", "localtime", "rel", "Ulti-Tools"})
    void aReservedDefaultPrefixIsRefused(String hostName) {
        assertRefused(hostName, new Coins(), "Coins", "'coins'", "reserved prefix", "@Placeholder(prefix = ...)");
    }

    @Test
    void aNameWithoutLettersOrDigitsNeedsAPrefix() {
        assertRefused("商店", new Coins(), "'coins'", "商店", "set @Placeholder(prefix = ...)");
        assertThatCode(() -> of("商店", new Kept())).doesNotThrowAnyException();
        assertThatCode(() -> of("商店", new Object())).doesNotThrowAnyException();
    }

    private void assertRefused(String hostName, Object bean, String... parts) {
        assertThatExceptionOfType(PluginModuleException.class).isThrownBy(() -> of(hostName, bean))
                .satisfies(refusal -> assertThat(refusal.getMessage()).contains(parts));
    }

    @Test
    void wrongDeclarationsAreRefusedByClassAndMethod() {
        assertInvalid("must not be static", new Object() { @Placeholder("a") static String bad() { return ""; } });
        assertInvalid("must return", new Object() { @Placeholder("a") void bad() { /* No value. */ } });
        assertInvalid("must return", new Object() { @Placeholder("a") float bad() { return 1; } });
        assertInvalid("the name \"\"", new Object() { @Placeholder("") String bad() { return ""; } });
        assertInvalid("the name \"a b\"", new Object() { @Placeholder("a b") String bad() { return ""; } });
        assertInvalid("the name \"金币\"", new Object() { @Placeholder("金币") String bad() { return ""; } });
        assertInvalid("the name \"a_{}\"", new Object() { @Placeholder("a_{}") String bad(String a) { return a; } });
        assertInvalid("the name \"a_{b\"", new Object() { @Placeholder("a_{b") String bad(String a) { return a; } });
        assertInvalid("fixed text between", new Object() { @Placeholder("{a}{b}") String bad(String a, String b) { return a + b; } });
        String parameters = "must take an optional OfflinePlayer or Player";
        assertInvalid(parameters, new Object() { @Placeholder("a_{b}") String bad() { return ""; } });
        assertInvalid(parameters, new Object() { @Placeholder("a") String bad(String a) { return a; } });
        assertInvalid(parameters, new Object() { @Placeholder("a_{b}") String bad(Integer a) { return "" + a; } });
        assertInvalid(parameters, new Object() { @Placeholder("a_{b}") String bad(double a) { return "" + a; } });
        assertInvalid(parameters, new Object() { @Placeholder("a_{b}") String bad(int a, Player b) { return "" + a + b; } });
        assertInvalid(parameters, new Object() { @Placeholder("a") String bad(Player a, Player b) { return "" + a + b; } });
        assertInvalid(parameters, new Object() { @Placeholder("a_{b}") String bad(Player a, Player b) { return "" + a + b; } });
        assertInvalid("PlaceholderAPI ends the prefix at the first _",
                new Object() { @Placeholder(value = "a", prefix = "my_shop") String bad() { return ""; } });
        assertInvalid("use letters, digits, - and .",
                new Object() { @Placeholder(value = "a", prefix = "商店") String bad() { return ""; } });
        assertInvalid("reserved prefix \"server\"",
                new Object() { @Placeholder(value = "a", prefix = "Server") String bad() { return ""; } });
    }

    private void assertInvalid(String problem, Object bean) {
        assertRefused("Shop", bean, "@Placeholder method 'bad' on " + bean.getClass().getName(), problem);
    }

    static class SameShape {
        @Placeholder("TOP_{b}") String other(String b) { return b; }
    }

    @Test
    void twoNamesThatDifferOnlyInTheirParametersAreRefused() {
        assertThatExceptionOfType(PluginModuleException.class).isThrownBy(() -> of("Shop", new Names(), new SameShape()))
                .withMessageContaining("'other'").withMessageContaining("answers the same placeholders as Names#top");
    }

    static class MisplacedMain {
        @Placeholder("coins") long coins() { return 7; }
    }

    /** A main class with a soft dependency in a signature. */
    static class SoftDependentMain {
        PlaceholderExpansion bridge() { return null; }
    }

    @Test
    void theMainClassIsRefusedUnlessItCannotBeRead() throws Exception {
        assertThatExceptionOfType(PluginModuleException.class).isThrownBy(() -> of("Shop", MisplacedMain.class))
                .withMessageContaining("'coins'").withMessageContaining("main class");

        Class<?> unreadable = new WithoutPlaceholderApi().loadClass(SoftDependentMain.class.getName());
        assertThatExceptionOfType(NoClassDefFoundError.class).isThrownBy(unreadable::getDeclaredMethods);
        assertThatCode(() -> of("Shop", unreadable, new Coins())).doesNotThrowAnyException();
    }

    @Test
    void theExpansionIsPersistentAndDescribesItself() {
        of("Shop", new Names()).register(host, ledger);
        PlaceholderExpansion expansion = registry.getExpansion("shop");
        assertThat(expansion.persist()).isTrue();
        assertThat(expansion.getAuthor()).isEqualTo("Shop");
        assertThat(expansion.getVersion()).isEqualTo("1.4.0");
        assertThat(expansion.getPlaceholders()).hasSize(9).contains("%shop_coins%", "%shop_top_{rank}%");
    }

    /** Equal to another expansion with the same identifier, author and version, as PlaceholderAPI defines it. */
    private static final class Foreign extends PlaceholderExpansion {
        @Override public String getIdentifier() { return "shop"; }
        @Override public String getAuthor() { return "Shop"; }
        @Override public String getVersion() { return "1.4.0"; }
        @Override public String onRequest(OfflinePlayer player, String requested) { return "foreign"; }
    }

    @Test
    void aTakenPrefixIsLeftToItsOwner() {
        Foreign foreign = new Foreign();
        assertThat(registry.register(foreign)).isTrue();
        of("Shop", new Coins(), new Kept()).register(host, ledger);
        assertThat(show(null, "%shop_coins% %old-shop.2_coins%")).isEqualTo("foreign 8");
        assertThat(logged).singleElement().satisfies(entry -> assertThat(entry.getMessage()).isEqualTo(
                "[UltiTools-API] Shop cannot provide %shop_…%: the prefix \"shop\" already belongs to the expansion "
                        + "\"shop\" 1.4.0 by Shop, which keeps working. Fix: remove that expansion and restart, or ask "
                        + "the author of Shop to set @Placeholder(prefix = …)."));
        ledger.unwind(new IllegalStateException());
        assertThat(registry.getExpansions()).singleElement().isSameAs(foreign);
    }

    /** An expansion that PlaceholderAPI loads from a file, as {@code placeholderapi register <file name>} does. */
    public static class Downloaded extends PlaceholderExpansion {
        @Override public String getIdentifier() { return "math"; }
        @Override public String getAuthor() { return "clip"; }
        @Override public String getVersion() { return "2.0.2"; }
        @Override public String onRequest(OfflinePlayer viewer, String requested) { return "downloaded " + requested; }
    }

    public static class DownloadedShop extends Downloaded {
        @Override public String getIdentifier() { return "shop"; }
    }

    @Test
    void registeringADownloadedExpansionLeavesOursAlone() {
        of("Shop", new Coins()).register(host, ledger);
        assertThat(registry.register(Downloaded.class)).isPresent();
        assertThat(registry.register(DownloadedShop.class)).isEmpty();
        assertThat(show(null, "%shop_coins% %math_1%")).isEqualTo("7 downloaded 1");
        ledger.unwind(new IllegalStateException());
        assertThat(show(null, "%shop_coins% %math_1%")).isEqualTo("%shop_coins% downloaded 1");
    }

    @Test
    void withdrawingRemovesOnlyItsOwnObject() {
        of("Shop", new Coins(), new Kept()).register(host, ledger);
        PlaceholderExpansion own = registry.getExpansion("shop");
        Foreign foreign = new Foreign();
        assertThat(foreign).isEqualTo(own);
        registry.register(foreign); // PlaceholderAPI drops ours.
        IllegalStateException cause = new IllegalStateException();
        ledger.unwind(cause);
        assertThat(cause.getSuppressed()).isEmpty();
        assertThat(registry.getExpansions()).singleElement().isSameAs(foreign);
        assertThat(own.onRequest(null, "coins")).isNull();
    }

    @Test
    void withdrawingWorksAfterPlaceholderApiWasDisabled() {
        of("Shop", new Coins()).register(host, ledger);
        papi.pluginClass.when(PlaceholderAPIPlugin::getInstance).thenReturn(null);
        IllegalStateException cause = new IllegalStateException();
        ledger.unwind(cause);
        assertThat(cause.getSuppressed()).isEmpty();
    }

    @Test
    void aRefusedOrFailedRegistrationIsAWarning() {
        doAnswer(call -> {
            if (call.getArgument(0) instanceof ExpansionRegisterEvent event) {
                event.setCancelled(true);
            }
            return null;
        }).when(plugins).callEvent(any());
        of("Shop", new Coins()).register(host, ledger);
        papi.pluginClass.when(PlaceholderAPIPlugin::getInstance).thenThrow(new NoSuchMethodError("incompatible"));
        of("Shop", new Coins()).register(host, ledger);
        assertThat(logged).hasSize(2).allSatisfy(entry -> assertThat(entry.getMessage()).isEqualTo(
                "[UltiTools-API] Shop could not register %shop_…% with PlaceholderAPI. Restart the server."));
        assertThat(logged.get(1).getThrown()).hasMessage("incompatible");
    }

    @Test
    void aFailureDuringUnloadIsNotLogged() {
        class Unloading {
            @Placeholder(value = "coins", anyThread = true) long coins() {
                ledger.unwind(new IllegalStateException());
                throw new IllegalStateException("container closed");
            }
        }
        of("Shop", new Unloading()).register(host, ledger);
        assertThat(show(null, "%shop_coins%")).isEmpty();
        assertThat(logged).isEmpty();
        assertThat(show(null, "%shop_coins%")).isEqualTo("%shop_coins%");
    }

    /** Without PlaceholderAPI's classes, the declarations are still checked and nothing is registered or logged. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void worksWithoutPlaceholderApiClasses(boolean pluginPresent) throws Exception {
        when(plugins.getPlugin("PlaceholderAPI")).thenReturn(pluginPresent ? installed : null);
        Class<?> isolated = new WithoutPlaceholderApi().loadClass(HostPlaceholders.class.getName());
        assertThat(isolated).isNotSameAs(HostPlaceholders.class);
        Object host = isolated.getClassLoader().loadClass(IsolatedRun.class.getName()).getConstructor().newInstance();
        ((Runnable) host).run();
        if (pluginPresent) {
            // Control: with the plugin but without its classes, the attempt is what fails.
            assertThat(logged).singleElement()
                    .satisfies(entry -> assertThat(entry.getThrown()).isInstanceOf(NoClassDefFoundError.class));
        } else {
            assertThat(logged).isEmpty();
        }
    }

    /** Runs inside the class loader that hides PlaceholderAPI. */
    public static final class IsolatedRun implements Runnable {
        @Override
        public void run() {
            PluginHost host = host("Shop");
            HostPlaceholders placeholders = new HostPlaceholders(host, List.of(new Coins()));
            placeholders.register(host, new RegistrationLedger());
            assertThat(placeholders.answer("shop", null, "coins", String::valueOf)).isEqualTo("7");
            assertRefused("Server", new Coins(), "reserved prefix");
        }

        static void schedule(PluginHost host, TaskContext serverThread) {
            PluginManager manager = mock(PluginManager.class);
            TaskManager tasks = mock(TaskManager.class);
            Scheduler scheduler = mock(Scheduler.class);
            when(host.manager()).thenReturn(manager);
            when(manager.getTaskManager()).thenReturn(tasks);
            when(tasks.schedulerFor(any(), any())).thenReturn(scheduler);
            when(scheduler.global()).thenReturn(serverThread);
        }

        private static PluginHost host(String hostName) {
            PluginHost host = mock(ExternalHost.class);
            when(host.name()).thenReturn(hostName);
            when(host.version()).thenReturn("1.4.0");
            doReturn(Plugin.class).when(host).sourceType();
            schedule(host, null);
            return host;
        }

        private static void assertRefused(String hostName, Object bean, String part) {
            assertThatExceptionOfType(PluginModuleException.class).isThrownBy(
                    () -> new HostPlaceholders(host(hostName), List.of(bean)))
                    .withMessageContaining(part);
        }

        static class Coins {
            @Placeholder(value = "coins", anyThread = true) long coins() { return 7; }
        }
    }

    private static final class WithoutPlaceholderApi extends ClassLoader {
        WithoutPlaceholderApi() {
            super(HostPlaceholdersTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("me.clip.")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith("com.ultikits.ultitools.manager.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                return loaded != null ? loaded : define(name);
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException unreadable) {
                throw new ClassNotFoundException(name, unreadable);
            }
        }
    }
}
