package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import net.kyori.adventure.text.Component;

final class DataLabels {
    private DataLabels() {}

    static Component resolve(BuildScope scope, Text label) {
        return scope.resolve().apply(scope.singleLine(label));
    }
}
