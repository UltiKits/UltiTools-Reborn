package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.testfixtures.datasteps.Purses;
import com.ultikits.testfixtures.datasteps.Purses.Back;
import com.ultikits.testfixtures.datasteps.Purses.Callback;
import com.ultikits.testfixtures.datasteps.Purses.Chain;
import com.ultikits.testfixtures.datasteps.Purses.CurrentSwapped;
import com.ultikits.testfixtures.datasteps.Purses.Purse;
import com.ultikits.testfixtures.datasteps.Wallets.WalletModule;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot;
import java.time.Clock;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;

/** The same releases on each local store. Whatever a store does, no row may end with a value that was replaced before. */
abstract class ReturningFieldNameContract extends LiveReplacementTestBase {
    /** The other row, whose current value is zero, so that it converts under every callback. */
    private static final String SPENT = "spent";
    private static final String ROW = "row";

    /** Creates the table of the first release with these rows, each an id, a balance and a bonus. */
    abstract void seed(Object[]... rows) throws Exception;

    /** Whether the store keys a value by the Java name, so that a step has to copy it to a new name. */
    abstract boolean storesJavaNames();

    /** Everything stored for the rows, to prove that a step which stopped changed nothing. */
    abstract List<String> dump() throws Exception;

    abstract long recordedSteps() throws Exception;

    @BeforeEach
    void snapshots() {
        var setup = new DataSnapshots.Setup(folder, folder, "7.19", () -> false, () -> store, data -> false,
                Clock.systemUTC(), path -> Long.MAX_VALUE, framework.getLogger());
        Mockito.when(framework.getDataSnapshots()).thenReturn(new DataSnapshots(setup, new SQLiteSnapshot()));
    }

    private DataScope scope() {
        return new DataScope("Wallets", folder.toFile(), Purses.TYPES);
    }

    void run(DataSteps plan) {
        var module = new WalletModule(folder.toString());
        module.plan = plan;
        DataStepRunner.run(new ModuleHost(plugins, module, WalletModule.class, WalletModule.class.getClassLoader()), scope(), store);
    }

    private <T extends Purse> DataOperator<T> table(Class<T> type) {
        return store.getOperator(scope(), type);
    }

    private <T extends Purse> void play(Class<T> release, double amount) throws Exception {
        var table = table(release);
        for (String id : List.of(ROW, SPENT)) {
            T purse = table.getById(id);
            purse.amount(id.equals(ROW) ? amount : 0);
            table.update(purse);
        }
    }

    static Stream<Arguments> releases() {
        return Stream.of(Chain.values()).flatMap(chain -> Stream.of(Callback.values())
                // A callback cannot replace a value with the initial one, so only a running server makes it zero.
                .flatMap(callback -> Stream.of(Arguments.of(chain, callback, 0.0, false), Arguments.of(chain, callback, 7.0, false),
                        Arguments.of(chain, callback, 5.0, false), Arguments.of(chain, callback, 7.0, true),
                        Arguments.of(chain, callback, 5.0, true))));
    }

    /**
     * The first release stored 5. The value changed to {@code amount} under another name, before the last release returns
     * to an earlier one.
     */
    @ParameterizedTest(name = "{0} {1} 5 to {2}, all steps at once: {3}")
    @MethodSource("releases")
    void lastReleaseReadsTheNewestValueOrTheStepStops(Chain chain, Callback callback, double amount, boolean atOnce)
            throws Exception {
        seed(new Object[]{ROW, 5.0, 0.0}, new Object[]{SPENT, atOnce ? 0.0 : 2.0, 0.0});
        if (!atOnce) {
            run(chain::middleRelease);
            // In the session of the upgrade, a save keeps the members that only an earlier class reads.
            play(chain.middle, amount);
            restart();
        }
        var before = dump();
        long steps = recordedSteps();
        DoubleUnaryOperator change = value -> value == 5 ? amount : value;
        DataSteps last = s -> chain.lastRelease(s, callback, change);
        // A row whose members agree keeps the value. Without a copy, any other value than the initial one would be lost.
        boolean agrees = amount == 5 && chain != Chain.BACK_TO_THE_SECOND_NAME;
        if (storesJavaNames() && amount != 0 && !agrees && !chain.copies(callback)) {
            assertThatThrownBy(() -> run(last)).hasMessageContainingAll("stopped at step", "(last)", "JSON stores column purse.",
                    "under [", "reads [", "copy the value in the callback", "@SerializedName only before you release");
            restart();
            if (!atOnce && chain != Chain.PAST_A_CLASS_WITHOUT_THE_COLUMN) {
                assertThat(dump()).isEqualTo(before);
                assertThat(recordedSteps()).isEqualTo(steps);
            }
            // The advice of the message works on the server that stopped.
            run(s -> chain.correctedRelease(s, change));
        } else {
            run(last);
        }
        restart();
        assertThat(table(chain.current).getById(ROW).amount()).isEqualTo(amount);
        assertThat(table(chain.current).getById(SPENT).amount()).isZero();
    }

    /** Nothing was renamed here, so nothing has to be copied. */
    @ParameterizedTest
    @EnumSource(Callback.class)
    void nameThatNeverChangedKeepsItsValuePastAClassWithoutIt(Callback callback) throws Exception {
        seed(new Object[]{ROW, 5.0, 7.0}, new Object[]{SPENT, 0.0, 1.0});
        run(s -> Purses.sameNameAgain(s, callback));
        restart();
        Back row = table(Back.class).getById(ROW);
        assertThat(List.of(row.balance, row.bonus)).containsExactly(5.0, 7.0);
        assertThat(table(Back.class).getById(SPENT).balance).isZero();
    }

    @ParameterizedTest
    @CsvSource({"true,true,5,7", "true,true,0,7", "true,true,5,0", "true,true,5,5",
            "false,false,5,5", "false,false,0,0", "false,true,0,7", "true,false,5,0"})
    void fieldsThatExchangeNamesKeepTheirOwnValues(boolean amount, boolean bonus, double first, double second) throws Exception {
        seed(new Object[][]{{ROW, first, second}});
        run(s -> Purses.swap(s, amount, bonus));
        restart();
        CurrentSwapped row = table(CurrentSwapped.class).getById(ROW);
        assertThat(List.of(row.bonus, row.balance)).containsExactly(first, second);
    }

    @ParameterizedTest
    @CsvSource({"false,false,5,7,balance", "false,false,0,7,bonus", "false,true,5,7,balance", "true,false,5,7,bonus"})
    void exchangedFieldWithoutACopyKeepsItsValueOrStops(boolean amount, boolean bonus, double first, double second,
            String column) throws Exception {
        seed(new Object[]{"equal", 3.0, 3.0}, new Object[]{ROW, first, second});
        var before = dump();
        DataSteps swap = s -> Purses.swap(s, amount, bonus);
        if (storesJavaNames()) {
            String other = column.equals("bonus") ? "balance" : "bonus";
            assertThatThrownBy(() -> run(swap)).hasMessageContainingAll("purse." + column + " under [" + column + "]",
                    "reads [" + other + "]");
            restart();
            assertThat(dump()).isEqualTo(before);
            assertThat(recordedSteps()).isZero();
            return;
        }
        run(swap);
        restart();
        CurrentSwapped row = table(CurrentSwapped.class).getById(ROW);
        assertThat(List.of(row.bonus, row.balance)).containsExactly(first, second);
    }

    @Test
    void fieldsThatExchangeNamesTwiceKeepTheirOwnValues() throws Exception {
        seed(new Object[][]{{ROW, 5.0, 7.0}});
        run(Purses::swapAndReturn);
        restart();
        Back row = table(Back.class).getById(ROW);
        assertThat(List.of(row.balance, row.bonus)).containsExactly(5.0, 7.0);
    }
}
