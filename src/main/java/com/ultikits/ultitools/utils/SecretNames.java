package com.ultikits.ultitools.utils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.jetbrains.annotations.ApiStatus;

/** The one list of words that make a setting's name look like it stores a secret. */
@ApiStatus.Internal
public final class SecretNames {
    private static final List<String> WORDS = List.of("password", "secret", "token", "credential", "key", "auth",
            "private", "cert");
    /** The user and password in front of the host of an address, up to the last {@code @}: a password can hold one. */
    private static final Pattern ADDRESS_LOGIN = Pattern.compile("://\\S+@");
    /**
     * A secret-shaped name, {@code =} or {@code :}, and the value. The name of an exception or another class in a
     * package also stands before a colon, but what follows it is the reason itself, so it is left alone.
     */
    private static final Pattern NAMED_VALUE = Pattern.compile("(?<![\\w.$-])(?!(?:[a-z_]\\w*\\.){2,}[A-Z])([\\w.$-]*(?i:"
            + String.join("|", WORDS) + ")[\\w.$-]*\"?\\s*[=:]\\s*)(?:(?i:bearer|basic)\\s+)?(?=\\S)(?:\"[^\"]*\"|'[^']*')?\\S*");

    private SecretNames() {
    }

    /**
     * @param name a field name or a configuration key
     * @return whether it contains one of the words, in any letter case
     */
    public static boolean matches(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return WORDS.stream().anyMatch(lower::contains);
    }

    /**
     * Replaces the values it can recognise in free text with {@code ***}: the login in an address and what follows a
     * secret-shaped name. A secret without either of them stays, so this is no guarantee.
     */
    public static String maskValues(String text) {
        return NAMED_VALUE.matcher(ADDRESS_LOGIN.matcher(text).replaceAll("://***@")).replaceAll("$1***");
    }
}
