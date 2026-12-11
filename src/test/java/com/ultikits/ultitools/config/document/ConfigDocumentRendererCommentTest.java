package com.ultikits.ultitools.config.document;

import static com.ultikits.ultitools.config.document.ConfigDocumentWriteTest.path;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ConfigDocument - emitted comment layout")
class ConfigDocumentRendererCommentTest {

    private static final String SEPARATOR_TAIL = "  b:\n    # note\n\n    # framework\n    k: 1\n    # tail\n\n"
            + "        # operator deep\n    m: 2\n";

    /**
     * 17-64 review round 2 R2-01: the renderer injects nothing into document text, so a value or comment holding any
     * characters - here {@code #} followed by U+E000..U+E002 - renders byte for byte, unchanged or after an edit.
     */
    @Test
    @DisplayName("a value and a comment holding '#' and private-use characters render byte for byte")
    void privateUseCharactersAfterAHashSurviveRendering() throws Exception {
        String text = "item:\n  # note\n\n  # a#\uE000\uE001\uE002b\n  v: a#\uE000\uE001\uE002b\n  w: 1\n";
        assertThat(ConfigDocument.parse(text).render()).isEqualTo(text);
        ConfigDocument edited = ConfigDocument.parse(text);
        edited.set(path("item", "w"), 2);
        assertThat(edited.render()).isEqualTo(text.replace("w: 1", "w: 2"));
        ConfigDocument inMemory = ConfigDocument.parse("item:\n  # note\n\n  # x\n  w: 1\n");
        inMemory.set(path("item", "w"), "#\uE000\uE001\uE002x");
        assertThat(ConfigDocument.parse(inMemory.render()).get(path("item", "w"))).isEqualTo("#\uE000\uE001\uE002x");
    }

    /**
     * 17-64 review round 2 R2-02: a comment line the emitter misplaces after a blank line goes back to its own column,
     * not to the column of the line before it - an operator's deeper comment stays where the operator put it.
     */
    @Test
    @DisplayName("an operator's deeper comment after a blank line keeps its own column")
    void deeperCommentAfterABlankLineKeepsItsOwnColumn() throws Exception {
        String text = "item:\n  # a\n\n    # b deeper\n  n: 1\n";
        assertThat(ConfigDocument.parse(text).render()).isEqualTo(text);
        ConfigDocument edited = ConfigDocument.parse(text);
        edited.set(path("item", "n"), 2);
        assertThat(edited.render()).isEqualTo(text.replace("n: 1", "n: 2"));
    }

    /** A file whose first value holds {@code separator}, in the form the renderer itself writes it, then comment runs. */
    private static String fileWithSeparatorValue(String separator) {
        ConfigDocument value = ConfigDocument.empty();
        value.set(path("a", "s"), "x" + separator + "y");
        return value.render() + SEPARATOR_TAIL;
    }

    /**
     * 17-64 review round 3 R3-01: SnakeYAML writes U+2028 and U+2029 raw inside a value and its reader counts them (and
     * U+0085 and a lone CR) as line breaks; the realignment counts lines with exactly that set, so a comment after such
     * a value is located on its own line: the framework line stays at the key's column and the operator's deeper line at
     * its own, unchanged or after an edit.
     */
    @org.junit.jupiter.params.ParameterizedTest(name = "U+{0}")
    @org.junit.jupiter.params.provider.ValueSource(strings = {"2028", "2028 x4", "2029", "0085", "000D"})
    @DisplayName("comments after a value holding a line separator keep their columns")
    void commentsAfterAValueHoldingALineSeparatorKeepTheirColumns(String code) throws Exception {
        String one = String.valueOf((char) Integer.parseInt(code.substring(0, 4), 16));
        String separator = code.endsWith("x4") ? one + one + one + one : one;
        String text = fileWithSeparatorValue(separator);
        assertThat(text).endsWith(SEPARATOR_TAIL);

        assertThat(ConfigDocument.parse(text).render()).isEqualTo(text);
        ConfigDocument edited = ConfigDocument.parse(text);
        edited.set(path("a", "b", "m"), 3);
        assertThat(edited.render()).isEqualTo(text.replace("m: 2", "m: 3"));
    }

    /**
     * 17-64 review round 3 (self-check): a move is applied only when its line, after the spaces, is exactly {@code #} plus
     * the comment it was matched to, at the expected column; any mismatch leaves the whole output as emitted, so a future
     * misalignment can only be a no-op.
     */
    @Test
    @DisplayName("a misaligned move leaves the whole output as emitted")
    void misalignedMoveLeavesTheOutputAsEmitted() {
        String emitted = "a:\n  b:\n    # note\n\n        # framework\n    k: 1\n";
        ConfigDocumentRenderer.CommentMove right = new ConfigDocumentRenderer.CommentMove(4, 8, 4, "# framework");
        assertThat(ConfigDocumentRenderer.moveComments(emitted, Collections.singletonList(right)))
                .isEqualTo("a:\n  b:\n    # note\n\n    # framework\n    k: 1\n");

        ConfigDocumentRenderer.CommentMove otherComment = new ConfigDocumentRenderer.CommentMove(2, 4, 2, "# framework");
        ConfigDocumentRenderer.CommentMove wrongColumn = new ConfigDocumentRenderer.CommentMove(4, 6, 4, "# framework");
        ConfigDocumentRenderer.CommentMove notAComment = new ConfigDocumentRenderer.CommentMove(5, 4, 2, "# framework");
        for (ConfigDocumentRenderer.CommentMove wrong : Arrays.asList(otherComment, wrongColumn, notAComment)) {
            assertThat(ConfigDocumentRenderer.moveComments(emitted, Arrays.asList(right, wrong))).isEqualTo(emitted);
        }
    }

}
