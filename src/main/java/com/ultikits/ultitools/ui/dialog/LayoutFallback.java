package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.UiBackend.BackendCallbacks;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Node;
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
    private static final int PREVIOUS = -1, NEXT = -2, CLOSE = -3;
    private final List<Choice<Integer>> pages = new ArrayList<>();
    private final List<A> actions = new ArrayList<>();
    private final Text title;
    private Choice.Builder<Integer> current;
    private int count;

    private LayoutFallback(Layout<A> layout, BuildScope scope) {
        title = layout.title();
        current = Choice.builder(title);
        visit(layout.root(), scope);
        if (layout.footer() != null) { visit(layout.footer(), scope); }
        if (actions.isEmpty() && pages.isEmpty()) {
            current.option(CLOSE, label("ok"));
        }
        pages.add(current.build());
    }

    private static Text label(String key) { return Text.of(MessageKey.of("ultitools", "ui." + key)); }

    private void reserve() {
        if (count == PAGE_SIZE) {
            pages.add(current.option(NEXT, label("next")).build());
            current = Choice.<Integer>builder(title).option(PREVIOUS, label("previous"));
            count = 0;
        }
        count++;
    }

    private void button(Text name, A action, Text hint) {
        reserve();
        current.option(new ChoiceOption<>(actions.size(), name, hint));
        actions.add(action);
    }

    private void visit(Node<A> node, BuildScope scope) {
        switch (node) {
            case UiComponent<A> component -> visit(component.buildPlain(scope), scope);
            case Node.Flow<A> flow -> flow.children().forEach(child -> visit(child, scope));
            case Node.Box<A> box -> visit(box.child(), scope);
            case Node.Align<A> align -> visit(align.child(), scope);
            case Node.Fill<A> fill -> visit(fill.child(), scope);
            case Node.Stack<A> stack -> stack.layers().forEach(layer -> visit(layer.child(), scope));
            case Node.Overlay<A> overlay -> {
                visit(overlay.anchor(), scope);
                visit(overlay.popup(), scope);
                button(overlay.dismissName(), overlay.dismissAction(), null);
            }
            case Node.Target<A> target -> {
                if (target.action() != null) { button(target.name(), target.action(), target.hint()); }
                else { visit(target.child(), scope); }
            }
            case Node.Label<A> line -> {
                reserve();
                current.addBody(line.text());
            }
            case Node.NativeControl<A> ignored ->
                    throw new IllegalArgumentException("NativeControl requires an explicit form fallback");
            case Node.Space<A> ignored -> { }
            case Node.Icon<A> ignored -> { }
            case Node.Sprite<A> ignored -> { }
            case Node.Image<A> ignored -> { }
        }
    }

    /** Preview the same ordinary intents used by the backend.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> List<UiIntent<?>> pages(Layout<A> layout, BuildScope scope) {
        return layout.fallback() == null ? List.copyOf(new LayoutFallback<>(layout, scope).pages)
                : List.of(layout.fallback());
    }

    /** Called after an explicit alternative has already been handled by the session.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public static <A> void show(DialogBackend backend, UiSession<?> session, Layout<A> layout,
                         AtomicReference<Runnable> exit, Consumer<? super A> answer, BackendCallbacks<?> callbacks,
                         DialogMapper.Retry retry, BuildScope scope, UiPage.Labels labels) {
        new LayoutFallback<>(layout, scope).display(0, backend, session, exit, answer, callbacks, labels);
    }

    private void display(int index, DialogBackend backend, UiSession<?> session, AtomicReference<Runnable> exit,
                         Consumer<? super A> answer, BackendCallbacks<?> callbacks, UiPage.Labels labels) {
        backend.page(session, pages.get(index), exit, selected -> {
            switch (selected) {
                case PREVIOUS, NEXT -> display(index + (selected == NEXT ? 1 : -1),
                        backend, session, exit, answer, callbacks, labels);
                case CLOSE -> callbacks.closed(CloseReason.PLAYER);
                default -> answer.accept(actions.get(selected));
            }
        }, callbacks, null, labels);
    }
}
