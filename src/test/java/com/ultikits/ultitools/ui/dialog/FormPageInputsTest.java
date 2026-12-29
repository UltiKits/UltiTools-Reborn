package com.ultikits.ultitools.ui.dialog;

import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FormPageInputsTest {
    @Test void onlyThePackedCheckboxDropsItsLabel() {
        for (boolean value : new boolean[]{false, true}) {
            var label = Component.text("Delivery 配送".repeat(40));
            var plain = new DialogModel.Toggle("f0", label, value);
            assertEquals(new DialogModel.Toggle("f0", Component.empty(), value), FormPageInputs.checkbox(plain));
            assertEquals(label, plain.label());
        }
    }
}
