package com.ultikits.testfixtures.datasteps;

import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.interfaces.DataSteps;
import java.io.Serializable;
import java.math.BigDecimal;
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

    /** Correct on SQL. JSON rows hold {@code balance}, the released field name. */
    @Table("wallet")
    @DataSteps.Previous
    public static class OtherField extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double oldBalance;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class StoredField extends BaseDataEntity<String> {
        @SerializedName(value = "amount", alternate = "balance")
        @Column(value = "balance", type = "DOUBLE")
        public double oldBalance;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class Noted extends Cents {
        @Column("note")
        public String note;
    }

    /** The same mapping while it was the current one, before a later release added a step. */
    @Table("wallet")
    public static class CurrentNoted extends Noted { }

    /** The balance column under another Java name, and so another JSON name. */
    @Table("wallet")
    @DataSteps.Previous
    public static class Money extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double money;
    }

    @Table("wallet")
    public static class CurrentMoney extends Money { }

    @Table("wallet")
    public static class BoxedMoney extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public Double money = 0.0;
    }

    /** The same column after a second rename. */
    @Table("wallet")
    public static class Gold extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double gold;
    }

    @Table("wallet")
    @DataSteps.Previous
    public static class OldPass extends BaseDataEntity<String> {
        @Column(value = "expires", type = "BIGINT")
        public long expires;
    }

    @Table("wallet")
    public static class Pass extends BaseDataEntity<String> {
        @Column(value = "expires", type = "BIGINT")
        public long until = Long.MAX_VALUE;
    }

    public record Place(float pitch) implements Serializable { }

    /** Numbers that JSON text and memory hold in different forms. */
    @Table("wallet")
    @DataSteps.Previous
    public static class OldKit extends BaseDataEntity<String> {
        @Column("walk")
        public float walk;
        @Column("fly")
        public Float fly;
        @Column("place")
        public Place place;
        @Column("steps")
        public float[] steps;
        @Column("amount")
        public BigDecimal amount;
        @Column("owed")
        public double owed;
    }

    /** Every Java name changed, and every field has an initial value. */
    @Table("wallet")
    public static class Kit extends BaseDataEntity<String> {
        @Column("walk")
        public float walkSpeed = 0.2f;
        @Column("fly")
        public Float flySpeed = 0.1f;
        @Column("place")
        public Place spot = new Place(0.1f);
        @Column("steps")
        public float[] stepSizes = {0.2f, 0.6f};
        @Column("amount")
        public BigDecimal total = BigDecimal.ZERO;
        @Column("owed")
        public double debt;
    }

    /** Copies every value, but skips zeros of the last two columns. */
    public static void renameKit(DataSteps.Steps steps) {
        steps.convert("rename", OldKit.class, Kit.class, (old, next) -> {
            next.walkSpeed = old.walk;
            next.flySpeed = old.fly;
            next.spot = old.place;
            next.stepSizes = old.steps;
            if (old.amount.signum() != 0) {
                next.total = old.amount;
            }
            if (old.owed != 0) {
                next.debt = old.owed;
            }
            return true;
        });
    }

    /** Gives the value in the old row and the new row to one of several ways to carry it over. */
    public static DataSteps.Step renameBalance(DataSteps.Steps steps, String how) {
        return steps.convert("rename", Original.class, CurrentMoney.class, (old, next) -> {
            switch (how) {
                case "copies" -> next.money = old.balance;
                case "copies unless zero" -> {
                    if (old.balance != 0) {
                        next.money = old.balance;
                    }
                }
                case "skips zero" -> {
                    next.money = old.balance;
                    return old.balance != 0;
                }
                case "clears debts" -> next.money = Math.max(0, old.balance);
                case "skips every row" -> {
                    return false;
                }
                default -> { }
            }
            return true;
        });
    }

    @Table("ledger")
    @DataSteps.Previous
    public static class OldLedger extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double balance;
    }

    @Table("ledger")
    public static class Ledger extends BaseDataEntity<String> {
        @Column(value = "balance_cents", type = "BIGINT")
        public long cents;
    }

    @Table("member")
    @DataSteps.Previous
    public static class FirstMember extends BaseDataEntity<String> {
        @Column("nick")
        public String nick;
        @Column(value = "score", type = "DOUBLE")
        public double score;
    }

    /** A later release that introduces an initialized field. */
    @Table("member")
    @DataSteps.Previous
    public static class RankedMember extends FirstMember {
        @Column("rank_name")
        public String rank = "starter";
        @Column("note")
        public String note;
        /** Not {@code Serializable}, so an ordinary column update would refuse it. */
        @Column("extra")
        public JsonObject extra = new JsonObject();
    }

    @Table("member")
    public static class CurrentRanked extends RankedMember { }

    /** Two columns keep their SQL names. Their Java names, and so their JSON names, changed. */
    @Table("member")
    @DataSteps.Previous
    public static class RenamedMember extends BaseDataEntity<String> {
        @Column("nick")
        public String nickname;
        @Column("summary")
        public String summary;
    }

    @Table("member")
    public static class RenamedScore extends BaseDataEntity<String> {
        @Column(value = "score", type = "DOUBLE")
        public double points;
        @Column("summary")
        public String summary;
    }

    /** Declares neither renamed column, so a later rename spans two steps. */
    @Table("member")
    @DataSteps.Previous
    public static class BareMember extends BaseDataEntity<String> {
        @Column("mark")
        public String mark;
    }

    /** Reads the released name as well as the new one. */
    @Table("member")
    @DataSteps.Previous
    public static class AliasedMember extends BaseDataEntity<String> {
        @SerializedName(value = "nickname", alternate = "nick")
        @Column("nick")
        public String nickname;
    }

    @Table("member")
    @DataSteps.Previous
    public static class OptionalRenamed extends BaseDataEntity<String> {
        @DataSteps.OptionalColumn
        @Column("nick")
        public String nickname;
    }

    @Table("member")
    public static class RenamedNick extends RenamedMember { }

    @Table("member")
    public static class LastMember extends BaseDataEntity<String> {
        @Column("summary")
        public String summary;
    }

    /** A current class whose renamed field keeps the released JSON name. */
    @Table("member")
    public static class KeptName extends BaseDataEntity<String> {
        @SerializedName("nick")
        @Column("nick")
        public String nickname;
        @Column("summary")
        public String summary;
    }

    public static void otherField(DataSteps.Steps steps) {
        steps.convert("to-cents", OtherField.class, Primitive.class, (old, next) -> {
            next.cents = Math.round(old.oldBalance * 100);
            return true;
        });
    }

    public static void toCents(DataSteps.Steps steps) {
        steps.convert("to-cents", Original.class, Primitive.class, (old, next) -> {
            next.cents = Math.round(old.balance * 100);
            return true;
        });
    }

    /** Another table on a server that distinguishes letter case in table names. */
    @Table("Wallet")
    @DataSteps.Previous
    public static class OldUpperCase extends BaseDataEntity<String> {
        @Column(value = "balance", type = "DOUBLE")
        public double balance;
    }

    @Table("Wallet")
    public static class UpperCase extends BaseDataEntity<String> {
        @Column(value = "balance_cents", type = "BIGINT")
        public long cents;
    }

    public static void upperCase(DataSteps.Steps steps) {
        steps.convert("to-cents", OldUpperCase.class, UpperCase.class, (old, next) -> {
            next.cents = Math.round(old.balance * 100);
            return true;
        });
    }

    public static void ledger(DataSteps.Steps steps) {
        steps.convert("to-cents", OldLedger.class, Ledger.class, (old, next) -> {
            next.cents = Math.round(old.balance * 100);
            return true;
        });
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
