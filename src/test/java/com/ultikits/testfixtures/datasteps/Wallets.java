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
