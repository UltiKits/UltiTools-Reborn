package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.FormInput;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.dialog.layout.ControlSkin;
import com.ultikits.ultitools.ui.layout.DrawCommand;
import com.ultikits.ultitools.ui.layout.Drawing;
import com.ultikits.ultitools.ui.layout.FormPage;
import java.util.List;

/**
 * Whether a drawn form stays complete on a client that skips every widget outside the scroll area, as Java 26.4 does.
 * The form header draws the plate, the field backgrounds and the slider values of the whole form. A later widget
 * draws the border of a text field and the track of a slider.
 */
final class FormScroll {
    /** The scroll area of the smallest window: 240 high, with a header and a footer of 33. Larger windows scroll less. */
    private static final int VIEW = 240 - 2 * 33;
    private static final int GAP = 10;
    private static final int PADDING = 8;
    private static final int BUTTON = 20;
    /** A button below Submit with its gap. */
    private static final int ROW = 22;

    private FormScroll() {}

    static boolean complete(FormPage<?> root, Drawing<?> drawing) {
        var fields = drawing.commands().stream().filter(DrawCommand.NativeControl.class::isInstance)
                .map(command -> ((DrawCommand.NativeControl) command).rect()).toList();
        if (fields.isEmpty()) return true;
        // The header widget pads its text, so every widget after it is that much lower than in the drawing.
        int header = fields.getFirst().y() - GAP + PADDING;
        int submit = fields.getLast().y() + fields.getLast().height() + GAP + PADDING;
        int content = submit + BUTTON + ROW * root.controls().size();
        if (content - VIEW > header) return false;
        List<FormInput<?>> inputs = root.form().inputs();
        for (int i = 0; i < inputs.size(); i++) {
            if (!(inputs.get(i) instanceof TextInput || inputs.get(i) instanceof SliderInput)) continue;
            int next = ControlSkin.painter(root, i);
            if ((next == inputs.size() ? submit : fields.get(next).y() + PADDING) > VIEW) return false;
        }
        return true;
    }
}
