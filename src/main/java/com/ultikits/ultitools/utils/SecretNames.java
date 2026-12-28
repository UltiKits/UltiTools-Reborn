package com.ultikits.ultitools.utils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jetbrains.annotations.ApiStatus;

/** The one list of words that make a setting's name look like it stores a secret. */
@ApiStatus.Internal
public final class SecretNames {
    private static final List<String> WORDS = List.of("password", "secret", "token", "credential", "key", "auth",
            "private", "cert", "passwd", "pwd");
    /** The user and password in front of the host of an address, up to the last {@code @}: a password can hold one. */
    private static final Pattern ADDRESS_LOGIN = Pattern.compile("://\\S+@");
    private static final String WORD = "(?i:" + String.join("|", WORDS) + ")";
    /** Colons, including the full-width one of Chinese text. */
    private static final String COLON = "[:\\uFF1A]";
    private static final String SEPARATOR = "\"?\\s*[=:\\uFF1A]\\s*";
    /**
     * Names before a colon that introduce a reason, not a value: an exception, a class in a package unless its name
     * ends like that of a setting, and the word "key" in a sentence about a setting's name.
     */
    private static final String NOT_A_SETTING = "[\\w.$-]*(?:Exception|Error)\\s*" + COLON
            + "|(?![\\w.$-]*" + WORD + "s?" + SEPARATOR + ")[a-z_]\\w*\\.[a-z_][\\w.$]*\\.[A-Z]"
            + "|(?<=\\b(?i:missing|unknown|duplicate|unexpected|undefined|unrecognized|unused|required|config|setting|"
            + "permission|message)\\s)(?i:keys?)\\s*" + COLON;
    /** A secret-shaped name, a separator and the value; a value whose quotes are not closed goes on to the end. */
    private static final Pattern NAMED_VALUE = Pattern.compile("(?<![\\w.$-])(?!" + NOT_A_SETTING + ")([\\w.$-]*" + WORD
            + "[\\w.$-]*" + SEPARATOR + ")(?:(?i:bearer|basic)\\s+)?(?=\\S)(?:\"[^\"]*\"?|'[^']*'?)?\\S*");

    private SecretNames() {
    }

    /**
     * @param name a field name or a configuration key
     * @return whether it contains one of the words, in any letter case
     */
    public static boolean matches(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String last = lower.substring(lower.lastIndexOf('.') + 1);
        return last.equals("pass") || last.equals("pin") || WORDS.stream().anyMatch(lower::contains);
    }

    /**
     * Replaces the values it can recognise in free text with {@code ***}: the login in an address and what follows a
     * secret-shaped name. A secret without either of them stays, so this is no guarantee.
     */
    public static String maskValues(String text) {
        return NAMED_VALUE.matcher(ADDRESS_LOGIN.matcher(text).replaceAll("://***@")).replaceAll("$1***");
    }
}
