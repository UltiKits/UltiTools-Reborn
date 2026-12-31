package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import java.util.EnumMap;
import java.util.function.Function;

/** A single build's named slots. Action binding stays outside the replaceable face. */
final class DisplayFrame<A,P extends Enum<P> & Part<ControlState>> {
    private final BuildScope scope;
    private final PartComponent<A,P,ControlState> parts;
    private final ControlState state;
    private final EnumMap<P,Node<A>> nodes;
    private final P body;

    DisplayFrame(BuildScope scope, PartComponent<A,P,ControlState> parts, P body, ControlState state) {
        this.scope = scope;
        this.parts = parts;
        this.body = body;
        this.state = state;
        nodes = new EnumMap<>(body.getDeclaringClass());
    }

    static int color(Theme theme, Tone tone) {
        return switch (tone) {
            case DEFAULT -> theme.border();
            case SUCCESS -> theme.success();
            case DANGER -> theme.danger();
            case WARNING -> theme.warning();
            case INFO -> theme.info();
            default -> theme.accent();
        };
    }

    void add(P part, Style.Builder style, Node<A> child) {
        if (child == null) {
            parts.unavailable(part,"supply the corresponding content before customizing it");
        } else {
            nodes.put(part,parts.part(part,state,true,style.build(),child));
        }
    }

    void headings(P title, P description, Text name, Text detail) {
        add(title, Style.builder().bold(true), name == null ? null : Node.text(name));
        add(description, Style.builder().textColor(scope.theme().muted()), detail == null ? null : Node.text(detail));
    }

    void action(P part, Text label, A value) {
        if (label == null) {
            parts.unavailable(part,"set action(label, value) first");
            return;
        }
        var theme = scope.theme();
        var style = Style.builder().padding(4).radius(3).border(value == null ? theme.border() : theme.accent())
                .textColor(value == null ? theme.muted() : theme.text()).build();
        var name = DataLabels.singleName(scope,label);
        var face = parts.part(part,state,value != null,style,Node.<A>text(name).overflow(Node.Overflow.ELLIPSIS));
        nodes.put(part,parts.target(name,value,face));
    }

    Node<A> finish(Style.Builder style, Node.Alignment align) {
        return finish(style, align, 4);
    }

    Node<A> finish(Style.Builder style, Node.Alignment align, int gap) {
        return finish(style,Node.<A>column(gap,java.util.List.copyOf(nodes.values())).crossAxis(align));
    }

    Node<A> notice(Style.Builder style, P leading) {
        var lines = new java.util.ArrayList<>(nodes.values());
        Node<A> icon = nodes.get(leading);
        if (icon == null) return finish(style,Node.column(4,lines));
        lines.remove(icon);
        return finish(style,Node.row(5,icon,DataLabels.share(scope,Node.column(4,lines))));
    }

    Node<A> centered(Style.Builder style) {
        var column = Node.<A>column(4,java.util.List.copyOf(nodes.values())).crossAxis(Node.Alignment.CENTER);
        return finish(style,Node.align(Node.Alignment.CENTER,Node.Alignment.START,column));
    }

    private Node<A> finish(Style.Builder style, Node<A> content) {
        var frame = style.build();
        Function<Node<A>,Node<A>> wrap = child -> parts.part(body,state,true,frame,child);
        var result = wrap.apply(content);
        nodes.put(body,result);
        return parts.arrange(scope,state,true,nodes,wrap,() -> result);
    }
}
