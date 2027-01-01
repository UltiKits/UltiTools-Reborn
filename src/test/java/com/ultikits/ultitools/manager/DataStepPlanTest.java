package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.ultikits.ultitools.annotations.Column;

import com.ultikits.testfixtures.datasteps.Wallets;
import com.ultikits.testfixtures.datasteps.Wallets.Cents;
import com.ultikits.testfixtures.datasteps.Wallets.Original;
import com.ultikits.testfixtures.datasteps.Wallets.Values;
import com.ultikits.testfixtures.datasteps.Wallets.Wallet;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.DataSteps;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DataStepPlanTest {
    @TempDir Path folder;

    @Table("wallet")
    @DataSteps.Previous
    static class OptionalId extends Original {
        @DataSteps.OptionalColumn @Column("id") String forbidden;
    }

    @Table("wallet")
    @DataSteps.Previous
    static class NotMapped extends Original {
        @DataSteps.OptionalColumn String forbidden;
    }

    @Table("wallet")
    @DataSteps.Previous
    static class Primitive extends Original {
        @DataSteps.OptionalColumn @Column("level") int forbidden;
    }

    @Table("wallet")
    static class Current extends Values {
        @DataSteps.OptionalColumn @Column("level") Integer forbidden;
    }

    @Table("other")
    static class Other extends BaseDataEntity<String> { }


    private DataScope scope() {
        return new DataScope("Wallets", folder.toFile(),
                Set.of(Original.class, Cents.class, Values.class, Wallet.class, Other.class, StepRecord.class,
                        OptionalId.class, NotMapped.class, Primitive.class, Current.class));
    }

    private void invalid(DataSteps declaration) {
        assertThatThrownBy(() -> DataStepPlan.read(declaration, scope())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesNamesTablesConstraintsAndOwnershipBeforeStorage() {
        invalid(s -> s.convert("a/b", Original.class, Values.class, (a, b) -> true));
        invalid(s -> s.convert("a", Original.class, Other.class, (a, b) -> true));
        invalid(s -> s.convert("a", Original.class, Wallet.class, (a, b) -> true));
        invalid(s -> s.convert("a", Original.class, StepRecord.class, (a, b) -> true));
        DataSteps both = Wallets::declareBoth;
        var restricted = new DataScope("Wallets", folder.toFile(), Set.of(Original.class, Values.class));
        assertThatThrownBy(() -> DataStepPlan.read(both, restricted)).hasMessageContaining(Cents.class.getName());
    }

    @Test
    void requiresAppendOnlyChainEndingInCurrentView() {
        DataSteps incomplete = s -> s.convert("a", Original.class, Cents.class, (a, b) -> true);
        assertThatThrownBy(() -> DataStepPlan.read(incomplete, scope())).hasMessageContaining("Missing final");
        invalid(s -> s.convert("a", Original.class, Original.class, (a, b) -> true));
        invalid(s -> {
            s.convert("a", Original.class, Cents.class, (a, b) -> true);
            s.convert("a", Cents.class, Values.class, (a, b) -> true);
        });
        invalid(s -> {
            s.convert("a", Original.class, Values.class, (a, b) -> true);
            s.convert("b", Cents.class, Values.class, (a, b) -> true);
        });
    }

    @Test
    void onlyNullableHistoricalColumnsCanBeOptional() {
        for (var type : java.util.List.of(OptionalId.class, NotMapped.class, Primitive.class)) {
            DataSteps bad = s -> s.convert("x", type, Values.class, (a, b) -> true);
            assertThatThrownBy(() -> DataStepPlan.read(bad, scope())).hasMessageContaining("forbidden");
        }
        DataSteps bad = s -> s.convert("x", Original.class, Current.class, (a, b) -> true);
        assertThatThrownBy(() -> DataStepPlan.read(bad, scope())).hasMessageContaining("forbidden");
    }

    @Test
    void cannotRelaxZeroWriteGuardInsideCallback() {
        var option = new AtomicReference<DataSteps.Step>();
        DataSteps plan = s -> option.set(s.convert("step", Original.class, Values.class, (a, b) -> true));
        DataStepPlan.read(plan, scope());
        DataSteps fluent = s -> {
            var step = s.convert("fluent", Original.class, Values.class, (a, b) -> true);
            assertThat(step.mayChangeNothing()).isSameAs(step);
        };
        DataStepPlan.read(fluent, scope());
        assertThatThrownBy(() -> option.get().mayChangeNothing()).isInstanceOf(IllegalStateException.class);
    }
}
