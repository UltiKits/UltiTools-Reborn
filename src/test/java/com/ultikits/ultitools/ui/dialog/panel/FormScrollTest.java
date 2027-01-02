package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A Java 26.4 client skips widgets outside the scroll area, and with them what they draw for their neighbors. */
public class FormScrollTest {
    private static final Text LABEL = Text.plain("Label");
    @TempDir Path dir;

    /** What one client receives. */
    private static final class Viewer implements AutoCloseable {
        final Player player = mock(Player.class);
        final UiSession<?> session = mock(UiSession.class);
        final Logger logger = mock(Logger.class);
        final org.mockito.MockedConstruction<PaperDialogPresenter> papers = mockConstruction(PaperDialogPresenter.class);
        final PanelDelivery panels;
        final DialogBackend backend;

        Viewer(int protocol, Path dir) {
            var server = mock(org.bukkit.Server.class);
            when(server.getPluginManager()).thenReturn(mock(org.bukkit.plugin.PluginManager.class));
            when(player.getServer()).thenReturn(server);
            when(player.locale()).thenReturn(Locale.US);
            when(player.getUniqueId()).thenReturn(UUID.randomUUID());
            when(player.getProtocolVersion()).thenReturn(protocol);
            when(player.isOnline()).thenReturn(true);
            when(session.viewer()).thenReturn(player);
            when(session.isOpen()).thenReturn(true);
            var messages = mock(Messages.class);
            when(messages.render(any(Text.class), any(Player.class))).thenReturn(Component.text("Label"));
            panels = panels(dir);
            var config = new YamlConfiguration();
            config.set("dialog-panel.mode", "merged");
            panels.reload(config);
            backend = new DialogBackend(messages, panels, logger, ignored -> "Test");
        }

        private static PanelDelivery panels(Path dir) {
            try {
                return new PanelDelivery(dir, "7.19.0", ignored -> {}, mock(DialogPresenter.class), PanelPresenter::new, () -> {});
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        /** The last dialog sent for this form. */
        Invocation show(Form form) {
            backend.page(session, form, new AtomicReference<>(), ignored -> {}, mock(UiBackend.BackendCallbacks.class), null);
            return papers.constructed().stream().flatMap(paper -> mockingDetails(paper).getInvocations().stream())
                    .filter(call -> call.getMethod().getName().startsWith("show"))
                    .max(Comparator.comparingInt(Invocation::getSequenceNumber)).orElseThrow();
        }

        boolean draws(Form form) { return show(form).getMethod().getName().equals("showFormPage"); }

        List<String> warnings() {
            return mockingDetails(logger).getInvocations().stream()
                    .filter(call -> call.getMethod().getName().equals("warning")).map(Invocation::toString).toList();
        }

        @Override public void close() {
            panels.close();
            papers.close();
        }
    }

    /** Whether a client with this protocol gets the drawn form instead of the game's own controls. */
    public static boolean drawn(Form form, int protocol, Path dir) {
        try (var viewer = new Viewer(protocol, dir)) { return viewer.draws(form); }
    }

    private DialogModel model(Form form, int protocol) {
        try (var viewer = new Viewer(protocol, dir)) { return viewer.show(form).getArgument(1); }
    }

    /** One letter per field: text, multiline, password, toggle, choice, slider. ! adds a rule. */
    private static Form form(String fields) {
        var form = Form.builder(LABEL);
        for (int i = 0; i < fields.length(); i++) {
            String key = "f" + i;
            switch (fields.charAt(i)) {
                case 't' -> form.input(TextInput.builder(key, LABEL).build());
                case 'm' -> form.input(TextInput.builder(key, LABEL).maxLines(3).maxLength(2).build());
                case 'p' -> form.input(TextInput.builder(key, LABEL).sensitive().build());
                case 'o' -> form.input(ToggleInput.of(key, LABEL, true));
                case 'c' -> form.input(ChoiceInput.of(key, LABEL, List.of(ChoiceOption.of(1, LABEL), ChoiceOption.of(2, LABEL)), 1));
                case 's' -> form.input(SliderInput.builder(key, LABEL, 1, 5).build());
                case '!' -> form.check(response -> true, LABEL);
                default -> throw new IllegalArgumentException(fields);
            }
        }
        return form.build();
    }

    @ParameterizedTest
    @CsvSource({
            // Three text fields scroll by 11 pixels, which keeps the 26 pixel header in reach. Four scroll by 54.
            "t,true", "tt,true", "ttt,true", "tttt,false", "ttttt,false", "tttttt,false",
            "o,true", "oo,true", "ooo,true", "oooo,true", "ooooo,false", "oooooo,false",
            // Two pixels too long.
            "ttoo,false",
            "p,true", "tocs,true", "mm,true", "mmt,false",
            // With a rule the header is taller, and Submit, which draws the last border, starts below the fold.
            "t!,true", "tt!,true", "ttt!,false", "tttt!,false", "oooo!,true", "ooooo!,false", "ttoo!,false", "p!,true",
            // The next widget that is not a plain slider colors the tracks.
            "ssss,true", "sssss,false"})
    void aFormThatWouldLosePartsGetsAPlateBehindTheWindowOnJava264(String fields, boolean complete) {
        var form = form(fields);
        assertThat(drawn(form, 777, dir)).as("26.3").isTrue();
        var old = model(form, 777);
        for (int protocol : List.of(778, 779)) {
            assertThat(drawn(form, protocol, dir)).as("protocol " + protocol).isTrue();
            var model = model(form, protocol);
            if (complete) assertThat(serialized(model)).isEqualTo(serialized(old));
            else assertThat(model.title()).isNotEqualTo(old.title());
        }
    }

    @Test
    void aFormThatFitsIsIdenticalOnEveryClient() {
        for (String fields : List.of("t", "ttt", "oooo", "tocs", "p!")) {
            var form = form(fields);
            var sent = Stream.of(777, 778, 779).map(protocol -> {
                try (var viewer = new Viewer(protocol, dir)) { return viewer.show(form).getArgument(1); }
            }).distinct().toList();
            assertThat(sent).as(fields).hasSize(1);
        }
    }

    @Test
    void switchesChoicesAndTheExitLookTheSameInALongForm() {
        var form = form("octttt");
        var old = model(form, 777);
        var model = model(form, 779);
        assertThat(model.title()).isNotEqualTo(old.title());
        assertThat(model.exit().label()).isEqualTo(old.exit().label());
        for (int i = 0; i < 2; i++) assertThat(model.inputs().get(i)).isEqualTo(old.inputs().get(i));
    }

    /** Everything that decides about an answer. Only the look and the width of the controls may differ. */
    private static List<Object> answers(DialogModel model) {
        var result = new ArrayList<>();
        for (var input : model.inputs()) {
            result.add(input.key());
            result.add(switch (input) {
                case DialogModel.Text text -> List.of(text.initial(), text.maxLength(), text.maxLines());
                case DialogModel.Range range -> List.of(range.start(), range.end(), range.step(), range.initial());
                case DialogModel.Single single -> single.options().stream().map(option -> option.id() + option.initial()).toList();
                case DialogModel.Toggle toggle -> toggle.initial();
            });
        }
        for (var button : model.buttons()) result.add(button.role());
        result.add(model.exit().role());
        result.add(model.escapeCloses());
        return result;
    }

    @Test
    void aLongFormOnJava264AsksForTheSameAnswers() {
        for (String fields : List.of("tmpocs", "tttt!", "sssss")) {
            var form = form(fields);
            assertThat(answers(model(form, 779))).as(fields).isEqualTo(answers(model(form, 777))).hasSizeGreaterThan(8);
        }
    }

    @Test
    void aMessageAfterARejectedAnswerIsDrawnAboveALongForm() {
        var page = FormPage.of(form("tttt!"), FormResponse::toString).build();
        try (var viewer = new Viewer(779, dir)) {
            var root = (FormPage<String>) page.root();
            var first = viewer.backend.prepare(viewer.session, page, UiPage.Labels.DEFAULT);
            var second = viewer.backend.prepare(viewer.session, page.toBuilder().root(root.withError(Text.plain("Enter a name."))).build(),
                    UiPage.Labels.DEFAULT);
            assertThat(second.drawing()).isNotNull();
            assertThat(second.model().title()).isEqualTo(first.model().title());
            assertThat(second.model().body()).isNotEqualTo(first.model().body());
            assertThat(answers(second.model())).isEqualTo(answers(first.model()));
        }
    }

    private static void write(StringBuilder out, Component component) {
        out.append(GsonComponentSerializer.gson().serialize(component)).append('\n');
    }

    private static String serialized(DialogModel model) {
        var out = new StringBuilder();
        write(out, model.title());
        model.body().forEach(line -> write(out, line));
        for (var input : model.inputs()) {
            write(out, input.label());
            switch (input) {
                case DialogModel.Text text -> out.append(text.panelWidth());
                case DialogModel.Range range -> out.append(range.panelWidth()).append(range.labelFormat());
                case DialogModel.Single single -> single.options().forEach(option -> write(out, option.display()));
                case DialogModel.Toggle toggle -> out.append(toggle.initial());
            }
        }
        model.buttons().forEach(button -> write(out, button.label()));
        write(out, model.exit().label());
        return out.append(answers(model)).toString();
    }

    /** Taken before long forms had a plate of their own. Change it only together with the look of a Java 26.3 form. */
    @Test
    void formsOnJava263AreUnchanged() throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        for (String fields : List.of("t", "tt", "ttt", "tttt", "tttttt", "oooo", "ooooo", "ssss", "sssss", "tocs", "mm", "mmt", "p!", "tttt!")) {
            digest.update(serialized(model(form(fields), 777)).getBytes(UTF_8));
        }
        assertThat(HexFormat.of().formatHex(digest.digest())).isEqualTo("c8f9d2d5a4b9a57c07baee0fdbe0b71101c728aa2f2efd2a28aaf57c67684674");
    }

    private static Layout.Builder<String> longPage() {
        return FormPage.of(form("tttt"), FormResponse::toString)
                .below("extra", Controls.button(Text.plain("Extra"), "extra")).build().toBuilder();
    }

    @Test
    void aLongPageWithoutAPlainPanelKeepsTheControlsOfTheGameOnJava264() {
        int[] faces = {0};
        for (var change : List.<UnaryOperator<Layout.Builder<String>>>of(
                page -> page.appearance(Layout.Appearance.FULL), page -> page.contentFill(false), page -> page.backgroundImage("bay"))) {
            var page = change.apply(longPage()).style(LayoutPart.LEAVE, (base, state) -> { faces[0]++; return base; }).build();
            faces[0] = 0;
            try (var viewer = new Viewer(779, dir)) {
                for (int i = 0; i < 2; i++) {
                    var frame = viewer.backend.prepare(viewer.session, page, UiPage.Labels.DEFAULT);
                    assertThat(frame.drawing()).isNull();
                    assertThat(frame.model().inputs()).hasSize(4);
                    assertThat(frame.controls()).hasSize(1);
                }
                assertThat(faces[0]).as("the exit button is drawn last").isZero();
                assertThat(viewer.warnings()).isEmpty();
                var line = ArgumentCaptor.forClass(String.class);
                verify(viewer.logger).fine(line.capture());
                assertThat(line.getValue()).startsWith("Using native form for Test").contains("26.4");
            }
        }
    }

    @Test
    void aLongPageThatIsTooLargeKeepsTheControlsOfTheGame() {
        var form = form("t".repeat(12));
        var builder = FormPage.of(form, FormResponse::toString);
        for (var input : form.inputs()) builder.style((TextInput) input, FormPart.INPUT, (style, state) -> style.width(282).radius(8));
        try (var viewer = new Viewer(779, dir)) {
            assertThat(viewer.backend.prepare(viewer.session, builder.build(), UiPage.Labels.DEFAULT).drawing()).isNotNull();
        }
        var striped = Style.builder().width(270).height(13).horizontalGradient(0xffffff, 0).border(0xff0000).radius(6).build();
        for (int i = 0; i < 40; i++) builder.below("b" + i, Node.box(striped, Node.space(0, 0)));
        try (var viewer = new Viewer(779, dir)) {
            var frame = viewer.backend.prepare(viewer.session, builder.build(), UiPage.Labels.DEFAULT);
            assertThat(frame.drawing()).isNull();
            assertThat(frame.model().inputs()).hasSize(12);
            assertThat(viewer.warnings()).singleElement().asString().contains("limit 524288 bytes");
        }
    }

    @Test
    void aLongPageWithoutATitleKeepsItsHeaderInTheForm() {
        var header = Node.<String>text(Text.plain("Header"));
        var page = longPage().root(FormPage.of(form("tttt"), FormResponse::toString).header(header, 9).build().root());
        try (var viewer = new Viewer(779, dir)) {
            var titled = viewer.backend.prepare(viewer.session, page.build(), UiPage.Labels.DEFAULT).model();
            var bare = viewer.backend.prepare(viewer.session, page.noTitle().build(), UiPage.Labels.DEFAULT).model();
            // Every drawn text has a font of its own. Shapes are translations.
            assertThat(texts(titled.title())).isPositive();
            assertThat(texts(bare.title())).isZero();
            assertThat(texts(bare.body().getFirst())).isEqualTo(texts(titled.body().getFirst())).isPositive();
        }
    }

    /** The controls shader recolors or hides text of exactly these colors, because the client writes typed text and counts in them. */
    @ParameterizedTest
    @ValueSource(ints = {0xe0e0e0, 0x383838, 0xa0a0a0, 0x282828})
    void noDrawnFormUsesAColorThatTheShaderTakesForTextOfTheClient(int gray) {
        var themes = List.of(Theme.LIGHT.toBuilder().accent(gray).build(), Theme.LIGHT.toBuilder().background(gray).build(),
                Theme.DARK.toBuilder().text(gray).surface(gray).border(gray).muted(gray).build());
        for (int protocol : List.of(777, 779)) for (String fields : List.of("tocs", "tmocst")) {
            var form = form(fields);
            try (var viewer = new Viewer(protocol, dir)) {
                for (var theme : themes) {
                    var page = FormPage.of(form, FormResponse::toString).theme(theme)
                            .style(FormPart.LABEL, (style, state) -> style.textColor(gray))
                            .below("extra", Controls.button(Text.plain("Extra"), "extra")).build();
                    var frame = viewer.backend.prepare(viewer.session, page, UiPage.Labels.DEFAULT);
                    assertThat(frame.drawing()).isNotNull();
                    assertThat(serialized(frame.model()).toUpperCase(Locale.ROOT)).contains("\"#%06X\"".formatted(gray + 1))
                            .doesNotContain("#%06X".formatted(gray));
                }
            }
        }
    }

    /** A long form has narrower fields and tracks than the module set. */
    @Test
    void aLabelAsWideAsItsFieldStaysDrawnInALongForm() {
        var form = form("tttts");
        var text = (TextInput) form.inputs().getFirst();
        var drawnText = (TextInput) form.inputs().get(1);
        var slider = (SliderInput) form.inputs().getLast();
        var page = FormPage.of(form, FormResponse::toString)
                .style(text, FormPart.LABEL, (style, state) -> style.width(194))
                .render(drawnText, FormPart.LABEL, part -> Node.box(Style.builder().width(194).build(), Node.text(LABEL)))
                .style(slider, FormPart.TRACK, (style, state) -> style.width(266))
                .style(slider, FormPart.LABEL, (style, state) -> style.width(170).marginLeft(10).marginRight(6)).build();
        for (int protocol : List.of(777, 779)) try (var viewer = new Viewer(protocol, dir)) {
            assertThat(viewer.backend.prepare(viewer.session, page, UiPage.Labels.DEFAULT).drawing()).as("protocol " + protocol).isNotNull();
            assertThat(viewer.warnings()).isEmpty();
        }
    }

    private static long texts(Component component) {
        long own = component instanceof TextComponent text && !text.content().isBlank() ? 1 : 0;
        return own + component.children().stream().mapToLong(FormScrollTest::texts).sum();
    }
}
