package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Config entry annotation.
 * <p>
 * As of 7.10.0 a setting, a list element, a map value or a component of another record can be declared as a record; a
 * converter registered for the record still comes first. The record is stored as one map:
 * <ul>
 *   <li>A component's key is its name. Write {@code @ConfigEntry(path = "display-name")} on the component for another
 *       key; it is one key without dots, and a component takes no {@link #comment()}.</li>
 *   <li>Every key is required and may not be empty ({@code key: ~}), unless the component is annotated with a
 *       {@code @Nullable} from any package; it is then {@code null}.</li>
 *   <li>A record that cannot be read is refused whole, never filled in: a missing key, a value of another type
 *       ({@code 2.5} for an {@code int}), an unreadable element of a list inside it, or a constructor that throws. A list
 *       element or map value is left out, and a setting that is itself a record runs on its declared default. One warning
 *       names the file, the component and the reason, the reload report repeats it, and the file is not changed.</li>
 *   <li>The constraint annotations are checked on components, with the outcome they have on a setting.</li>
 *   <li>A key no component has is reported at each load and reload, and kept with its place and comment when the record
 *       is written. New keys are written in component order, without those that are {@code null}.</li>
 * </ul>
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/config-file">Configuration</a>
 */
@Target({ElementType.FIELD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ConfigEntry {
    /**
     * The setting's dotted path in the file. An empty path (the default) uses the field name.
     * The file can hold the setting as nested keys, as one flat dotted key such as
     * {@code features.chat: false}, or in any other split at its dots. For example, {@code a.b.c}
     * can be read as {@code a.b:} with a child key {@code c}. Reads and writes use the form already
     * in the file and never add a second one. Load and reload reject a setting written in more than
     * one form, even if the values agree. Dots inside the keys of a bound map are part of those keys,
     * not path separators. {@link ConditionalOnConfig} and
     * {@link com.ultikits.ultitools.abstracts.AbstractConfigEntity#isPresentInFile(String)} resolve
     * paths the same way.
     *
     * @return the nested config entry path
     */
    String path() default "";

    /**
     * A single trimmed {@code {key}} token resolves through the module catalogue, so the entry's
     * comment follows the server's language: start-up and {@code /ul reload} rewrite the framework's
     * own comment lines in the current language, and a write that inserts the entry writes its comment;
     * a save, an operator change or a panel edit rewrites no comment. Only comment lines
     * the framework can identify as its own are rewritten: the entry's comment, as a whole or as
     * its trailing run of lines, equal byte for byte (at the entry's column, {@code "# "} and the
     * text) to the framework's rendering of the token in a catalogue
     * the module's jar ships, of a text an earlier module version shipped and listed in
     * {@link #previousComments()}, of the text the module resolves now, or of the bare token. Any other
     * comment line above the entry - an operator's note, a framework comment the operator edited -
     * is kept byte for byte, permanently. Literal comments are only supplied for new entries and
     * existing operator comments are retained.
     * Comments on individual list items are kept only while the list keeps its length
     * - the same as Bukkit, which keeps none.
     * @return the literal comment or single catalogue-key token
     */
    String comment() default "";

    /**
     * Comment texts earlier versions of the module shipped for this entry - for example the literal
     * comment it had before {@link #comment()} became a {@code {key}} token whose catalogue wording
     * then changed. On a token entry, a comment in a server's file that equals one of these texts in
     * the exact form the framework writes (the entry's column, {@code "# "} and the text) counts as
     * written by the framework: it is replaced by the current catalogue text and follows the server's
     * language from then on. A comment that differs in any character stays the operator's and is kept
     * byte for byte. Ignored on an entry whose comment is literal, which is never rewritten.
     *
     * @return the texts earlier versions shipped, one element per comment (a text may span lines)
     * @since 6.3.0
     */
    String[] previousComments() default {};
}
