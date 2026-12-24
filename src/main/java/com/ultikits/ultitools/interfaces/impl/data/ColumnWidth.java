package com.ultikits.ultitools.interfaces.impl.data;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How much a MySQL column type can hold, as two limits that must both be large enough. Text counts
 * characters and bytes, because {@code VARCHAR} is limited by the former and {@code TEXT} by the
 * latter. Integers count bits below and above zero, and decimals count digits before and after the
 * point. Only types of the same kind can be compared.
 */
record ColumnWidth(String type, boolean unsigned, Kind kind, long first, long second) {
    enum Kind { TEXT, BINARY, INTEGER, DECIMAL, FLOATING }

    private static final int UTF8MB4_BYTES = 4;
    private static final Pattern TYPE = Pattern.compile(
            "\\s*([A-Z]+)(?:\\s+PRECISION\\b)?(?:\\s*\\(\\s*(\\d{1,9})\\s*(?:,\\s*(\\d{1,9})\\s*)?\\))?((?:\\s+(?:SIGNED|UNSIGNED|ZEROFILL)\\b)*).*",
            Pattern.DOTALL);

    /**
     * Whether {@code declared} holds everything {@code stored} can, and more, so that widening the
     * column loses nothing. False if each type has values the other lacks, such as {@code INT} and
     * {@code INT UNSIGNED}, or if either type is not understood.
     */
    static boolean isNarrower(String stored, String declared) {
        ColumnWidth actual = parse(stored);
        ColumnWidth wanted = parse(declared);
        return actual != null && wanted != null && actual.kind == wanted.kind && !wanted.rewritesValuesOf(actual)
                && actual.first <= wanted.first && actual.second <= wanted.second
                && (actual.first < wanted.first || actual.second < wanted.second || actual.unsigned && !wanted.unsigned);
    }

    /** BINARY pads every value, CHAR drops trailing spaces, and an unsigned column has no negative values. */
    private boolean rewritesValuesOf(ColumnWidth stored) {
        return "BINARY".equals(type) || ("CHAR".equals(type) && !"CHAR".equals(stored.type))
                || (unsigned && !stored.unsigned);
    }

    private static ColumnWidth parse(String definition) {
        Matcher type = TYPE.matcher(definition.toUpperCase(Locale.ROOT));
        if (!type.matches()) {
            return null;
        }
        String name = type.group(1);
        String size = type.group(2);
        boolean unsigned = type.group(4).contains("UNSIGNED") || type.group(4).contains("ZEROFILL");
        // MySQL picks a type of another size for TEXT(n) and BLOB(n). FLOAT(p) and the deprecated
        // (M,D) forms have limits of their own.
        if (size != null && List.of("TEXT", "BLOB", "FLOAT", "DOUBLE").contains(name)) {
            return null;
        }
        return of(name, unsigned, size, type.group(3));
    }

    private static ColumnWidth of(String name, boolean unsigned, String size, String fraction) {
        long length = number(size, 1);
        return switch (name) {
            case "CHAR", "VARCHAR" -> new ColumnWidth(name, false, Kind.TEXT, length, UTF8MB4_BYTES * length);
            case "TINYTEXT" -> same(name, Kind.TEXT, 0xFFL);
            case "TEXT" -> same(name, Kind.TEXT, 0xFFFFL);
            case "MEDIUMTEXT" -> same(name, Kind.TEXT, 0xFFFFFFL);
            case "LONGTEXT" -> same(name, Kind.TEXT, 0xFFFFFFFFL);
            case "BINARY", "VARBINARY" -> same(name, Kind.BINARY, length);
            case "TINYBLOB" -> same(name, Kind.BINARY, 0xFFL);
            case "BLOB" -> same(name, Kind.BINARY, 0xFFFFL);
            case "MEDIUMBLOB" -> same(name, Kind.BINARY, 0xFFFFFFL);
            case "LONGBLOB" -> same(name, Kind.BINARY, 0xFFFFFFFFL);
            case "TINYINT" -> integer(name, 8, unsigned);
            case "SMALLINT" -> integer(name, 16, unsigned);
            case "MEDIUMINT" -> integer(name, 24, unsigned);
            case "INT", "INTEGER" -> integer(name, 32, unsigned);
            case "BIGINT" -> integer(name, 64, unsigned);
            case "DECIMAL", "NUMERIC" -> {
                long scale = number(fraction, 0);
                yield new ColumnWidth(name, unsigned, Kind.DECIMAL, number(size, 10) - scale, scale);
            }
            case "FLOAT" -> new ColumnWidth(name, unsigned, Kind.FLOATING, 4, 4);
            case "DOUBLE" -> new ColumnWidth(name, unsigned, Kind.FLOATING, 8, 8);
            default -> null;
        };
    }

    private static long number(String digits, long fallback) {
        return digits == null ? fallback : Long.parseLong(digits);
    }

    private static ColumnWidth same(String type, Kind kind, long limit) {
        return new ColumnWidth(type, false, kind, limit, limit);
    }

    private static ColumnWidth integer(String type, int bits, boolean unsigned) {
        return new ColumnWidth(type, unsigned, Kind.INTEGER, unsigned ? 0 : bits - 1, unsigned ? bits : bits - 1);
    }
}
