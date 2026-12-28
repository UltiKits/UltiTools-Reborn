package com.ultikits.ultitools.command.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.commands.tabcomplete.MaterialsCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.utils.ReflectionUtil;
import io.papermc.paper.command.brigadier.CommandSourceStack;

class CompletionCostTest {
    private final Fixture fixture = new Fixture();
    private final CommandSender sender = mock(CommandSender.class);
    private final CommandSourceStack source = CommandTestSupport.source(sender);
    private final CommandDispatcher<CommandSourceStack> dispatcher = CommandTestSupport.dispatcher(fixture, "test");

    private List<String> complete(String input) {
        return dispatcher.getCompletionSuggestions(dispatcher.parse(input, source)).join().getList()
                .stream().map(Suggestion::getText).toList();
    }

    @Test void sharedMethodRunsOncePerRequestEvenWithDifferentSpellings() {
        when(sender.hasPermission("second")).thenReturn(true);
        assertThat(complete("test pick ")).containsExactly("alpha", "beta");
        assertThat(fixture.calls).isOne();
        assertThat(complete("test pick b")).containsExactly("beta");
        assertThat(fixture.calls).isEqualTo(2);
    }

    @Test void namedProviderStillSeesEachMapping() {
        var names = new ArrayList<String>();
        var manager = TabCompletionManager.getInstance();
        manager.register("@cost-test", ctx -> {
            names.add(ctx.getMatchedMethod().getName());
            return List.of(names.getLast());
        });
        try {
            assertThat(complete("test named ")).containsExactly("first", "second");
            assertThat(names).containsExactly("first", "second");
        } finally {
            manager.unregister("@cost-test");
        }
    }

    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.LOCALE)
    void turkishLowercaseIMatchesAsciiMaterialNames() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr"));
            var materials = new MaterialsCompleter();
            assertThat(materials.complete(TabCompletionContext.of(sender, "test", new String[]{"i"}))).contains("IRON_INGOT");
            assertThat(materials.complete(TabCompletionContext.of(sender, "test", new String[]{"I"}))).contains("IRON_INGOT");
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test void expandedLowercasePrefixMatchesDottedCapitalI() {
        var manager = TabCompletionManager.getInstance();
        manager.register("@cost-test", ctx -> List.of("\u0130x"));
        try {
            assertThat(complete("test named i\u0307")).containsExactly("\u0130x");
        } finally {
            manager.unregister("@cost-test");
        }
    }

    @Test void noAnnotationWalkAfterCompilation() {
        try (var annotations = mockStatic(MergedAnnotationResolver.class, CALLS_REAL_METHODS)) {
            assertThat(complete("test pick a")).containsExactly("alpha");
            annotations.verifyNoInteractions();
        }
    }

    @Test void methodHierarchyIsNotRescanned() {
        try (var reflection = mockStatic(ReflectionUtil.class, CALLS_REAL_METHODS)) {
            assertThat(complete("test pick a")).containsExactly("alpha");
            reflection.verify(() -> ReflectionUtil.getAllMethods(Fixture.class), never());
        }
    }

    @Test void unrelatedDescendantIsNotVisited() {
        assertThat(complete("test pick a")).containsExactly("alpha");
        verify(sender, never()).hasPermission("deep");
    }

    @Test void hiddenLiteralDoesNotMaskArgumentAndPermissionChangesAreLive() {
        assertThat(complete("test route secret ")).containsExactly("next");
        when(sender.hasPermission("hidden")).thenReturn(true);
        assertThat(complete("test route secret ")).containsExactly("admin");
        when(sender.hasPermission("hidden")).thenReturn(false);
        assertThat(complete("test route secret ")).containsExactly("next");
    }

    @Test void materialIndexMatchesOriginalOrderWithoutRescanning() {
        var materials = new MaterialsCompleter();
        var expected = java.util.Arrays.stream(Material.values()).map(Material::name)
                .filter(name -> !name.startsWith("LEGACY_")).sorted().toList();
        var empty = TabCompletionContext.of(sender, "test", new String[]{""});
        assertThat(materials.complete(empty)).containsExactlyElementsOf(expected);
        try (var enums = mockStatic(Material.class, CALLS_REAL_METHODS)) {
            assertThat(materials.complete(empty)).containsExactlyElementsOf(expected);
            enums.verify(Material::values, never());
        }
    }

    @Test void materialKeyIndexMatchesFullScanForBothSpellings() {
        var type = new MaterialArgumentType();
        for (String input : List.of("", "m", "mine", "minecraft:", "minecraft:sto", "STO", "stone", "unknown:")) {
            var builder = new SuggestionsBuilder(input, 0);
            for (Material material : Material.values()) {
                if (material.isLegacy()) continue;
                var key = material.getKey();
                if (key.asString().startsWith(builder.getRemainingLowerCase())
                        || key.getKey().startsWith(builder.getRemainingLowerCase())) builder.suggest(key.asString());
            }
            var actual = type.listSuggestions(null, new SuggestionsBuilder(input, 0));
            assertThat(actual.join().getList()).as(input).containsExactlyElementsOf(builder.build().getList());
        }
    }

    @Test void filteredPathMatchesEagerCopyAcrossPermissionChanges() {
        var compiled = new CommandTreeCompiler(new StringNativeArgumentTypes()).compile(fixture, "test",
                (context, method, values) -> 1, context -> 1);
        var original = new CommandDispatcher<CommandSourceStack>();
        original.getRoot().addChild(compiled.tree());
        for (boolean granted : List.of(false, true, false)) {
            when(sender.hasPermission("hidden")).thenReturn(granted);
            when(sender.hasPermission("second")).thenReturn(granted);
            for (String input : List.of("test pick ", "test pick a", "test pick alpha ",
                    "test route secret ", "test route something ")) {
                assertThat(complete(input)).as(input + " granted=" + granted)
                        .containsExactlyElementsOf(CommandTestSupport.clientSuggestions(original, input, source));
            }
        }
    }

    @CmdExecutor(alias = "test")
    static class Fixture extends BaseCommandExecutor {
        int calls;
        @CmdMapping(format = "pick <x> a")
        public void a(@CmdParam(value = "x", suggest = "choices") String x) { /* Fixture. */ }
        @CmdMapping(format = "pick <x> b", permission = "second")
        public void b(@CmdParam(value = "x", suggest = "choices()") String x) { /* Fixture. */ }
        @CmdMapping(format = "named <x> a")
        public void first(@CmdParam(value = "x", suggest = "@cost-test") String x) { /* Fixture. */ }
        @CmdMapping(format = "named <x> b")
        public void second(@CmdParam(value = "x", suggest = "@cost-test") String x) { /* Fixture. */ }
        @CmdMapping(format = "route secret admin", permission = "hidden")
        public void admin() { /* Fixture. */ }
        @CmdMapping(format = "route <x> next")
        public void route(@CmdParam("x") String x) { /* Fixture. */ }
        @CmdMapping(format = "other open")
        public void open() { /* Fixture. */ }
        @CmdMapping(format = "other restricted deep", permission = "deep")
        public void restricted() { /* Fixture. */ }
        @SuppressWarnings("PMD.UnusedPrivateMethod") // Resolved reflectively from @CmdParam.suggest.
        private List<String> choices() { calls++; return List.of("beta", "alpha"); }
        @Override protected void handleHelp(CommandSender sender) { /* Fixture. */ }
    }
}
