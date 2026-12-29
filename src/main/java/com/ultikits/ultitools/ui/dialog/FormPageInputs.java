package com.ultikits.ultitools.ui.dialog;

import net.kyori.adventure.text.Component;

/** The packed page draws checkbox captions separately. Preserve the wire key and retry value. */
final class FormPageInputs {
    private FormPageInputs() {}

    static DialogModel.Toggle checkbox(DialogModel.Toggle field) {
        return new DialogModel.Toggle(field.key(), Component.empty(), field.initial());
    }
}
