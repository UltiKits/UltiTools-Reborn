package com.ultikits.testfixtures.datasteps;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.interfaces.DataSteps;
import java.util.List;

/** Two consumers of the same public API. The real table is opened with its new constraint on attachment. */
public final class Wallets {
    private Wallets() { }

    @Table("wallet")
    @DataSteps.Previous
    public static class Original extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double balance;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class Cents extends BaseDataEntity<String> {
        @Column(value = "balance_cents", type = "BIGINT")
        public Long cents;
    }

    @Table("wallet")
    public static class Primitive extends BaseDataEntity<String> {
        @Column(value = "balance_cents", type = "BIGINT")
        public long cents;
        @Column(value = "visits", type = "INT")
        public int visits;
        @Column(value = "rate", type = "DOUBLE")
        public double rate;
        @Column(value = "enabled", type = "BOOLEAN")
        public boolean enabled;
    }

    public static void defaults(DataSteps.Steps steps) {
        steps.convert("defaults", Original.class, Primitive.class, (old, next) -> true);
    }

    public static void broken(DataSteps.Steps steps) {
        steps.convert("defaults", Original.class, Primitive.class, (old, next) -> {
            throw new IllegalStateException("broken");
        });
    }

    @Table("wallet")
    public static class Keyword extends BaseDataEntity<String> {
        @Column("group")
        public String group;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class WithLevel extends Original {
        @DataSteps.OptionalColumn
        @Column(value = "level", type = "INT NOT NULL DEFAULT 42")
        public Integer level;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class Typo extends BaseDataEntity<String> {
        @Column("balnce")
        public Double misspelled;
    }

    @Table("wallet")
    public static class AlsoTypo extends Typo { }

    public static void levelToRank(DataSteps.Steps steps) {
        steps.convert("rank", WithLevel.class, Values.class, (old, next) -> {
            next.receipt = old.getId() + "/" + (old.level == null ? "starter" : old.level);
            return true;
        });
    }

    @Table("wallet")
    public static class Values extends BaseDataEntity<String> {
        @Column("receipt")
        public String receipt;
    }

    @Table("wallet")
    @Unique("receipt")
    public static class Wallet extends Values { }

    public static void declareBoth(DataSteps.Steps steps) {
        steps.convert("to-cents", Original.class, Cents.class, (old, next) -> {
            if (next.cents != null) {
                throw new IllegalStateException("Repeated conversion");
            }
            next.cents = Math.round(old.balance * 100);
            return true;
        });
        steps.convert("to-receipt", Cents.class, Values.class, (old, next) -> {
            next.receipt = old.getId() + "/" + old.cents;
            return true;
        }).mayChangeNothing();
    }

    @UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.datasteps")
    public static class WalletModule extends UltiToolsPlugin implements DataSteps {
        public DataSteps plan = Wallets::declareBoth;
        public String atStart;

        public WalletModule(String folder) {
            super("Wallets", "2.0.0", List.of(), List.of(), 0, WalletModule.class.getName(), folder);
        }

        public void useRank() {
            plan = Wallets::levelToRank;
        }

        @Override
        public void declare(Steps steps) {
            plan.declare(steps);
        }

        @Override
        public boolean registerSelf() {
            Wallet row = getDataOperator(Wallet.class).getById("a");
            atStart = row == null ? null : row.receipt;
            return true;
        }
    }
}
