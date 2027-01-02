package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.invocation.Invocation;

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
    void onlyFormsThatStayCompleteAreDrawnOnJava264(String fields, boolean complete) {
        var form = form(fields);
        assertThat(drawn(form, 777, dir)).as("26.3").isTrue();
        assertThat(drawn(form, 778, dir)).as("26.4").isEqualTo(complete);
        assertThat(drawn(form, 779, dir)).as("26.4.1").isEqualTo(complete);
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
    void aLongFormOnJava264IsLoggedOnceWithoutAWarning() {
        try (var viewer = new Viewer(779, dir)) {
            viewer.draws(form("tttt"));
            viewer.draws(form("tttt"));
            var line = ArgumentCaptor.forClass(String.class);
            verify(viewer.logger).fine(line.capture());
            assertThat(line.getValue()).startsWith("Using native form for Test").contains("26.4");
            assertThat(viewer.warnings()).isEmpty();
            verify(viewer.logger, never()).log(any(Level.class), any(String.class));
        }
    }

    @Test
    void aLongFormPageOnJava264IsNotDrawnAtAll() {
        int[] faces = {0};
        var page = FormPage.of(form("tttt"), FormResponse::toString)
                .below("extra", Controls.button(Text.plain("Extra"), "extra")).build();
        var counted = page.toBuilder().style(LayoutPart.LEAVE, (base, state) -> { faces[0]++; return base; }).build();
        try (var old = new Viewer(777, dir)) {
            assertThat(old.backend.prepare(old.session, counted, UiPage.Labels.DEFAULT).drawing()).isNotNull();
            assertThat(faces[0]).isPositive();
        }
        faces[0] = 0;
        try (var viewer = new Viewer(779, dir)) {
            var frame = viewer.backend.prepare(viewer.session, counted, UiPage.Labels.DEFAULT);
            assertThat(frame.drawing()).isNull();
            assertThat(frame.model().inputs()).hasSize(4);
            assertThat(frame.controls()).hasSize(1);
            assertThat(faces[0]).as("the exit button is drawn last").isZero();
            assertThat(viewer.warnings()).isEmpty();
            verify(viewer.logger).fine(any(String.class));
        }
        var shorter = FormPage.of(form("tt"), FormResponse::toString).build();
        try (var viewer = new Viewer(779, dir)) {
            assertThat(viewer.backend.prepare(viewer.session, shorter, UiPage.Labels.DEFAULT).drawing()).isNotNull();
        }
    }
}
