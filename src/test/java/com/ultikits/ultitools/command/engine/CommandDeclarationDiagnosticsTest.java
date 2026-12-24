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
import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertSingleLineDiagnostic;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

class CommandDeclarationDiagnosticsTest {
    private final CommandTreeCompiler compiler = new CommandTreeCompiler(new PaperNativeArgumentTypes());

    @Test void compilerReportsMissingExecutorAnnotation() {
        assertSingleLineDiagnostic(compileFailure(new Fixture()), COMMAND_EXECUTOR_ANNOTATION_MISSING,
                Fixture.class.getName(), "@CmdExecutor");
    }

    @Test void compilerReportsEmptyAnnotationAliases() {
        assertSingleLineDiagnostic(compileFailure(new EmptyAliases()), COMMAND_LABELS_MISSING,
                EmptyAliases.class.getName(), "labels");
        org.assertj.core.api.Assertions.assertThat(COMMAND_LABELS_MISSING.getFixText())
                .isEqualTo("Declare at least one root label or alias in the command declaration.");
    }

    @Test void compilerReportsExplicitEmptyLabels() {
        var failure = assertThrows(CommandCompilationException.class, () -> compiler.compile(new Fixture(), "test",
                List.of(), "", false, (ctx, method, values) -> 0, ctx -> 0));
        assertSingleLineDiagnostic(failure.getMessage(), COMMAND_LABELS_MISSING, Fixture.class.getName(), "labels");
    }

    @Test void engineReportsMissingExecutorAnnotation() {
        assertSingleLineDiagnostic(engineFailure(new Fixture()), COMMAND_EXECUTOR_ANNOTATION_MISSING,
                Fixture.class.getName(), "@CmdExecutor");
    }

    @Test void engineReportsEmptyAnnotationAliases() {
        assertSingleLineDiagnostic(engineFailure(new EmptyAliases()), COMMAND_LABELS_MISSING,
                EmptyAliases.class.getName(), "labels");
    }

    @Test void reportsNormalizedDuplicatePath() {
        assertSingleLineDiagnostic(compileFailure(new NormalizedDuplicate()), COMMAND_MAPPING_DUPLICATE_PATH,
                NormalizedDuplicate.class.getName() + "#second", "[two words]", "first");
    }

    @Test void reportsUnusedMethodParameter() {
        assertSingleLineDiagnostic(compileFailure(new UnusedParameter()), COMMAND_PARAMETER_BINDING_MISMATCH,
                UnusedParameter.class.getName() + "#run", "[go]", "extra", "absent from format");
    }

    @Test void reportsUnboundPlaceholder() {
        assertSingleLineDiagnostic(compileFailure(new UnboundPlaceholder()), COMMAND_PARAMETER_BINDING_MISMATCH,
                UnboundPlaceholder.class.getName() + "#run", "[go <missing>]", "missing @CmdParam for missing");
    }

    @Test void reportsNonterminalGreedyPlaceholder() {
        assertSingleLineDiagnostic(compileFailure(new NonterminalGreedy()), COMMAND_GREEDY_POSITION_INVALID,
                NonterminalGreedy.class.getName() + "#run", "[<input...> more]", "greedy parameter must be last");
    }

    @Test void argumentMappingReportsGreedyScalarType() {
        var failure = assertThrows(CommandCompilationException.class,
                () -> ArgumentMapping.of(int.class, true, false, new PaperNativeArgumentTypes(), CommandParsers.SHARED));
        assertSingleLineDiagnostic(failure.getMessage(), COMMAND_GREEDY_TYPE_INVALID, "int", "String or an array");
    }

    @Test void compilerAddsContextWithoutLosingGreedyScalarCode() {
        assertSingleLineDiagnostic(compileFailure(new GreedyScalar()), COMMAND_GREEDY_TYPE_INVALID,
                GreedyScalar.class.getName() + "#run", "[<input...>]", "int", "String or an array");
    }

    @Test void paperAdapterReportsUnmappedJavaType() {
        var failure = assertThrows(CommandCompilationException.class, () -> new PaperNativeArgumentTypes().type(Unmapped.class));
        assertSingleLineDiagnostic(failure.getMessage(), COMMAND_ARGUMENT_TYPE_UNMAPPED, Unmapped.class.getName(), "No mapped argument type");
    }

    @Test void compilerAddsContextWithoutLosingUnmappedTypeCode() {
        assertSingleLineDiagnostic(compileFailure(new UnsupportedType()), COMMAND_ARGUMENT_TYPE_UNMAPPED,
                UnsupportedType.class.getName() + "#run", "[<value>]", Unmapped.class.getName());
    }

    @Test void compilerAddsUnmappedTypeCodeToLegacyAdapterFailure() {
        var legacyCompiler = new CommandTreeCompiler(type -> { throw new CommandCompilationException("legacy adapter detail"); });
        var failure = assertThrows(CommandCompilationException.class, () -> legacyCompiler.compile(new UnsupportedType(),
                "test", (ctx, method, values) -> 0, ctx -> 0));
        assertSingleLineDiagnostic(failure.getMessage(), COMMAND_ARGUMENT_TYPE_UNMAPPED,
                UnsupportedType.class.getName() + "#run", "[<value>]", "legacy adapter detail");
    }

    @Test void sameNameTypeConflictReportsBothTypes() {
        assertSingleLineDiagnostic(compileFailure(new TypeConflict()), COMMAND_MAPPING_NODE_CONFLICT,
                "'n' (int)", "'n' (java.lang.String)");
    }

    @CmdExecutor(alias = "probe") static class TypeConflict extends Fixture {
        @CmdMapping(format = "go <n> count") public void count(@CmdParam("n") int n) { /* Not dispatched. */ }
        @CmdMapping(format = "go <n> text") public void text(@CmdParam("n") String n) { /* Not dispatched. */ }
    }

    @Test void reportsLiteralAndParameterNameCollision() {
        assertSingleLineDiagnostic(compileFailure(new NodeCollision()), COMMAND_MAPPING_NODE_CONFLICT,
                NodeCollision.class.getName() + "#parameter", "[run <item>]", "item", "literal");
    }

    @Test void reportsDuplicatePathForEmptyGreedyArguments() {
        assertSingleLineDiagnostic(compileFailure(new EmptyGreedyCollision()), COMMAND_MAPPING_DUPLICATE_PATH,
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
