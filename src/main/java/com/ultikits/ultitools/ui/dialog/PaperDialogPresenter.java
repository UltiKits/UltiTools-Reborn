package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.PanelMotion;
import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.UseCooldown;
import net.kyori.adventure.key.Key;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * The only adapter that constructs server-owned Paper dialog registry objects.
 * Buttons carry opaque tokens and use the same event as text targets.
 */
@ApiStatus.Internal
public final class PaperDialogPresenter implements DialogPresenter {
    private static final int LONG_TEXT_LINES = 16;
    /** The client's own values for a box without an explicit height. */
    private static final int LINE_HEIGHT = 9;
    private static final int BOX_PADDING = 8;

    private static DialogBase.Builder base(Component title, boolean escapeCloses, DialogTicket ticket) {
        return DialogBase.builder(title).canCloseWithEscape(escapeCloses)
                .pause(false)
                .afterAction(ticket.isPage() ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE);
    }

    @Override
    public void show(Player viewer, DialogModel model, DialogTicket ticket) {
        showNative(viewer, plain(model, ticket), ticket, model.title());
    }

    /** Prepare this frame's native controls after deciding whether packed rendering is available.
     * @since 7.16.0 */
    @ApiStatus.Experimental
    public static DialogModel plain(DialogModel model, DialogTicket ticket) {
        if (!ticket.detailLines()) return model;
        var body = new ArrayList<>(model.body());
        var buttons = new ArrayList<DialogModel.Button>();
        for (var button : model.buttons()) {
            if (button.detail() == null) {
                buttons.add(button);
            } else {
                body.add(label(button.label(), button.detail()));
                buttons.add(new DialogModel.Button(button.label(), button.tooltip(), button.role(),
                        button.tone(), button.icon(), null));
            }
        }
        return new DialogModel(model.title(), body, model.inputs(), buttons, model.exit(), model.kind(),
                model.escapeCloses(), model.icon(), model.summary(), model.status(), model.columns(), model.theme());
    }

    public void showNative(Player viewer, DialogModel model, DialogTicket ticket, Component title) {
        showNative(viewer, model, ticket, title, false);
    }

    void showFormPage(Player viewer, DialogModel model, DialogTicket ticket) {
        showNative(viewer, model, ticket, model.title(), true);
    }

    private void showNative(Player viewer, DialogModel model, DialogTicket ticket, Component title, boolean packed) {
        DialogTextLimit.check(model, title);
        DialogBase base = base(title, model.escapeCloses(), ticket)
                .body(body(model).stream().map(line -> packed ? DialogBody.plainMessage(line, 300) : DialogBody.plainMessage(line)).toList())
                .inputs(model.inputs().stream().map(field -> input(field, packed)).toList())
                .build();
        if (packed) {
            var type = DialogType.multiAction(model.buttons().stream().map(b -> formButton(b, ticket)).toList())
                    .columns(1).exitAction(formButton(model.exit(), ticket)).build();
            viewer.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type)));
            return;
        }
        List<ActionButton> buttons = model.buttons().stream().map(button -> button(button, ticket, model.columns())).toList();
        DialogType type = switch (model.kind()) {
            case NOTICE, EXIT_ONLY -> DialogType.notice(buttons.getFirst());
            case CONFIRMATION -> DialogType.confirmation(buttons.get(0), buttons.get(1));
            case MULTI_ACTION -> multiAction(model, buttons, ticket);
            default -> throw new IllegalArgumentException("Unsupported dialog kind");
        };
        viewer.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type)));
    }

    /** Present an already measured page. Selection and fallback belong to the caller. */
    public void showPanel(Player viewer, PanelLayout.Page page, DialogTicket ticket) {
        DialogTextLimit.check(page);
        showPanel(viewer, page, ticket, null, 0, Duration.ZERO, 0);
    }

    /** The caller has checked the text. */
    void showPanel(Player viewer, PanelLayout.Page page, DialogTicket ticket, @Nullable PanelMotion motion,
                   int rows, Duration fade, int background) {
        List<DialogBody> body = new ArrayList<>();
        if (page.body() != null) body.add(DialogBody.plainMessage(page.body(), page.width()));
        boolean veil = motion != null && rows > 0 && rows <= 18;
        if (veil) {
            var item = ItemStack.of(Material.PAPER);
            item.setData(DataComponentTypes.ITEM_MODEL, Key.key("ultitools", "l" + PanelPack.VERSION + "/veil" + rows));
            item.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(background)));
            item.setData(DataComponentTypes.USE_COOLDOWN, UseCooldown.useCooldown(.4f).cooldownGroup(PanelMotion.GROUP));
            body.add(DialogBody.item(item, null, false, false, 1, 1));
        }
        var base = base(page.title(), page.escapeCloses(), ticket).body(body).build();
        if (page.notice()) {
            var notice = DialogType.notice(panelButton(page.actions().getFirst(), ticket));
            var dialog = Dialog.create(builder -> builder.empty().base(base).type(notice));
            if (motion == null) viewer.showDialog(dialog);
            else ticket.releaseOnClose(motion.show(viewer, veil ? fade : Duration.ZERO, () -> viewer.showDialog(dialog)));
            return;
        }
        var type = panelType(page, ticket);
        viewer.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type)));
    }

    private static DialogType panelType(PanelLayout.Page page, DialogTicket ticket) {
        var actions = page.actions();
        var buttons = actions.stream().map(action -> panelButton(action, ticket)).toList();
        if (page.exit() == null && actions.size() == 2 && actions.getFirst().role() instanceof ButtonRole.Yes
                && actions.getLast().role() instanceof ButtonRole.No) {
            return DialogType.confirmation(buttons.getFirst(), buttons.getLast());
        }
        var type = DialogType.multiAction(buttons).columns(page.columns());
        if (page.exit() != null) type.exitAction(panelButton(page.exit(), ticket));
        return type.build();
    }

    /** Answer buttons retain their order and identities across passive message pages.
     * @since 7.16.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public void showPages(Player viewer, List<PanelLayout.MessagePage> pages, DialogTicket ticket) {
        var message = checked(pages.getFirst());
        var first = message.page();
        var answers = first.actions().stream().map(action -> panelButton(action,ticket)).toList();
        var leave = first.exit()==null ? null : panelButton(first.exit(),ticket);
        new MessagePages(viewer,pages,ticket,answers,leave,first.actions().getFirst().width()).show(0,message);
    }

    private static PanelLayout.MessagePage checked(PanelLayout.MessagePage message) {
        DialogTextLimit.check(message.page());
        DialogTextLimit.component(message.previous());
        DialogTextLimit.component(message.next());
        return message;
    }

    private record MessagePages(Player viewer, List<PanelLayout.MessagePage> pages, DialogTicket ticket,
                                List<ActionButton> answers, @Nullable ActionButton leave, int width) {
        void show(int index, PanelLayout.MessagePage message) {
            var page = message.page();
            var buttons = new ArrayList<>(answers);
            buttons.add(turn(message.previous(),index-1));
            buttons.add(turn(message.next(),index+1));
            var type = DialogType.multiAction(buttons).columns(page.columns());
            if (leave!=null) type.exitAction(leave);
            var base = base(page.title(),page.escapeCloses(),ticket)
                    .body(List.of(DialogBody.plainMessage(page.body(),page.width()))).build();
            viewer.showDialog(Dialog.create(builder -> builder.empty().base(base).type(type.build())));
        }

        private ActionButton turn(Component label, int target) {
            var button = ActionButton.builder(label).width(width);
            // Every navigation button needs an action. Even an empty click can close a standalone dialog.
            int index = Math.floorMod(target,pages.size());
            return button.action(customClick(ticket.turnToken(() -> show(index,checked(pages.get(index)))))).build();
        }
    }

    private static ActionButton formButton(DialogModel.Button button, DialogTicket ticket) {
        // With afterAction NONE an absent action keeps the same screen and its input widgets.
        if (button.role() instanceof ButtonRole.Disabled)
            return ActionButton.builder(button.label()).width(FormPageInputs.WIDTH).build();
        return panelButton(new PanelLayout.Action(button.label(), button.tooltip(), button.role(), button.role() instanceof ButtonRole.Control ? FormPageInputs.WIDTH : 108), ticket);
    }

    private static ActionButton panelButton(PanelLayout.Action action, DialogTicket ticket) {
        var builder = ActionButton.builder(action.label()).width(action.width()).action(click(action.role(), ticket));
        if (action.tooltip() != null) builder.tooltip(action.tooltip());
        return builder.build();
    }

    private static DialogAction click(ButtonRole role, DialogTicket ticket) {
        return DialogAction.customClick(LayoutHits.KEY, ticket.payload(role));
    }

    private static DialogAction customClick(String token) {
        return DialogAction.customClick(LayoutHits.KEY, LayoutHits.payload(token));
    }

    /** Build immutable parts off-thread. Only the returned task accesses the server registry. */
    public static Runnable warmup(PanelLayout.Page page) {
        var body = DialogBody.plainMessage(page.body(), page.width());
        var base = DialogBase.builder(page.title()).body(List.of(body)).build();
        var button = ActionButton.builder(page.actions().getFirst().label()).action(customClick("warmup")).build();
        var type = DialogType.multiAction(List.of(button)).columns(1).build();
        return () -> Dialog.create(builder -> builder.empty().base(base).type(type));
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static List<Component> body(DialogModel model) {
        if (model.status() == null && model.summary() == null) {
            return model.body();
        }
        List<Component> lines = new ArrayList<>();
        if (model.status() != null) {
            lines.add(model.status());
        }
        if (model.summary() != null) {
            lines.add(model.summary());
        }
        lines.addAll(model.body());
        return lines;
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    public static Component label(Component label, @Nullable Component detail) {
        return detail == null ? label : Component.empty().append(label).append(Component.text(" · ")).append(detail);
    }

    private static DialogType multiAction(DialogModel model, List<ActionButton> buttons, DialogTicket ticket) {
        MultiActionType.Builder builder = DialogType.multiAction(buttons).columns(model.columns());
        if (model.exit() != null) {
            builder.exitAction(button(model.exit(), ticket, 1));
        }
        return builder.build();
    }

    private static ActionButton button(DialogModel.Button button, DialogTicket ticket, int columns) {
        ButtonRole role = button.role();
        ActionButton.Builder builder = ActionButton.builder(label(button.label(), button.detail()))
                .action(click(role, ticket));
        // Three 100px buttons and two 2px gaps fit the standard 320px GUI scale threshold.
        if (columns == 3) {
            builder.width(100);
        }
        if (button.tooltip() != null) {
            builder.tooltip(button.tooltip());
        }
        return builder.build();
    }

    private static DialogInput input(DialogModel.Input input, boolean packed) {
        return switch (input) {
            case DialogModel.Text text -> text(text, packed);
            case DialogModel.Toggle toggle -> DialogInput.bool(toggle.key(), toggle.label()).initial(toggle.initial()).build();
            case DialogModel.Single single -> {
                var builder = DialogInput.singleOption(single.key(), single.label(), single.options().stream()
                    .map(option -> SingleOptionDialogInput.OptionEntry.create(option.id(),
                            label(option.display(), option.detail()), option.initial())).toList());
                if (packed) builder.labelVisible(false);
                if (packed) builder.width(FormPageInputs.WIDTH);
                yield builder.build();
            }
            case DialogModel.Range range -> {
                var builder = DialogInput.numberRange(range.key(), range.label(), range.start(), range.end())
                    .step(range.step()).initial(range.initial());
                if (packed) builder.width(range.panelWidth()).labelFormat(range.labelFormat());
                yield builder.build();
            }
            default -> throw new IllegalArgumentException("Unsupported dialog input");
        };
    }

    static TextDialogInput text(DialogModel.Text text, boolean packed) {
        TextDialogInput.Builder builder = DialogInput.text(text.key(), text.label())
                .initial(text.initial()).maxLength(text.maxLength());
        if (packed) builder.width(text.panelWidth()).labelVisible(true);
        if (text.maxLines() > 1) {
            Integer height = packed ? Integer.valueOf(FormPage.boxHeight(text.maxLines())) : boxHeight(text);
            if (!packed && text.panelWidth()!=278) builder.width(text.panelWidth());
            // Each wrapped line consumes at least one character, except a trailing empty line.
            int limit = Math.max(text.maxLines(), text.initial().length()+1);
            if (height == null && limit > text.maxLines())
                height = Math.min(LONG_TEXT_LINES,text.maxLines()) * LINE_HEIGHT + BOX_PADDING;
            builder.multiline(TextDialogInput.MultilineOptions.create(limit, height));
        }
        return builder.build();
    }

    /**
     * Limits the box of a long text to 16 lines, inside which it scrolls with the cursor. By default the client makes
     * the box as high as all its lines, up to 512 pixels; most windows are lower, so the cursor would leave the screen.
     */
    static @Nullable Integer boxHeight(DialogModel.Text text) {
        return text.maxLength() > 256 && text.maxLines() > LONG_TEXT_LINES
                ? LONG_TEXT_LINES * LINE_HEIGHT + BOX_PADDING : null;
    }

    @Override public void dismiss(Player viewer) { viewer.closeDialog(); }
}
