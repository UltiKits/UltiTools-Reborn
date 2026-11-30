package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.exceptions.ErrorCode.*;
import static com.ultikits.ultitools.utils.DiagnosticAssertions.assertDiagnostic;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class CommandDeclarationDiagnosticsTest {
    private final CommandTreeCompiler compiler = new CommandTreeCompiler(new PaperNativeArgumentTypes());

    @Test void compilerReportsMissingExecutorAnnotation() {
        assertDiagnostic(compileFailure(new Fixture()), COMMAND_EXECUTOR_ANNOTATION_MISSING,
                Fixture.class.getName(), "@CmdExecutor");
    }

    @Test void compilerReportsEmptyAnnotationAliases() {
        assertDiagnostic(compileFailure(new EmptyAliases()), COMMAND_LABELS_MISSING,
                EmptyAliases.class.getName(), "labels");
    }

    @Test void compilerReportsExplicitEmptyLabels() {
        var failure = assertThrows(CommandCompilationException.class, () -> compiler.compile(new Fixture(), "test",
                List.of(), "", false, (ctx, method, values) -> 0, ctx -> 0));
        assertDiagnostic(failure.getMessage(), COMMAND_LABELS_MISSING, Fixture.class.getName(), "labels");
    }

    @Test void engineReportsMissingExecutorAnnotation() {
        assertDiagnostic(engineFailure(new Fixture()), COMMAND_EXECUTOR_ANNOTATION_MISSING,
                Fixture.class.getName(), "@CmdExecutor");
    }

    @Test void engineReportsEmptyAnnotationAliases() {
        assertDiagnostic(engineFailure(new EmptyAliases()), COMMAND_LABELS_MISSING,
                EmptyAliases.class.getName(), "labels");
    }

    @Test void reportsNormalizedDuplicatePath() {
        assertDiagnostic(compileFailure(new NormalizedDuplicate()), COMMAND_MAPPING_DUPLICATE_PATH,
                NormalizedDuplicate.class.getName() + "#second", "[two words]", "first");
    }

    @Test void reportsUnusedMethodParameter() {
        assertDiagnostic(compileFailure(new UnusedParameter()), COMMAND_PARAMETER_BINDING_MISMATCH,
                UnusedParameter.class.getName() + "#run", "[go]", "extra", "absent from format");
    }

    @Test void reportsUnboundPlaceholder() {
        assertDiagnostic(compileFailure(new UnboundPlaceholder()), COMMAND_PARAMETER_BINDING_MISMATCH,
                UnboundPlaceholder.class.getName() + "#run", "[go <missing>]", "missing @CmdParam for missing");
    }

    @Test void reportsNonterminalGreedyPlaceholder() {
        assertDiagnostic(compileFailure(new NonterminalGreedy()), COMMAND_GREEDY_POSITION_INVALID,
                NonterminalGreedy.class.getName() + "#run", "[<input...> more]", "greedy parameter must be last");
    }

    @Test void argumentMappingReportsGreedyScalarType() {
        var failure = assertThrows(CommandCompilationException.class,
                () -> ArgumentMapping.of(int.class, true, new PaperNativeArgumentTypes()));
        assertDiagnostic(failure.getMessage(), COMMAND_GREEDY_TYPE_INVALID, "int", "String or an array");
    }

    @Test void compilerAddsContextWithoutLosingGreedyScalarCode() {
        assertDiagnostic(compileFailure(new GreedyScalar()), COMMAND_GREEDY_TYPE_INVALID,
                GreedyScalar.class.getName() + "#run", "[<input...>]", "int", "String or an array");
    }

    @Test void paperAdapterReportsUnmappedJavaType() {
        var failure = assertThrows(CommandCompilationException.class, () -> new PaperNativeArgumentTypes().type(Unmapped.class));
        assertDiagnostic(failure.getMessage(), COMMAND_ARGUMENT_TYPE_UNMAPPED, Unmapped.class.getName(), "No mapped argument type");
    }

    @Test void compilerAddsContextWithoutLosingUnmappedTypeCode() {
        assertDiagnostic(compileFailure(new UnsupportedType()), COMMAND_ARGUMENT_TYPE_UNMAPPED,
                UnsupportedType.class.getName() + "#run", "[<value>]", Unmapped.class.getName());
    }

    @Test void reportsLiteralAndParameterNameCollision() {
        assertDiagnostic(compileFailure(new NodeCollision()), COMMAND_MAPPING_NODE_CONFLICT,
                NodeCollision.class.getName() + "#parameter", "[run <item>]", "item", "literal");
    }

    @Test void reportsDuplicatePathForEmptyGreedyArguments() {
        assertDiagnostic(compileFailure(new EmptyGreedyCollision()), COMMAND_MAPPING_DUPLICATE_PATH,
                EmptyGreedyCollision.class.getName() + "#greedy", "[go <words...>]", "empty greedy arguments", "plain");
    }

    private String compileFailure(BaseCommandExecutor executor) {
        return assertThrows(CommandCompilationException.class,
                () -> compiler.compile(executor, "test", (ctx, method, values) -> 0, ctx -> 0)).getMessage();
    }

    private static String engineFailure(BaseCommandExecutor executor) {
        try (var ulti = mockStatic(UltiTools.class)) {
            var framework = mock(UltiTools.class);
            ulti.when(UltiTools::getInstance).thenReturn(framework);
            doReturn(mock(LifecycleEventManager.class)).when(framework).getLifecycleManager();
            var engine = new CommandEngine(new PaperNativeArgumentTypes(), Logger.getAnonymousLogger());
            return assertThrows(CommandCompilationException.class,
                    () -> engine.register("owner", "fixture", executor, "", "", false, List.of())).getMessage();
        }
    }

    static class Fixture extends BaseCommandExecutor {
        @Override protected void handleHelp(CommandSender sender) { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = {}) static class EmptyAliases extends Fixture { }

    @CmdExecutor(alias = "probe") static class NormalizedDuplicate extends Fixture {
        @CmdMapping(format = "TWO  WORDS") public void first() { /* Not dispatched. */ }
        @CmdMapping(format = "two words") public void second() { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class UnusedParameter extends Fixture {
        @CmdMapping(format = "go") public void run(@CmdParam("extra") String extra) { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class UnboundPlaceholder extends Fixture {
        @CmdMapping(format = "go <missing>") public void run() { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class NonterminalGreedy extends Fixture {
        @CmdMapping(format = "<input...> more") public void run(@CmdParam("input") String input) { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class GreedyScalar extends Fixture {
        @CmdMapping(format = "<input...>") public void run(@CmdParam("input") int input) { /* Not dispatched. */ }
    }

    private record Unmapped(String value) { }

    @CmdExecutor(alias = "probe") static class UnsupportedType extends Fixture {
        @CmdMapping(format = "<value>") public void run(@CmdParam("value") Unmapped value) { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class NodeCollision extends Fixture {
        @CmdMapping(format = "run item") public void literal() { /* Not dispatched. */ }
        @CmdMapping(format = "run <item>") public void parameter(@CmdParam("item") String item) { /* Not dispatched. */ }
    }

    @CmdExecutor(alias = "probe") static class EmptyGreedyCollision extends Fixture {
        @CmdMapping(format = "go") public void plain() { /* Not dispatched. */ }
        @CmdMapping(format = "go <words...>") public void greedy(@CmdParam("words") String[] words) { /* Not dispatched. */ }
    }
}
