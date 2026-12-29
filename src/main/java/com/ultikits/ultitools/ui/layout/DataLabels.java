package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;

final class DataLabels {
    private DataLabels() {}

    static String resolve(BuildScope scope, Text label) {
        return scope.resolve().apply(label).replaceAll("\\R", " ");
    }

    static Text singleLine(BuildScope scope, Text label) {
        return Text.plain(resolve(scope, label));
    }
}
