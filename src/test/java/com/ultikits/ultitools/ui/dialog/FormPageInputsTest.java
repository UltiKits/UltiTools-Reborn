package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.layout.FontSize;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FormPageInputsTest {
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();

    private DialogModel packed(Component label) {
        var title = Component.text("Note");
        var submit = new DialogModel.Button(title, null, new ButtonRole.Submit());
        var leave = new DialogModel.Button(title, null, new ButtonRole.Cancel());
        var model = new DialogModel(title, List.of(), List.of(new DialogModel.Toggle("i0", label, true),
                new DialogModel.Text("i1", title, "hello", 20, 1)), List.of(submit), leave, DialogModel.Kind.MULTI_ACTION, true);
        var page = new PanelLayout.Page(title, title, 300, List.of(), null, 1, true, true);
        return FormPageInputs.packed(model, page, leave, Theme.DARK);
    }

    @Test void captionsContrastWithTheirBackgroundAndRespectExplicitColors() {
        var title = Component.text("Note");
        var label = title.append(Component.text("!", NamedTextColor.RED));
        var submit = new DialogModel.Button(title, null, new ButtonRole.Submit());
        var leave = new DialogModel.Button(title, null, new ButtonRole.Cancel());
        var model = new DialogModel(title, List.of(), List.of(
                new DialogModel.Text("i0", label, "", 20, 1),
                new DialogModel.Toggle("i1", label, false),
                new DialogModel.Range("i2", label, 1, 10, 1, 8),
                new DialogModel.Single("i3", label, List.of(new DialogModel.Option("0", title, true)))),
                List.of(submit), leave, DialogModel.Kind.MULTI_ACTION, true);
        var page = new PanelLayout.Page(title, title, 300, List.of(), null, 1, true, true);
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            var packed = FormPageInputs.packed(model, page, leave, theme);
            var panelText = TextColor.color(theme.text());
            assertEquals(List.of(panelText, panelText, NamedTextColor.WHITE, NamedTextColor.WHITE),
                    packed.inputs().stream().map(input -> input.label().children().getFirst().color()).toList());
            for (var input : packed.inputs())
                assertEquals(NamedTextColor.RED, input.label().children().getLast().color());
            assertNull(packed.buttons().getFirst().tooltip());
        }
    }

    @Test void longTooltipCountsAgainstPageBudget() {
        var huge = Component.text("A".repeat(262144));
        assertThrows(IllegalArgumentException.class, () -> packed(huge));
    }

    @Test void onlyShortenedLabelsAppearInSubmitHint() {
        for (String name : List.of("配送通知".repeat(40), "Delivery notifications ".repeat(40))) {
            var model = packed(Component.text(name));
            var field = (DialogModel.Toggle) model.inputs().getFirst();
            assertTrue(field.initial());
            assertEquals("i0", field.key());
            var shortened = plain.serialize(field.label());
            assertTrue(shortened.endsWith("…"));
            assertTrue(LayoutFonts.INSTANCE.width(shortened, FontSize.BODY, false) <= 257);
            assertEquals(name, plain.serialize(model.buttons().getFirst().tooltip()));
        }
    }

    @Test void inheritsColorsAndUsesRegularWeightWithoutAddingAHint() {
        var model = packed(Component.text("Gift", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                .append(Component.text(" Box", NamedTextColor.BLUE)));
        var label = model.inputs().getFirst().label();
        assertEquals(TextDecoration.State.FALSE, label.decoration(TextDecoration.BOLD));
        assertEquals(NamedTextColor.RED, label.children().getFirst().color());
        assertEquals(NamedTextColor.BLUE, label.children().getLast().color());
        assertEquals("ultitools", label.children().getFirst().font().namespace());
        assertNull(model.buttons().getFirst().tooltip());
    }
}
