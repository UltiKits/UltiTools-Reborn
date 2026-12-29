package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import net.kyori.adventure.text.Component;

final class DataLabels {
    private DataLabels() {}

    // Only an assigned container can give its internal row the remaining space.
    static <A> Node<A> share(BuildScope scope, Node<A> child) {
        return share(scope, 0, child);
    }

    static <A> Node<A> share(BuildScope scope, int frameWidth, Node<A> child) {
        return frameWidth == 0 && scope.defaultWidth() == 0 ? Node.flexible(child) : Node.fill(child);
    }

    static Component resolve(BuildScope scope, Text label) {
        return scope.resolve().apply(scope.singleLine(label));
    }
}
