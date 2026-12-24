package com.ultikits.ultitools.command.engine;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_MAPPING_DUPLICATE_PATH;
import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_MAPPING_NODE_CONFLICT;
import static com.ultikits.ultitools.exceptions.ErrorCode.COMMAND_PARAMETER_BINDING_MISMATCH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.command.CommandTestExtension;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(CommandTestExtension.class)
class OptionalCommandParameterTest {
    private final List<String> replies = new ArrayList<>();
    private final CommandSender sender = mock(CommandSender.class);

    @Test void omittedParameterReachesTheSameMethodAsNull() throws Exception {
        var fixture = new Deposit();
        run(fixture, "test 5");
        run(fixture, "test 5 gold");
        run(fixture, "test 5  gold ");
        assertThat(fixture.calls).containsExactly("5.0:null", "5.0:gold", "5.0:gold");
    }

    @Test void optionalParameterCanFollowTheLabelAndKeepsTheHelpLiteral() throws Exception {
        var fixture = new Balance();
        run(fixture, "test");
        run(fixture, "test 7");
        run(fixture, "test help");
        assertThat(fixture.calls).containsExactly("null", "7", "help");
    }

    @Test void usageShowsTheDeclaredFormatOnce() throws Exception {
        doAnswer(call -> replies.add(CommandMessageTestSupport.plain(call.getArgument(0))))
                .when(sender).sendMessage(any(Component.class));
        var fixture = new Deposit();
        run(fixture, "test 5 gold extra");
        run(fixture, "test 5 gold extra more");
        assertThat(fixture.calls).isEmpty();
        assertThat(replies).hasSize(2).allSatisfy(reply -> assertThat(reply).endsWith("/test <amount> [currency]"));
    }

    @Test void aSharedCompleterRunsOncePerRequest() {
        var requests = new AtomicInteger();
        var manager = TabCompletionManager.getInstance();
        manager.register("@optionalamount", context -> {
            requests.incrementAndGet();
            return List.of("10");
        });
        try {
            assertThat(CommandTestSupport.suggest(new Completed(), sender, null, "test", new String[]{"1"})).containsExactly("10");
            assertThat(requests).hasValue(1);
        } finally {
            manager.unregister("@optionalamount");
        }
    }

    @Test void bracketsWithoutAMatchingParameterStayALiteral() throws Exception {
        var fixture = new BracketLiteral();
        run(fixture, "test [all]");
        assertThat(fixture.calls).containsExactly("literal");
    }

    @Test void refusesDeclarationsThatAreAmbiguousOrCannotHoldNull() {
        assertRefused(new LiteralSibling(), COMMAND_MAPPING_NODE_CONFLICT, "#pay", "pay <amount> [currency]", "'all'", "payAll");
        assertRefused(new ExplicitShortForm(), COMMAND_MAPPING_DUPLICATE_PATH, "duplicate path");
        assertRefused(new NotLast(), COMMAND_PARAMETER_BINDING_MISMATCH, "optional parameter must be last: [a]");
        assertRefused(new Primitive(), COMMAND_PARAMETER_BINDING_MISMATCH, "[count]", "int", "wrapper type");
        assertRefused(new Repeated(), COMMAND_PARAMETER_BINDING_MISMATCH, "<amount> [amount]", "'amount' is already used", "[amount]");
        assertRefused(new Greedy(), COMMAND_PARAMETER_BINDING_MISMATCH, "[reason...]", "cannot be greedy");
    }

    private void assertRefused(BaseCommandExecutor executor, ErrorCode code, String... details) {
        var failure = catchThrowableOfType(CommandCompilationException.class,
                () -> CommandTestSupport.dispatcher(executor, "test"));
        assertSingleLineDiagnostic(failure.getMessage(), code, details);
    }

    private void run(BaseCommandExecutor executor, String input) throws Exception {
        CommandTestSupport.dispatcher(executor, "test").execute(input, CommandTestSupport.source(sender));
    }

    abstract static class Fixture extends BaseCommandExecutor {
        final List<String> calls = new ArrayList<>();
        Fixture() { super(ValidatorChain.builder().build()); }
        @Override protected void handleHelp(CommandSender sender) { calls.add("help"); }
    }
    @CmdExecutor(alias = "test") static class Deposit extends Fixture {
        @CmdMapping(format = "<amount> [currency]")
        public void deposit(@CmdParam("amount") double amount, @CmdParam("currency") String currency) {
            calls.add(amount + ":" + currency);
        }
    }
    @CmdExecutor(alias = "test") static class Balance extends Fixture {
        @CmdMapping(format = "[page]") public void balance(@CmdParam("page") Integer page) { calls.add(String.valueOf(page)); }
    }
    @CmdExecutor(alias = "test") static class Completed extends Fixture {
        @CmdMapping(format = "<amount> [currency]")
        public void deposit(@CmdParam(value = "amount", suggest = "@optionalamount") String amount,
                @CmdParam("currency") String currency) { calls.add(amount); }
    }
    @CmdExecutor(alias = "test") static class BracketLiteral extends Fixture {
        @CmdMapping(format = "[all]") public void all() { calls.add("literal"); }
    }
    @CmdExecutor(alias = "test") static class LiteralSibling extends Fixture {
        @CmdMapping(format = "pay <amount> [currency]")
        public void pay(@CmdParam("amount") int amount, @CmdParam("currency") String currency) { calls.add(currency); }
        @CmdMapping(format = "pay <amount> all") public void payAll(@CmdParam("amount") int amount) { calls.add("all"); }
    }
    @CmdExecutor(alias = "test") static class ExplicitShortForm extends Fixture {
        @CmdMapping(format = "<amount>") public void one(@CmdParam("amount") int amount) { calls.add("one"); }
        @CmdMapping(format = "<amount> [currency]")
        public void two(@CmdParam("amount") int amount, @CmdParam("currency") String currency) { calls.add("two"); }
    }
    @CmdExecutor(alias = "test") static class NotLast extends Fixture {
        @CmdMapping(format = "[a] [b]") public void run(@CmdParam("a") String a, @CmdParam("b") String b) { calls.add(a + b); }
    }
    @CmdExecutor(alias = "test") static class Primitive extends Fixture {
        @CmdMapping(format = "[count]") public void run(@CmdParam("count") int count) { calls.add("" + count); }
    }
    @CmdExecutor(alias = "test") static class Repeated extends Fixture {
        @CmdMapping(format = "<amount> [amount]") public void run(@CmdParam("amount") String amount) { calls.add(amount); }
    }
    @CmdExecutor(alias = "test") static class Greedy extends Fixture {
        @CmdMapping(format = "[reason...]") public void run(@CmdParam("reason") String reason) { calls.add(reason); }
    }
}
