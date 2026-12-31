package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.LocaleResolver;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.layout.ButtonPart;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import java.util.Map;
import com.ultikits.ultitools.ui.ChoiceInput;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import io.papermc.paper.dialog.DialogResponseView;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DialogMapperTest {
    private final Player viewer = mock(Player.class);
    private final LocaleResolver locales = mock(LocaleResolver.class);
    private final InMemoryMessages messages = new InMemoryMessages("ultitools", locales);
    private final DialogMapper mapper = new DialogMapper(messages);

    @BeforeEach
    void setUp() {
        when(locales.resolve(viewer)).thenReturn(Locale.US);
        when(locales.fallback()).thenReturn(Locale.US);
    }

    @Test
    void notice_mapsTitleBodyOrderAndDefaultButtonKey() {
        when(locales.resolve(viewer)).thenReturn(Locale.US);
        DialogModel model = mapper.map(Notice.builder(Text.plain("Title"))
                .addBody(Text.plain("one")).addBody(Text.plain("two")).build(), viewer, true);
        assertThat(model.title()).isEqualTo(Component.text("Title"));
        assertThat(model.body()).containsExactly(Component.text("one"), Component.text("two"));
        assertThat(model.inputs()).isEmpty();
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.NOTICE);
        assertThat(model.buttons()).containsExactly(new DialogModel.Button(Component.text("ultitools:ui.ok"), null, new ButtonRole.Ack()));
        assertThat(model.exit()).isNull();
        assertThat(model.escapeCloses()).isTrue();
    }

    @Test
    void confirm_mapsDefaultKeysAndCustomLabels() {
        when(locales.resolve(viewer)).thenReturn(Locale.US);
        DialogModel defaults = mapper.map(Confirm.builder(Text.plain("Confirm"))
                .addBody(Text.plain("question")).build(), viewer, true);
        assertThat(defaults.title()).isEqualTo(Component.text("Confirm"));
        assertThat(defaults.body()).containsExactly(Component.text("question"));
        assertThat(defaults.kind()).isEqualTo(DialogModel.Kind.CONFIRMATION);
        assertThat(defaults.buttons()).containsExactly(
                new DialogModel.Button(Component.text("ultitools:ui.yes"), null, new ButtonRole.Yes()),
                new DialogModel.Button(Component.text("ultitools:ui.no"), null, new ButtonRole.No()));
        DialogModel custom = mapper.map(Confirm.builder(Text.plain("t"))
                .yes(Text.plain("accept")).no(Text.plain("decline")).build(), viewer, true);
        assertThat(custom.buttons()).extracting(DialogModel.Button::label)
                .containsExactly(Component.text("accept"), Component.text("decline"));
    }

    @Test
    void form_mapsEveryControlAndPositionalIds() {
        when(locales.resolve(viewer)).thenReturn(Locale.US);
        Value first = new Value(1);
        Value second = new Value(2);
        Form form = Form.builder(Text.plain("Form"))
                .addBody(Text.plain("details"))
                .input(TextInput.builder("name", Text.plain("Name")).initial("hi").maxLength(16).maxLines(3).build())
                .input(ToggleInput.of("flag", Text.plain("Flag"), true))
                .input(ChoiceInput.of("mode", Text.plain("Mode"), List.of(
                        ChoiceOption.of(first, Text.plain("a")), ChoiceOption.of(second, Text.plain("b"))), second))
                .input(SliderInput.builder("level", Text.plain("Level"), -1, 10).step(0.5).initial(2.5).build())
                .build();
        DialogModel model = mapper.map(form, viewer, true);
        assertThat(model.title()).isEqualTo(Component.text("Form"));
        assertThat(model.body()).containsExactly(Component.text("details"));
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.NOTICE);
        assertThat(model.buttons()).containsExactly(new DialogModel.Button(Component.text("ultitools:ui.submit"), null, new ButtonRole.Submit()));
        assertThat(model.inputs()).containsExactly(
                new DialogModel.Text("i0", Component.text("Name"), "hi", 16, 3),
                new DialogModel.Toggle("i1", Component.text("Flag"), true),
                new DialogModel.Single("i2", Component.text("Mode"), List.of(
                        new DialogModel.Option("0", Component.text("a"), false), new DialogModel.Option("1", Component.text("b"), true))),
                new DialogModel.Range("i3", Component.text("Level"), -1f, 10f, 0.5f, 2.5f));
    }

    @Test
    void emptyChoiceRequiresAMessageAndKeepsValidationWhenPopulated() {
        var title = Text.plain("Pick");
        var message = Text.plain("None");
        var builder = Choice.<Integer>builder(title);
        assertThatThrownBy(builder::build).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("emptyMessage");
        var empty = builder.emptyMessage(message).build();
        assertThat(empty.options()).isEmpty();
        assertThat(empty.emptyMessage()).isEqualTo(message);
        assertThat(empty).isEqualTo(builder.build()).hasSameHashCodeAs(builder.build());
        assertThat(empty.toString()).contains("emptyMessage=", "None");
        assertThat(empty).isNotEqualTo(builder.emptyMessage(title).build());
        var populated = builder.option(1, title).build();
        assertThat(mapper.map(populated, viewer, false)).isEqualTo(mapper.map(
                Choice.<Integer>builder(title).option(1, title).build(), viewer, false));
        assertThatThrownBy(() -> builder.option(1, message).build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate");
    }

    @Test
    void emptyChoiceKeepsThePopulatedPageExitLabel() {
        var labels = UiPage.Labels.DEFAULT.withOk(Text.plain("Accept")).withCancel(Text.plain("Return"));
        var builder = Choice.<Integer>builder(Text.plain("Pick")).emptyMessage(Text.plain("None"));
        var empty = mapper.page(builder.build(), viewer, false, null, labels);
        var populated = mapper.page(builder.option(1, Text.plain("One")).build(), viewer, false, null, labels);
        assertThat(populated.exit().label()).isEqualTo(Component.text("Return"));
        assertThat(empty.buttons()).containsExactly(populated.exit());
    }

    @Test
    void emptyChoiceMapsToOneExitOnBothSurfaces() {
        var indices = new ArrayList<Integer>();
        var theme = Theme.LIGHT.toBuilder().style(ButtonPart.LABEL, (style, state) -> {
            indices.add(state.index());
            return style;
        }).build();
        var choice = Choice.<Integer>builder(Text.plain("Pick")).columns(3).theme(theme)
                .status(Text.plain("Status")).summary(Text.plain("Today")).addBody(Text.plain("Items"))
                .cancel(Text.plain("Back")).emptyMessage(Text.plain("None")).build();
        var layout = new PanelLayout(PanelTheme.read(Map.of(), warning -> { throw new AssertionError(warning); }));
        for (var model : List.of(mapper.map(choice, viewer, false), mapper.page(choice, viewer, false, null))) {
            assertThat(model.kind()).isEqualTo(DialogModel.Kind.EXIT_ONLY);
            assertThat(model.title()).isEqualTo(Component.text("Pick"));
            assertThat(PaperDialogPresenter.body(model)).containsExactly(Component.text("Status"),
                    Component.text("Today"), Component.text("Items"), Component.text("None"));
            assertThat(model.columns()).isOne();
            assertThat(model.exit()).isNull();
            assertThat(model.escapeCloses()).isTrue();
            assertThat(model.buttons()).containsExactly(
                    new DialogModel.Button(Component.text("Back"), null, new ButtonRole.Cancel()));
            var panel = layout.layout(model).page();
            assertThat(panel.notice()).isTrue();
            assertThat(panel.escapeCloses()).isTrue();
            assertThat(panel.exit()).isNull();
            assertThat(panel.actions()).extracting(PanelLayout.Action::role).containsExactly(new ButtonRole.Cancel());
        }
        assertThat(indices).isNotEmpty().containsOnly(-1);
    }

    @Test
    void choice_mapsValuesByIndexAndPreservesTooltips() {
        Choice<Value> choice = Choice.<Value>builder(Text.plain("Pick"))
                .addBody(Text.plain("choose one"))
                .option(new ChoiceOption<>(new Value(1), Text.plain("a"), Text.plain("tip")))
                .option(new Value(2), Text.plain("b")).build();
        DialogModel model = mapper.map(choice, viewer, true);
        assertThat(model.title()).isEqualTo(Component.text("Pick"));
        assertThat(model.body()).containsExactly(Component.text("choose one"));
        assertThat(model.kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
        assertThat(model.buttons()).containsExactly(
                new DialogModel.Button(Component.text("a"), Component.text("tip"), new ButtonRole.Pick(0)),
                new DialogModel.Button(Component.text("b"), null, new ButtonRole.Pick(1)));
        assertThat(model.exit()).isNull();
    }

    @Test
    void allTextPositions_renderInEachViewersLocale() {
        MessageKey key = MessageKey.of("probe", "text");
        messages.put(key, Locale.US, "English");
        messages.put(key, Locale.SIMPLIFIED_CHINESE, "Chinese");
        Text translated = Text.of(key);
        for (Locale locale : List.of(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            when(locales.resolve(viewer)).thenReturn(locale);
            Component expected = Component.text(locale.equals(Locale.US) ? "English" : "Chinese");
            DialogModel notice = mapper.map(Notice.builder(translated).addBody(translated).button(translated).build(), viewer, true);
            assertThat(notice.title()).isEqualTo(expected);
            assertThat(notice.body()).containsExactly(expected);
            assertThat(notice.buttons().getFirst().label()).isEqualTo(expected);
            DialogModel form = mapper.map(Form.builder(translated)
                    .input(ChoiceInput.of("pick", translated, List.of(ChoiceOption.of(1, translated))))
                    .submit(translated).build(), viewer, true);
            assertThat(form.inputs().getFirst().label()).isEqualTo(expected);
            assertThat(((DialogModel.Single) form.inputs().getFirst()).options().getFirst().display()).isEqualTo(expected);
            DialogModel choice = mapper.map(Choice.<Integer>builder(translated)
                    .option(new ChoiceOption<>(1, translated, translated)).build(), viewer, true);
            assertThat(choice.buttons().getFirst().tooltip()).isEqualTo(expected);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "zh"})
    void defaultButtons_renderBundledFrameworkCatalogues(String language, @TempDir Path temporary) {
        when(locales.resolve(viewer)).thenReturn(Locale.forLanguageTag(language));
        try (TextEngine engine = new TextEngine(locales, Logger.getAnonymousLogger(),
                TextEngine.class.getProtectionDomain().getCodeSource().getLocation(), temporary.resolve("messages"))) {
            DialogMapper bundledMapper = new DialogMapper(engine.messagesFor(MessageKey.FRAMEWORK_NAMESPACE));
            DialogModel notice = bundledMapper.map(Notice.builder(Text.plain("Notice")).build(), viewer, false);
            DialogModel confirm = bundledMapper.map(Confirm.builder(Text.plain("Confirm")).build(), viewer, false);
            DialogModel form = bundledMapper.map(Form.builder(Text.plain("Form"))
                    .input(ToggleInput.of("flag", Text.plain("Flag"), false)).build(), viewer, false);
            List<Component> expected = language.equals("en")
                    ? List.of(Component.text("OK"), Component.text("Yes"), Component.text("No"),
                            Component.text("Submit"), Component.text("Cancel"))
                    : List.of(Component.text("\u786e\u5b9a"), Component.text("\u662f"), Component.text("\u5426"),
                            Component.text("\u63d0\u4ea4"), Component.text("\u53d6\u6d88"));
            assertThat(List.of(notice.buttons().getFirst().label(), confirm.buttons().getFirst().label(),
                    confirm.buttons().get(1).label(), form.buttons().getFirst().label(), form.buttons().get(1).label()))
                    .containsExactlyElementsOf(expected);
            DialogModel choice = bundledMapper.map(Choice.<Integer>builder(Text.plain("Choice"))
                    .option(1, Text.plain("One")).build(), viewer, false);
            assertThat(choice.exit()).isNotNull();
            assertThat(choice.exit().label()).isEqualTo(expected.getLast());
            var empty = Choice.<Integer>builder(Text.plain("Pick")).emptyMessage(Text.plain("None")).build();
            assertThat(bundledMapper.map(empty, viewer, false).buttons())
                    .containsExactly(new DialogModel.Button(expected.getFirst(), null, new ButtonRole.Cancel()));
            assertThat(bundledMapper.page(empty, viewer, false, null).buttons()).containsExactly(choice.exit());
        }
    }

    @Test
    void grid_isRejectedAndModelCollectionsAreDefensive() {
        assertThatThrownBy(() -> mapper.map(Grid.builder(Text.plain("grid"), 1).build(), viewer, true))
                .isInstanceOf(IllegalArgumentException.class);
        List<Component> lines = new ArrayList<>(List.of(Component.text("line")));
        List<DialogModel.Option> options = new ArrayList<>(List.of(new DialogModel.Option("0", Component.text("one"), true)));
        DialogModel.Single single = new DialogModel.Single("pick", Component.text("Pick"), options);
        DialogModel model = new DialogModel(Component.text("t"), lines, List.of(single), List.of(), null, DialogModel.Kind.NOTICE, true);
        lines.clear();
        options.clear();
        assertThat(model.body()).hasSize(1);
        assertThat(single.options()).hasSize(1);
        assertThatThrownBy(() -> model.body().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> single.options().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void retryRestoresEveryInput() {
        var label = Text.plain("Field");
        var text = TextInput.builder("name", label).build();
        var flag = ToggleInput.of("flag", label, false);
        var mode = ChoiceInput.of("mode", label, List.of(ChoiceOption.of(1, label), ChoiceOption.of(2, label)));
        var level = SliderInput.builder("level", label, 0, 10).step(0.5).build();
        var form = Form.builder(label).input(text).input(flag).input(mode).input(level).build();
        var values = FormResponse.of(form, Map.of(text, "Ada", flag, true, mode, 2, level, 7.5));
        var inputs = mapper.page(form, viewer, false, new DialogMapper.Retry(values, label)).inputs();
        assertThat(inputs.toString()).isEqualTo("[Text[i0], Toggle[i1], Single[i2], Range[i3]]");
        assertThat(((DialogModel.Single) inputs.get(2)).options().toString()).isEqualTo("[Option[0], Option[1]]");
        assertThat(((DialogModel.Text) inputs.get(0)).initial()).isEqualTo("Ada");
        assertThat(((DialogModel.Toggle) inputs.get(1)).initial()).isTrue();
        assertThat(((DialogModel.Single) inputs.get(2)).options()).extracting(DialogModel.Option::initial)
                .containsExactly(false, true);
        assertThat(((DialogModel.Range) inputs.get(3)).initial()).isEqualTo(7.5f);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 3})
    void form_reservedCallbackKeyIsIsolatedForEveryControl(int reservedPosition) {
        List<String> keys = new ArrayList<>(List.of("name", "flag", "mode", "level"));
        keys.set(reservedPosition, "id");
        TextInput text = TextInput.builder(keys.get(0), Text.plain("Name")).build();
        ToggleInput toggle = ToggleInput.of(keys.get(1), Text.plain("Flag"), false);
        ChoiceInput<String> single = ChoiceInput.of(keys.get(2), Text.plain("Mode"), List.of(
                ChoiceOption.of("first", Text.plain("same")), ChoiceOption.of("second", Text.plain("same"))));
        SliderInput slider = SliderInput.builder(keys.get(3), Text.plain("Level"), 0, 10).step(0.5).build();
        Form form = Form.builder(Text.plain("Form")).input(text).input(toggle).input(single).input(slider).build();
        DialogModel model = mapper.map(form, viewer, false);
        assertThat(model.inputs()).extracting(DialogModel.Input::key)
                .containsExactly("i0", "i1", "i2", "i3")
                .doesNotContain("id").doesNotContainAnyElementsOf(form.inputs().stream().map(FormInput::key).toList());
        DialogResponseView response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn("answer");
        when(response.getBoolean("i1")).thenReturn(true);
        when(response.getText("i2")).thenReturn("1");
        when(response.getFloat("i3")).thenReturn(7.5f);
        DialogAnswers answers = new DialogAnswers(mock(Logger.class));
        UiResult<?> result = answers.read(form, new ButtonRole.Submit(), response, "Probe");
        assertThat(result).isInstanceOf(UiResult.Completed.class);
        FormResponse values = (FormResponse) result.value();
        assertThat(values.get(text)).isEqualTo("answer");
        assertThat(values.get(toggle)).isTrue();
        assertThat(values.get(single)).isEqualTo("second");
        assertThat(values.get(slider)).isEqualTo(7.5);
    }

    @Test
    void form_keysDifferingOnlyByCaseCannotEnterTheBackend() {
        assertThat(TextInput.builder("id", Text.plain("ID")).build().key()).isEqualTo("id");
        assertThatThrownBy(() -> TextInput.builder("ID", Text.plain("ID")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("[a-z0-9_]+");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void choice_identicalRenderedLabelsKeepDistinctPositionalAnswers(int index) {
        Value first = new Value(1);
        Value second = new Value(2);
        MessageKey key = MessageKey.of("probe", "same");
        messages.put(key, Locale.US, "same");
        Choice<Value> choice = Choice.<Value>builder(Text.plain("Pick"))
                .option(first, Text.plain("same")).option(second, Text.of(key)).build();
        DialogModel model = mapper.map(choice, viewer, false);
        assertThat(model.buttons()).extracting(DialogModel.Button::label)
                .containsExactly(Component.text("same"), Component.text("same"));
        DialogAnswers answers = new DialogAnswers(mock(Logger.class));
        assertThat(answers.read(choice, model.buttons().get(index).role(), null, "Probe").value())
                .isSameAs(index == 0 ? first : second);
    }

    private record Value(int value) {
        @Override public String toString() { return "same"; }
    }

    @Test
    void semanticContentSurvivesMappingAndPlainRendering() {
        UiIcon head = UiIcon.head(java.util.UUID.randomUUID());
        UiIcon item;
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        try {
            org.mockbukkit.mockbukkit.MockBukkit.mock();
            item = UiIcon.item(org.bukkit.Material.BOOK);
            assertThatThrownBy(() -> UiIcon.item(org.bukkit.Material.WATER)).isInstanceOf(IllegalArgumentException.class);
        } finally {
            com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
        }
        var option = ChoiceOption.builder(1, Text.plain("Open")).icon(head).tone(Tone.INFO)
                .tooltip(Text.plain("hint")).detail(Text.plain("world")).build();
        var choice = Choice.<Integer>builder(Text.plain("Title")).icon(item).status(Text.plain("done"))
                .summary(Text.plain("1/2")).addBody(Text.plain("body")).columns(2)
                .option(option).option(2, Text.plain("Next")).cancel(Text.plain("Back")).build();
        DialogModel model = mapper.map(choice, viewer, false);
        assertThat(model.icon()).isEqualTo(item);
        assertThat(model.columns()).isEqualTo(2);
        assertThat(model.exit().label()).isEqualTo(Component.text("Back"));
        assertThat(model.exit().role()).isInstanceOf(ButtonRole.Cancel.class);
        assertThat(model.body()).containsExactly(Component.text("body"));
        assertThat(PaperDialogPresenter.body(model)).containsExactly(
                Component.text("done"), Component.text("1/2"), Component.text("body"));
        var button = model.buttons().getFirst();
        assertThat(button.icon()).isEqualTo(head);
        assertThat(button.tone()).isEqualTo(Tone.INFO);
        assertThat(button.tooltip()).isEqualTo(Component.text("hint"));
        assertThat(button.role()).isEqualTo(new ButtonRole.Pick(0));
        assertThat(button.detail()).isEqualTo(Component.text("world"));
        Component expected = Component.empty().append(Component.text("Open")).append(Component.text(" · "))
                .append(Component.text("world"));
        assertThat(PaperDialogPresenter.label(button.label(), button.detail())).isEqualTo(expected);
        var form = Form.builder(Text.plain("Title")).icon(head).summary(Text.plain("summary"))
                .status(Text.plain("status")).input(ChoiceInput.of("pick", Text.plain("Pick"), List.of(option))).build();
        var mapped = mapper.map(form, viewer, true);
        var entry = ((DialogModel.Single) mapped.inputs().getFirst()).options().getFirst();
        assertThat(PaperDialogPresenter.label(entry.display(), entry.detail())).isEqualTo(expected);
        assertThat(mapped.icon()).isEqualTo(head);
        assertThat(PaperDialogPresenter.body(mapped)).containsExactly(Component.text("status"), Component.text("summary"));
    }

    @Test
    void legacyContentPassesThroughUnchanged() {
        Text title = Text.plain("Title");
        Text line = Text.plain("line");
        var legacy = new ChoiceOption<>(1, title, null);
        assertThat(ChoiceOption.builder(1, title).build()).isEqualTo(legacy).isEqualTo(ChoiceOption.of(1, title));
        for (var intent : List.of(Notice.builder(title).addBody(line).build(),
                Confirm.builder(title).addBody(line).build(),
                Choice.<Integer>builder(title).addBody(line).option(legacy).build(),
                Form.builder(title).addBody(line).input(ChoiceInput.of("id", line, List.of(legacy))).build())) {
            for (boolean escape : List.of(true, false)) {
                var model = mapper.map(intent, viewer, escape);
                assertThat(model.columns()).isEqualTo(intent instanceof Confirm ? 2 : 1);
                assertThat(model.escapeCloses()).isEqualTo(intent instanceof Confirm || escape);
                assertThat(PaperDialogPresenter.body(model)).isSameAs(model.body()).containsExactly(Component.text("line"));
                for (var button : model.buttons()) {
                    assertThat(PaperDialogPresenter.label(button.label(), button.detail())).isSameAs(button.label());
                    assertThat(button.tone()).isEqualTo(button.role() instanceof ButtonRole.Yes ? Tone.PRIMARY : Tone.DEFAULT);
                }
                if (intent instanceof Choice<?>) {
                    assertThat(model.exit() == null).isEqualTo(escape);
                }
            }
        }
    }

    @Test
    void headersAndToneArePartOfTheValue() {
        Text title = Text.plain("Title");
        UiIcon icon = UiIcon.head(java.util.UUID.randomUUID());
        var builder = Confirm.builder(title).icon(icon).summary(title).status(title);
        var first = builder.build();
        var second = builder.yesTone(Tone.DANGER).build();
        assertThat(first).isNotEqualTo(second);
        assertThat(second).hasToString(builder.build().toString());
        assertThat(mapper.map(second, viewer, true).buttons().getLast().tone()).isEqualTo(Tone.DANGER);
        var notice = Notice.builder(title).icon(icon).summary(title).status(title).build();
        assertThat(notice).isNotEqualTo(Notice.builder(title).build());
        for (var intent : List.of(notice, second)) {
            var model = mapper.map(intent, viewer, true);
            assertThat(model.icon()).isEqualTo(icon);
            assertThat(model.status()).isEqualTo(Component.text("Title"));
            assertThat(model.summary()).isEqualTo(Component.text("Title"));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4})
    void rejectsInvalidColumns(int columns) {
        assertThatThrownBy(() -> Choice.builder(Text.plain("T")).columns(columns).option(1, Text.plain("A")).build())
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("columns");
    }

    @Test
    void pagePanelsPreserveLeaveAndEscape() {
        messages.put(MessageKey.of("ultitools", "ui.leave"), Locale.US, "Leave");
        var layout = new PanelLayout(PanelTheme.read(Map.of(), warning -> { throw new AssertionError(warning); }));
        var title = Text.plain("Title");
        var choice = Choice.<Integer>builder(title).option(1, title).cancel(title).build();
        var notice = Notice.builder(title).button(title).build();
        var confirm = Confirm.builder(title).yes(title).no(title).build();
        for (var intent : List.of(choice, notice, confirm)) {
            var model = mapper.page(intent, viewer, false, null);
            var panel = layout.layout(model).page();
            assertThat(panel.escapeCloses()).isTrue();
            assertThat(panel.exit().role()).isSameAs(model.exit().role()).isInstanceOf(ButtonRole.Cancel.class);
            assertThat(panel.actions()).extracting(PanelLayout.Action::role)
                    .containsExactlyElementsOf(model.buttons().stream().map(DialogModel.Button::role).toList());
        }
        var waiting = mapper.page(Notice.builder(Text.plain("处理中…")).button(title).build(), viewer, true, null);
        var panel = layout.layout(waiting).page();
        assertThat(panel.notice()).isTrue();
        assertThat(panel.escapeCloses()).isTrue();
        assertThat(panel.actions()).extracting(PanelLayout.Action::role).containsExactly(new ButtonRole.Cancel());
    }

    @Test
    void orderIsResolvedAtBuildTimeAndBelongsToTheValue() {
        var builder = Confirm.builder(Text.plain("Delete"));
        assertThat(builder.build().cancelFirst()).isFalse();
        var automatic = builder.yesTone(Tone.DANGER).build();
        assertThat(automatic.cancelFirst()).isTrue();
        assertThat(builder.yesTone(Tone.PRIMARY).build().cancelFirst()).isFalse();
        var explicit = builder.cancelFirst().yesTone(Tone.DANGER).build();
        var optOut = builder.cancelFirst(false).build();
        assertThat(automatic).isEqualTo(explicit).hasSameHashCodeAs(explicit).isNotEqualTo(optOut);
        assertThat(automatic.toString()).contains("cancelFirst=true");
        assertThat(optOut.toString()).contains("cancelFirst=false");
        var standalone = mapper.map(optOut, viewer, false);
        var page = mapper.page(optOut, viewer, false, null);
        assertThat(standalone.exit()).isNull();
        assertThat(page.exit().role()).isEqualTo(new ButtonRole.Cancel());
        for (var model : List.of(standalone, page)) {
            assertThat(model.buttons()).extracting(DialogModel.Button::role)
                    .containsExactly(new ButtonRole.Yes(), new ButtonRole.No());
        }
    }

    @Test
    void dangerPlacesNoFirstAndKeepsExitIndependentOnBothSurfaces() {
        messages.put(MessageKey.of("ultitools", "ui.leave"), Locale.US, "Leave");
        var layout = new PanelLayout(PanelTheme.read(Map.of(), warning -> { throw new AssertionError(warning); }));
        var confirm = Confirm.builder(Text.plain("Delete?")).yesTone(Tone.DANGER)
                .yes(Text.plain("Delete")).no(Text.plain("Keep")).build();
        for (var model : List.of(mapper.map(confirm, viewer, false), mapper.page(confirm, viewer, false, null))) {
            assertThat(model.buttons()).extracting(DialogModel.Button::role)
                    .containsExactly(new ButtonRole.No(), new ButtonRole.Yes());
            assertThat(model.buttons()).extracting(DialogModel.Button::label)
                    .containsExactly(Component.text("Keep"), Component.text("Delete"));
            assertThat(model.kind()).isEqualTo(DialogModel.Kind.MULTI_ACTION);
            assertThat(model.columns()).isEqualTo(2);
            assertThat(model.escapeCloses()).isTrue();
            assertThat(model.exit().role()).isEqualTo(new ButtonRole.Cancel());
            var packed = layout.layout(model).page();
            assertThat(packed.actions()).extracting(PanelLayout.Action::role)
                    .containsExactly(new ButtonRole.No(), new ButtonRole.Yes());
            assertThat(packed.columns()).isEqualTo(2);
            assertThat(packed.escapeCloses()).isTrue();
            assertThat(packed.exit().role()).isEqualTo(new ButtonRole.Cancel());
        }
    }

    @Test
    void dangerousConfirmationsKeepStatusColorAcrossPages() {
        messages.put(MessageKey.of("ultitools", "ui.leave"), Locale.US, "Leave");
        var theme = PanelTheme.read(Map.of(), warning -> { throw new AssertionError(warning); });
        var layout = new PanelLayout(theme);
        var title = Text.plain("Delete");
        var confirm = Confirm.builder(title).status(title).yesTone(Tone.DANGER).yes(title).no(title).build();
        var mapped = confirm.mapAnswer(yes -> yes ? "delete" : "keep");
        assertThat(mapper.map(mapped, viewer, false)).isEqualTo(mapper.map(confirm, viewer, false));
        assertThat(mapper.page(mapped, viewer, false, null)).isEqualTo(mapper.page(confirm, viewer, false, null));
        for (var model : List.of(mapper.map(confirm, viewer, false), mapper.page(confirm, viewer, false, null))) {
            var body = layout.layout(model).page().body();
            assertThat(body.iterable(net.kyori.adventure.text.ComponentIteratorType.DEPTH_FIRST))
                    .extracting(Component::color).contains(theme.colors().get("danger-status"));
        }
    }
}
