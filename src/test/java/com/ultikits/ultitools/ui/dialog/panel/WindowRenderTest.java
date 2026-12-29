package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ComponentIteratorType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

class WindowRenderTest {
    enum Mode { STYLE, KEEP, WRAP, REPLACE }

    private static final int INK = 0x123456;
    private static final int FILL = 0x174963;
    private static final int EDGE = 0x508db7;

    private static <S,P extends Enum<P> & Part<S>> Theme theme(P part, Mode mode) {
        var builder = Theme.LIGHT.toBuilder().style(part,(s,st) -> s.textColor(INK));
        if (part.equals(LayoutPart.LEAVE) || part.equals(ButtonPart.BODY))
            builder.style(part,(s,st) -> s.fill(FILL).border(EDGE).padding(2).textAlign(Node.Alignment.END));
        if (mode!=Mode.STYLE) builder.render(part,c -> {
            var styled = c.content() instanceof Node.Align<Void> aligned ? aligned.child() : c.content();
            assertThat(styled).isInstanceOf(Node.Box.class);
            return switch (mode) {
                case KEEP -> c.content();
                case WRAP -> Node.box(Style.builder().build(),c.content());
                case REPLACE -> Node.text(Text.plain("New"));
                default -> throw new AssertionError(mode);
            };
        });
        return builder.build();
    }

    private static PanelLayout.Page page(Theme theme) {
        var title = Text.plain("Town");
        var layout = Layout.<String>builder(title).theme(theme).root(Controls.button(title,"pay")).build();
        var fonts = LayoutFonts.INSTANCE;
        var scope = BuildScope.of(theme,288,Locale.ENGLISH,fonts,t -> Component.text("Town"));
        var drawing = Drawing.layout(layout,scope.locale(),fonts,scope.resolve());
        var hits = LayoutHits.of(drawing,Math.ceilDiv(drawing.height(),9),null);
        return new LayoutRenderer(fonts,LayoutSprites.INSTANCE).compile(layout,drawing,hits,scope,
                Component.text("Leave"),ignored -> {});
    }

    private static PanelLayout.Page window(Theme theme) {
        var button = new DialogModel.Button(Component.text("Pay"),null,new ButtonRole.Pick(0));
        var exit = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
        var model = new DialogModel(Component.text("Town"),List.of(),List.of(),List.of(button),exit,
                DialogModel.Kind.MULTI_ACTION,false,null,null,null,1,theme);
        var result = new PanelLayout(PanelTheme.read(Map.of(),ignored -> {})).layout(model);
        assertThat(result.reason()).isNull();
        return result.page();
    }

    private static Set<Integer> colors(Component component) {
        WindowFonts.check(component);
        var result = new HashSet<Integer>();
        for (var child : component.iterable(ComponentIteratorType.DEPTH_FIRST))
            if (child.color()!=null) result.add(child.color().value());
        return result;
    }

    @Test void wrappingTheStyledTitleKeepsItsAlignment() {
        var theme = Theme.LIGHT.toBuilder().style(LayoutPart.TITLE,(s,st) -> s.textAlign(Node.Alignment.END)).build();
        var wrapped = theme.toBuilder().render(LayoutPart.TITLE,c -> Node.box(Style.builder().build(),c.content())).build();
        assertThat(window(wrapped).title()).isEqualTo(window(theme).title());
    }

    @ParameterizedTest @EnumSource(Mode.class)
    void leave(Mode mode) {
        var theme = theme(LayoutPart.LEAVE,mode);
        for (var exit : List.of(page(theme).actions().getFirst().label(),window(theme).exit().label())) {
            var palette = colors(exit);
            if (mode==Mode.REPLACE)
                assertThat(palette).doesNotContain(FILL,EDGE).contains(theme.surface(),theme.border());
            else assertThat(palette).contains(FILL,EDGE);
        }
    }

    @ParameterizedTest @EnumSource(Mode.class)
    void title(Mode mode) {
        var theme = theme(LayoutPart.TITLE,mode);
        assertThat(colors(page(theme).body()).contains(INK)).isEqualTo(mode!=Mode.REPLACE);
        assertThat(colors(window(theme).title()).contains(INK)).isEqualTo(mode!=Mode.REPLACE);
    }

    @ParameterizedTest @EnumSource(Mode.class)
    void body(Mode mode) {
        var theme = theme(ButtonPart.BODY,mode);
        for (var face : List.of(page(theme).body(),window(theme).actions().getFirst().label())) {
            if (mode==Mode.REPLACE) assertThat(colors(face)).doesNotContain(FILL,EDGE);
            else assertThat(colors(face)).contains(FILL,EDGE);
        }
    }

    @ParameterizedTest @EnumSource(Mode.class)
    void label(Mode mode) {
        var theme = theme(ButtonPart.LABEL,mode);
        assertThat(colors(page(theme).body()).contains(INK)).isEqualTo(mode!=Mode.REPLACE);
        assertThat(colors(window(theme).actions().getFirst().label()).contains(INK)).isEqualTo(mode!=Mode.REPLACE);
    }
}
