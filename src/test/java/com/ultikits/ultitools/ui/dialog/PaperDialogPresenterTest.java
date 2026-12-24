package com.ultikits.ultitools.ui.dialog;

import net.kyori.adventure.text.Component;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class PaperDialogPresenterTest {
    /** Without a value the client derives the height from the lines, as before 7.10.0. */
    @ParameterizedTest
    @CsvSource({"256,60,", "257,16,", "257,17,152", "8192,400,152"})
    void longTextBox_isAtMostSixteenLinesHigh(int maxLength, int maxLines, Integer height) {
        assertThat(PaperDialogPresenter.boxHeight(new DialogModel.Text("i0", Component.empty(), "", maxLength, maxLines)))
                .isEqualTo(height);
    }
}
