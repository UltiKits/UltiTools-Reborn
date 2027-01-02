package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.ChoiceInput;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.FormResponse;
import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.Notice;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiIntent;
import com.ultikits.ultitools.ui.UiPage;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Converts supported intents into a viewer-localized dialog description. */
@ApiStatus.Internal
public final class DialogMapper {
    private final Messages messages;

    /** Creates a mapper using the framework's message contract. */
    public DialogMapper(Messages messages) {
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    /** Resolves the display intent before backend selection, rendering and input validation.
     * @since 7.16.0 */
    @ApiStatus.Experimental @ApiStatus.Internal
    public static UiIntent<?> unwrap(UiIntent<?> intent) {
        return intent instanceof Confirm.Mapped<?> mapped ? mapped.question() : intent;
    }

    /** Maps one supported intent without constructing any Paper registry object. */
    public DialogModel map(UiIntent<?> intent, Player viewer, boolean escapeCloses) {
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(viewer, "viewer");
        return switch (unwrap(intent)) {
            case Notice notice -> model(notice, viewer, notice.body(), List.of(),
                    List.of(button(notice.button(), new ButtonRole.Ack(), viewer)), DialogModel.Kind.NOTICE, escapeCloses);
            case Confirm confirm -> confirmation(confirm, viewer, null);
            case Form form -> form(form, viewer, escapeCloses, null);
            case Choice<?> choice -> choice(choice, viewer, escapeCloses, UiPage.Labels.DEFAULT.ok());
            case Grid ignored -> throw new IllegalArgumentException("Dialogs do not support grids");
            case Layout<?> ignored -> throw new UnsupportedOperationException("Layout rendering is not implemented yet");
            default -> throw new IllegalArgumentException("Unsupported dialog intent");
        };
    }

    private DialogModel confirmation(Confirm confirm, Player viewer, @Nullable UiPage.Labels pageLabels) {
        var yes = new DialogModel.Button(messages.render(confirm.yes(), viewer), null, new ButtonRole.Yes(),
                confirm.yesTone(), null, null);
        var no = button(confirm.no(), new ButtonRole.No(), viewer);
        // Vanilla binds Escape to the second slot. Only a standalone Yes-first dialog can use it.
        if (pageLabels == null && !confirm.cancelFirst()) {
            return model(confirm, viewer, confirm.body(), List.of(), List.of(yes, no), DialogModel.Kind.CONFIRMATION, true);
        }
        var labels = pageLabels == null ? UiPage.Labels.DEFAULT : pageLabels;
        var leave = button(labels.leave(), new ButtonRole.Cancel(), viewer);
        return model(confirm, viewer, confirm.body(), List.of(), confirm.cancelFirst() ? List.of(no, yes) : List.of(yes, no),
                DialogModel.Kind.MULTI_ACTION, true, leave);
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public record Retry(@Nullable FormResponse values, @Nullable Text error, @Nullable com.ultikits.ultitools.ui.layout.FormPage<?> source) {
        public Retry(FormResponse values, @Nullable Text error) { this(values,error,null); }
    }

    // A native notice or confirmation would reuse Ack or No for Escape.
    DialogModel page(UiIntent<?> intent, Player viewer, boolean waiting, @Nullable Retry retry) {
        return page(intent, viewer, waiting, retry, UiPage.Labels.DEFAULT);
    }

    DialogModel page(UiIntent<?> intent, Player viewer, boolean waiting, @Nullable Retry retry, UiPage.Labels labels) {
        if (intent instanceof Confirm confirm && !waiting) {
            return confirmation(confirm, viewer, labels);
        }
        DialogModel.Button cancel = button(labels.cancel(), new ButtonRole.Cancel(), viewer);
        if (intent instanceof Form form) {
            return formFrame(form, viewer, retry, cancel);
        }
        DialogModel content = intent instanceof Choice<?> choice
                ? choice(choice, viewer, false, labels.cancel()) : map(intent, viewer, false);
        if (content.kind() == DialogModel.Kind.EXIT_ONLY) return content;
        DialogModel.Button leave = button(labels.leave(), new ButtonRole.Cancel(), viewer);
        if (waiting) {
            return new DialogModel(content.title(), List.of(), List.of(), List.of(leave), null,
                    DialogModel.Kind.NOTICE, true);
        }
        return new DialogModel(content.title(), content.body(), content.inputs(), content.buttons(),
                intent instanceof Choice<?> choice ? (choice.cancel() == null ? cancel : content.exit()) : leave, DialogModel.Kind.MULTI_ACTION, true,
                content.icon(), content.summary(), content.status(), content.columns(), content.theme());
    }

    private DialogModel model(UiIntent<?> intent, Player viewer, List<Text> body, List<DialogModel.Input> inputs,
                              List<DialogModel.Button> buttons, DialogModel.Kind kind, boolean escapeCloses) {
        return model(intent, viewer, body, inputs, buttons, kind, escapeCloses, null);
    }

    private DialogModel model(UiIntent<?> intent, Player viewer, List<Text> body, List<DialogModel.Input> inputs,
                              List<DialogModel.Button> buttons, DialogModel.Kind kind, boolean escapeCloses,
                              @Nullable DialogModel.Button exit) {
        return new DialogModel(messages.render(intent.title(), viewer),
                body.stream().map(line -> messages.render(line, viewer)).toList(), inputs, buttons, exit, kind, escapeCloses,
                intent.icon(), render(intent.summary(), viewer), render(intent.status(), viewer),
                switch (intent) {
                    case Choice<?> choice when kind == DialogModel.Kind.MULTI_ACTION -> choice.columns();
                    case Confirm ignored -> 2;
                    default -> 1;
                }, intent.explicitTheme());
    }

    private @Nullable Component render(@Nullable Text text, Player viewer) {
        return text == null ? null : messages.render(text, viewer);
    }

    DialogModel standalone(Form form, Player viewer, @Nullable Retry retry) {
        return formFrame(form, viewer, retry, null);
    }

    private DialogModel formFrame(Form form, Player viewer, @Nullable Retry retry, @Nullable DialogModel.Button exit) {
        DialogModel base = form(form, viewer, exit != null, retry);
        return new DialogModel(base.title(), base.body(), base.inputs(), base.buttons(), exit,
                exit == null ? base.kind() : DialogModel.Kind.MULTI_ACTION, base.escapeCloses(), base.icon(), base.summary(),
                retry == null || retry.error() == null ? base.status() : messages.render(retry.error(), viewer), 1, base.theme());
    }

    private DialogModel form(Form form, Player viewer, boolean escapeCloses, @Nullable Retry retry) {
        DialogModel.Button submit = button(form.submit(), new ButtonRole.Submit(), viewer);
        List<DialogModel.Button> buttons = escapeCloses ? List.of(submit) : List.of(submit, cancel(viewer));
        DialogModel.Kind kind = escapeCloses ? DialogModel.Kind.NOTICE : DialogModel.Kind.CONFIRMATION;
        return model(form, viewer, form.body(), inputs(form, retry, text -> messages.render(text, viewer)),
                buttons, kind, escapeCloses);
    }

    static List<DialogModel.Input> inputs(Form form, @Nullable Retry retry, Function<Text, Component> resolve) {
        List<DialogModel.Input> inputs = new ArrayList<>();
        for (int index = 0; index < form.inputs().size(); index++) {
            inputs.add(input(form.inputs().get(index), DialogModel.inputKey(index), resolve, retry == null ? null : retry.values(),
                    retry == null || retry.source()==null ? 278 : retry.source().width(index)));
        }
        return inputs;
    }

    private DialogModel.Button cancel(Player viewer) {
        return button(Text.of(MessageKey.of("ultitools", "ui.cancel")), new ButtonRole.Cancel(), viewer);
    }

    private DialogModel.Button button(Text label, ButtonRole role, Player viewer) {
        return new DialogModel.Button(messages.render(label, viewer), null, role);
    }

    private DialogModel choice(Choice<?> choice, Player viewer, boolean escapeCloses, Text emptyExit) {
        List<DialogModel.Button> buttons = new ArrayList<>();
        if (choice.options().isEmpty()) {
            // A native multi-action dialog requires a primary action. A notice also routes Escape to its button.
            var body = new ArrayList<>(choice.body());
            body.add(Objects.requireNonNull(choice.emptyMessage()));
            Text label = choice.cancel() == null ? emptyExit : choice.cancel();
            return model(choice, viewer, body, List.of(), List.of(button(label, new ButtonRole.Cancel(), viewer)),
                    DialogModel.Kind.EXIT_ONLY, true);
        }
        for (int index = 0; index < choice.options().size(); index++) {
            ChoiceOption<?> option = choice.options().get(index);
            buttons.add(new DialogModel.Button(messages.render(option.label(), viewer), render(option.tooltip(), viewer),
                    new ButtonRole.Pick(index), option.tone(), option.icon(), render(option.detail(), viewer)));
        }
        return model(choice, viewer, choice.body(), List.of(), buttons, DialogModel.Kind.MULTI_ACTION, escapeCloses,
                choice.cancel() != null ? button(choice.cancel(), new ButtonRole.Cancel(), viewer)
                        : escapeCloses ? null : cancel(viewer));
    }

    private static DialogModel.Input input(FormInput<?> input, String wireKey, Function<Text, Component> resolve,
                                           @Nullable FormResponse values, int width) {
        Component label = resolve.apply(input.label());
        return switch (input) {
            case TextInput text -> new DialogModel.Text(wireKey, label, (values == null || text.sensitive() ? text.initial() : values.get(text)), text.maxLength(), text.maxLines(),width);
            case ToggleInput toggle -> new DialogModel.Toggle(wireKey, label, (values == null ? toggle.initial() : values.get(toggle)));
            case ChoiceInput<?> single -> single(single, wireKey, label, resolve, values);
            case SliderInput range -> new DialogModel.Range(wireKey, label, (float) range.min(), (float) range.max(),
                    (float) range.step(), (float) (values == null ? range.initial() : values.get(range)));
            default -> throw new IllegalArgumentException("Unsupported dialog input");
        };
    }

    /** Paper option entries have no tooltip field; form option tooltips are not displayed. */
    private static DialogModel.Single single(ChoiceInput<?> input, String wireKey, Component label,
                                             Function<Text, Component> resolve, @Nullable FormResponse values) {
        List<DialogModel.Option> options = new ArrayList<>();
        for (int index = 0; index < input.options().size(); index++) {
            ChoiceOption<?> option = input.options().get(index);
            options.add(new DialogModel.Option(Integer.toString(index), resolve.apply(option.label()),
                    option.value().equals((values == null ? input.initial() : values.get(input))),
                    option.detail() == null ? null : resolve.apply(option.detail())));
        }
        return new DialogModel.Single(wireKey, label, options);
    }
}
