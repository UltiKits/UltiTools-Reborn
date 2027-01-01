package com.ultikits.ultitools.ui.dialog;

import net.kyori.adventure.text.Component;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jetbrains.annotations.ApiStatus;

/** Plain pages share one idle deadline, exit callback and action consumer.
 * @since 7.15.0 */
@ApiStatus.Internal
public final class LayoutFallback<A> {
    private static final int PAGE_SIZE = 8;
    private static final int PREVIOUS = -1;
    private static final int NEXT = -2;
    private static final int CLOSE = -3;
    private final Theme declaredTheme;
    private final List<Entry<A>> entries = new ArrayList<>();
    private final List<Choice<Selection<A>>> pages = new ArrayList<>();

    private final List<String> path = new ArrayList<>();

    /** Per-option identity keeps repeated actions distinct and exposes keys to the test kit.
     * @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public record Selection<A>(int index, String key, A action) {}
    /** Session failure handling for navigation after the initial render.
     * @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    public interface Navigation { void navigate(Runnable render); }

    private record Entry<A>(Text text, A action, Text hint, String key) {}

    private LayoutFallback(Theme theme) { declaredTheme = theme; }

    static <A> DialogModel form(com.ultikits.ultitools.ui.layout.FormPage<A> root, DialogModel model,
                                BuildScope scope, List<A> actions, Consumer<IllegalArgumentException> warning) {
        var fallback = new LayoutFallback<A>(scope.theme());
        var body = new ArrayList<Component>();
        var buttons = new ArrayList<>(model.buttons());
        fallback.visit(root.header(),scope);
        boolean navigation = fallback.entries.stream().anyMatch(entry -> entry.action != null)
                && root.checkNavigation(warning);
        for (var entry : fallback.entries) {
            if (navigation && entry.action != null) fallback.addButton(entry,null,buttons,scope,actions);
            else addText(entry, scope, body);
        }
        body.addAll(model.body());
        for (var control : root.controls().entrySet()) {
            fallback.entries.clear();
            fallback.visit(control.getValue(),scope.withSize(278,20));
            for (var entry : fallback.entries) {
                if (entry.action == null) addText(entry, scope, body);
                else fallback.addButton(entry,control.getKey(),buttons,scope,actions);
            }
        }
        return new DialogModel(model.title(),body,model.inputs(),buttons,model.exit(),model.kind(),
                model.escapeCloses(),model.icon(),model.summary(),model.status(),1,model.theme());
    }

    private static void addText(Entry<?> entry, BuildScope scope, List<Component> body) {
        body.add(scope.resolve().apply(entry.text));
        if (entry.hint != null) body.add(scope.resolve().apply(entry.hint));
    }

    private void addButton(Entry<A> entry, String key, List<DialogModel.Button> buttons,
                           BuildScope scope, List<A> actions) {
        ButtonRole role = key == null ? new ButtonRole.Pick(actions.size()) : new ButtonRole.Control(actions.size(),key);
        buttons.add(new DialogModel.Button(scope.resolve().apply(entry.text),
                entry.hint == null ? null : scope.resolve().apply(entry.hint),role));
        actions.add(entry.action);
    }

    private LayoutFallback(Layout<A> layout, BuildScope scope, UiPage.Labels labels) {
        declaredTheme = layout.explicitTheme();
        path.add("root");
        visit(layout.root(), scope);
        if (layout.footer() != null) {
            path.set(0,"footer");
            visit(layout.footer(), scope);
        }
        var current = Choice.<Selection<A>>builder(layout.title());
        int lines = 0;
        int actions = 0;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if ((entry.action == null ? lines : actions) == PAGE_SIZE) {
                lines = 0;
                actions = 0;
                pages.add(current.option(new Selection<>(NEXT, null, null), labels.next()).build());
                current = Choice.<Selection<A>>builder(layout.title())
                        .option(new Selection<>(PREVIOUS, null, null), labels.previous());
            }
            if (entry.action == null) {
                lines++;
                current.addBody(entry.text);
            } else {
                actions++;
                current.option(new ChoiceOption<>(new Selection<>(i, entry.key, entry.action), entry.text, entry.hint));
            }
        }
        if (pages.isEmpty() && entries.stream().noneMatch(e -> e.action != null)) {
            current.option(new Selection<>(CLOSE, null, null), labels.ok());
        }
        pages.add(current.build());
    }

    private static Text join(BuildScope scope, List<Text> parts) {
        if (parts.size() == 1) { return parts.getFirst(); }
        var result = Component.text();
        for (var part : parts) {
            if (!result.children().isEmpty()) { result.append(Component.space()); }
            result.append(scope.resolve().apply(part));
        }
        return Text.literal(result.build());
    }

    private void target(Node.Target<A> target, BuildScope scope) {
        int start = entries.size();
        visit(target.child(), scope);
        var children = entries.subList(start, entries.size());
        var text = children.stream().filter(e -> e.action == null).map(Entry::text).toList();
        Text name = target.name();
        Text hint = target.hint();
        if (target.action() == null) {
            if (text.isEmpty()) { entries.add(start, new Entry<>(name, null, null, null)); }
            entries.add(new Entry<>(hint, null, null, null));
            return;
        }
        children.removeIf(e -> e.action == null);
        if (!text.isEmpty()) {
            Text content = join(scope, text);
            if (scope.plain(content).contains(scope.plain(name))) { name = content; }
            else { hint = hint == null ? content : join(scope, List.of(hint, content)); }
        }
        if (scope.plain(name).matches("(?s).*\\R.*")) { name = scope.singleLine(name); }
        entries.add(start, new Entry<>(name, target.action(), hint, target.key()));
    }

    private void visit(Node<A> node, BuildScope scope) {
        if (node == null) throw new IllegalArgumentException(String.join("/",path) + " returned null from build");
        path.add(Drawing.nodeName(node));
        if (path.size()-1 > 64)
            throw new IllegalArgumentException(String.join("/",path) + " exceeds nesting depth 64 (recursive component?)");
        switch (node) {
            case UiComponent<A> component -> visit(component.buildPlain(scope), scope);
            case Node.Flow<A> flow -> flow.children().forEach(child -> visit(child, scope));
            case Node.Box<A> box -> visit(box.child(), scope);
            case Node.Align<A> align -> visit(align.child(), scope);
            case Node.Fill<A> fill -> visit(fill.child(), scope);
            case Node.Flexible<A> flexible -> visit(flexible.child(), scope);
            case Node.Stack<A> stack -> stack.layers().forEach(layer -> visit(layer.child(), scope));
            case Node.Overlay<A> overlay -> {
                visit(overlay.anchor(), scope);
                visit(overlay.popup(), scope);
                entries.add(new Entry<>(overlay.dismissName(), overlay.dismissAction(), null, null));
            }
            case Node.Target<A> target -> target(target, scope);
            case Node.Label<A> line -> entries.add(new Entry<>(line.text(), null, null, null));
            case Node.NativeControl<A> ignored ->
                    throw new IllegalArgumentException("NativeControl requires an explicit form fallback");
            case Node.Space<A> ignored -> { }
            case Node.Icon<A> ignored -> { }
            case Node.Sprite<A> ignored -> { }
            case Node.Image<A> image -> {
                if (!scope.plain(image.alt()).isEmpty()) entries.add(new Entry<>(image.alt(), null, null, null));
            }
        }
        path.removeLast();
    }

    /** Preview the same ordinary intents used by the backend.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> List<UiIntent<?>> pages(Layout<A> layout, BuildScope scope) {
        return layout.fallback() == null ? List.copyOf(new LayoutFallback<>(layout, scope, UiPage.Labels.DEFAULT).pages)
                : List.of(layout.fallback());
    }

    /** Called after an explicit alternative has already been handled by the session.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> void show(DialogBackend backend, UiSession<?> session, Layout<A> layout,
                         AtomicReference<Runnable> exit, Consumer<? super A> answer, BackendCallbacks<?> callbacks,
                         DialogMapper.Retry retry, BuildScope scope, UiPage.Labels labels) {
        var plain = of(layout, scope, labels);
        plain.show(backend, session, exit, answer, callbacks, labels, plain.preflight(backend, session, labels));
    }

    /** @since 7.18.0 */
    public static <A> LayoutFallback<A> of(Layout<A> layout, BuildScope scope, UiPage.Labels labels) {
        return new LayoutFallback<>(layout, scope, labels);
    }

    /** Renders and checks the first page.
     * @since 7.18.0 */
    public DialogModel preflight(DialogBackend backend, UiSession<?> session, UiPage.Labels labels) {
        return preflight(0, backend, session, labels);
    }

    /** Shows the first page that {@link #preflight(DialogBackend, UiSession, UiPage.Labels)} returned.
     * @since 7.18.0 */
    public void show(DialogBackend backend, UiSession<?> session, AtomicReference<Runnable> exit, Consumer<? super A> answer,
              BackendCallbacks<?> callbacks, UiPage.Labels labels, DialogModel first) {
        display(0, backend, session, exit, answer, callbacks, labels, first);
    }

    private DialogModel preflight(int index, DialogBackend backend, UiSession<?> session, UiPage.Labels labels) {
        return backend.preflight(session, pages.get(index), null, labels,
                declaredTheme == null ? backend.defaultTheme() : declaredTheme);
    }

    private void display(int index, DialogBackend backend, UiSession<?> session, AtomicReference<Runnable> exit,
                         Consumer<? super A> answer, BackendCallbacks<?> callbacks, UiPage.Labels labels,
                         DialogModel model) {
        backend.showPage(session, pages.get(index), exit, selected -> {
            switch (selected.index()) {
                case PREVIOUS, NEXT -> {
                    int target = index + (selected.index() == NEXT ? 1 : -1);
                    Runnable render = () -> display(target, backend, session, exit, answer, callbacks, labels,
                            preflight(target, backend, session, labels));
                    if (session instanceof Navigation navigation) { navigation.navigate(render); }
                    else { render.run(); }
                }
                case CLOSE -> callbacks.closed(CloseReason.PLAYER);
                default -> answer.accept(selected.action());
            }
        }, callbacks, null, labels, model);
    }
}
