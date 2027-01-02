package com.ultikits.testfixtures.datasteps;

import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.DataSteps;
import java.util.Set;
import java.util.function.DoubleUnaryOperator;

/** Releases of one host that rename the Java field of a column more than once. The SQL column never changes. */
public final class Purses {
    /** What a callback does with the value of the column. */
    public enum Callback { COPIES, COPIES_UNLESS_ZERO, NEVER_COPIES, SKIPS_EVERY_ROW }

    public static final Set<Class<?>> TYPES = Set.of(First.class, Money.class, CurrentMoney.class, Gold.class, CurrentGold.class,
            OtherCase.class, CurrentOtherCase.class, Alias.class, CurrentAlias.class, Bare.class, Back.class, BackToMoney.class,
            SerializedBack.class, Swapped.class, CurrentSwapped.class, Priced.class, SwappedPriced.class, DeclaredBare.class);

    private Purses() { }

    public abstract static class Purse extends BaseDataEntity<String> {
        public abstract double amount();

        public abstract void amount(double value);
    }

    @Table("purse")
    @DataSteps.Previous
    public static class First extends Purse {
        @Column(value = "balance", type = "DOUBLE")
        public double balance;
        @Column(value = "bonus", type = "DOUBLE")
        public double bonus;

        @Override
        public double amount() {
            return balance;
        }

        @Override
        public void amount(double value) {
            balance = value;
        }
    }

    @Table("purse")
    @DataSteps.Previous
    public static class Money extends Purse {
        @Column(value = "balance", type = "DOUBLE")
        public double money;

        @Override
        public double amount() {
            return money;
        }

        @Override
        public void amount(double value) {
            money = value;
        }
    }

    @Table("purse")
    public static class CurrentMoney extends Money { }

    @Table("purse")
    @DataSteps.Previous
    public static class Gold extends Purse {
        @Column(value = "balance", type = "DOUBLE")
        public double gold;

        @Override
        public double amount() {
            return gold;
        }

        @Override
        public void amount(double value) {
            gold = value;
        }
    }

    @Table("purse")
    public static class CurrentGold extends Gold { }

    /** SQL column names ignore case. */
    @Table("purse")
    @DataSteps.Previous
    public static class OtherCase extends Purse {
        @Column(value = "BALANCE", type = "DOUBLE")
        public double money;

        @Override
        public double amount() {
            return money;
        }

        @Override
        public void amount(double value) {
            money = value;
        }
    }

    @Table("purse")
    public static class CurrentOtherCase extends OtherCase { }

    /** Reads the first name too, so a row can hold both and the last one counts. */
    @Table("purse")
    @DataSteps.Previous
    public static class Alias extends Purse {
        @SerializedName(value = "money", alternate = "balance")
        @Column(value = "balance", type = "DOUBLE")
        public double money;

        @Override
        public double amount() {
            return money;
        }

        @Override
        public void amount(double value) {
            money = value;
        }
    }

    @Table("purse")
    public static class CurrentAlias extends Alias { }

    /** Does not declare the column. */
    @Table("purse")
    @DataSteps.Previous
    public static class Bare extends Purse {
        @Column("mark")
        public String mark;

        @Override
        public double amount() {
            return 0;
        }

        @Override
        public void amount(double value) {
            throw new UnsupportedOperationException();
        }
    }

    /** {@link Bare} after its author declared the column under the stored name. */
    @Table("purse")
    @DataSteps.Previous
    public static class DeclaredBare extends Money {
        @Column("mark")
        public String mark;
    }

    /** The first name again, here through inheritance. */
    @Table("purse")
    public static class Back extends First { }

    @Table("purse")
    public static class BackToMoney extends Money { }

    @Table("purse")
    public static class SerializedBack extends Purse {
        @SerializedName("balance")
        @Column(value = "balance", type = "DOUBLE")
        public double coins;

        @Override
        public double amount() {
            return coins;
        }

        @Override
        public void amount(double value) {
            coins = value;
        }
    }

    /** Each of two columns takes the Java name of the other. */
    @Table("purse")
    @DataSteps.Previous
    public static class Swapped extends Purse {
        @Column(value = "balance", type = "DOUBLE")
        public double bonus;
        @Column(value = "bonus", type = "DOUBLE")
        public double balance;

        @Override
        public double amount() {
            return bonus;
        }

        @Override
        public void amount(double value) {
            bonus = value;
        }
    }

    @Table("purse")
    public static class CurrentSwapped extends Swapped { }

    /** Two columns of different types. */
    @Table("priced")
    @DataSteps.Previous
    public static class Priced extends BaseDataEntity<String> {
        @Column("label")
        public String label;
        @Column(value = "price", type = "DOUBLE")
        public double price;
    }

    @Table("priced")
    public static class SwappedPriced extends BaseDataEntity<String> {
        @Column("label")
        public String price;
        @Column(value = "price", type = "DOUBLE")
        public double label;
    }

    /** A chain that stores the column under at least two names and then returns to one of them. */
    public enum Chain {
        BACK_TO_THE_FIRST_NAME(CurrentMoney.class, Back.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                rename(steps, "second", First.class, released ? CurrentMoney.class : Money.class, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, Money.class, Back.class, callback);
            }
        },
        AFTER_TWO_OTHER_NAMES(CurrentGold.class, Back.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                rename(steps, "second", First.class, Money.class, value -> value * 2);
                rename(steps, "third", Money.class, released ? CurrentGold.class : Gold.class,
                        value -> play.applyAsDouble(value / 2));
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, Gold.class, Back.class, callback);
            }
        },
        BACK_TO_THE_SECOND_NAME(CurrentGold.class, BackToMoney.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                AFTER_TWO_OTHER_NAMES.second(steps, released, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, Gold.class, BackToMoney.class, callback);
            }
        },
        PAST_A_CLASS_WITHOUT_THE_COLUMN(CurrentMoney.class, Back.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                BACK_TO_THE_FIRST_NAME.second(steps, released, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                steps.convert("bare", Money.class, Bare.class, (old, next) -> true).mayChangeNothing();
                // The source of the last step does not have the value, so its callback cannot copy it.
                carry(steps, Bare.class, Back.class, callback == Callback.SKIPS_EVERY_ROW ? callback : Callback.NEVER_COPIES);
            }
        },
        WITH_ANOTHER_LETTER_CASE(CurrentOtherCase.class, Back.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                rename(steps, "second", First.class, released ? CurrentOtherCase.class : OtherCase.class, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, OtherCase.class, Back.class, callback);
            }
        },
        PAST_AN_ALIAS(CurrentAlias.class, Back.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                rename(steps, "second", First.class, released ? CurrentAlias.class : Alias.class, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, Alias.class, Back.class, callback);
            }
        },
        BACK_THROUGH_SERIALIZED_NAME(CurrentMoney.class, SerializedBack.class) {
            @Override
            void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play) {
                BACK_TO_THE_FIRST_NAME.second(steps, released, play);
            }

            @Override
            void last(DataSteps.Steps steps, Callback callback) {
                carry(steps, Money.class, SerializedBack.class, callback);
            }
        };

        /** The current class of the release before the last one. */
        public final Class<? extends Purse> middle;
        public final Class<? extends Purse> current;

        Chain(Class<? extends Purse> middle, Class<? extends Purse> current) {
            this.middle = middle;
            this.current = current;
        }

        abstract void second(DataSteps.Steps steps, boolean released, DoubleUnaryOperator play);

        abstract void last(DataSteps.Steps steps, Callback callback);

        /** The release before the last one. Its steps copy every value. */
        public void middleRelease(DataSteps.Steps steps) {
            second(steps, true, value -> value);
        }

        /** @param play changes the value in a step before the last one, for an upgrade that runs all steps at once */
        public void lastRelease(DataSteps.Steps steps, Callback callback, DoubleUnaryOperator play) {
            second(steps, false, play);
            last(steps, callback);
        }

        /** The last release after its author followed the message of the step that stopped. */
        public void correctedRelease(DataSteps.Steps steps, DoubleUnaryOperator play) {
            if (this == PAST_A_CLASS_WITHOUT_THE_COLUMN) {
                second(steps, false, play);
                steps.convert("bare", Money.class, DeclaredBare.class, (old, next) -> true).mayChangeNothing();
                carry(steps, DeclaredBare.class, Back.class, Callback.COPIES);
            } else {
                lastRelease(steps, Callback.COPIES, play);
            }
        }

        public boolean copies(Callback callback) {
            return this != PAST_A_CLASS_WITHOUT_THE_COLUMN
                    && (callback == Callback.COPIES || callback == Callback.COPIES_UNLESS_ZERO);
        }
    }

    private static <O extends Purse> void rename(DataSteps.Steps steps, String id, Class<O> from,
            Class<? extends Purse> to, DoubleUnaryOperator change) {
        steps.convert(id, from, to, (old, next) -> {
            next.amount(change.applyAsDouble(old.amount()));
            return true;
        }).mayChangeNothing();
    }

    private static <O extends Purse, N extends Purse> void carry(DataSteps.Steps steps, Class<O> from, Class<N> to,
            Callback callback) {
        steps.convert("last", from, to, (old, next) -> {
            if (callback == Callback.COPIES || callback == Callback.COPIES_UNLESS_ZERO && old.amount() != 0) {
                next.amount(old.amount());
            }
            return callback != Callback.SKIPS_EVERY_ROW;
        }).mayChangeNothing();
    }

    /** The column keeps its Java name. Only a class between two others does not declare it. */
    public static void sameNameAgain(DataSteps.Steps steps, Callback callback) {
        steps.convert("bare", First.class, Bare.class, (old, next) -> true).mayChangeNothing();
        carry(steps, Bare.class, Back.class, callback == Callback.SKIPS_EVERY_ROW ? callback : Callback.NEVER_COPIES);
    }

    public static void swap(DataSteps.Steps steps, boolean amount, boolean bonus) {
        swap(steps, CurrentSwapped.class, amount, bonus);
    }

    public static void swapPriced(DataSteps.Steps steps) {
        steps.convert("swap", Priced.class, SwappedPriced.class, (old, next) -> {
            next.price = old.label;
            next.label = old.price;
            return true;
        });
    }

    public static void swapAndReturn(DataSteps.Steps steps) {
        swap(steps, Swapped.class, true, true);
        steps.convert("return", Swapped.class, Back.class, (old, next) -> {
            next.balance = old.bonus;
            next.bonus = old.balance;
            return true;
        }).mayChangeNothing();
    }

    private static <N extends Swapped> void swap(DataSteps.Steps steps, Class<N> target, boolean amount, boolean bonus) {
        steps.convert("swap", First.class, target, (old, next) -> {
            if (amount) {
                next.bonus = old.balance;
            }
            if (bonus) {
                next.balance = old.bonus;
            }
            return true;
        }).mayChangeNothing();
    }
}
