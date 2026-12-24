package com.ultikits.ultitools.interfaces.impl.data;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How much a MySQL column type can hold, as two limits that must both be large enough. Text counts
 * characters and bytes, because {@code VARCHAR} is limited by the former and {@code TEXT} by the
 * latter. Integers count bits below and above zero, and decimals count digits before and after the
 * point. Only types of the same kind can be compared.
 */
record ColumnWidth(Kind kind, long first, long second) {
    enum Kind { TEXT, BINARY, INTEGER, DECIMAL, FLOATING }

    private static final int UTF8MB4_BYTES = 4;
    private static final Pattern TYPE = Pattern.compile(
            "\\s*([A-Z]+)(?:\\s*\\(\\s*(\\d{1,9})\\s*(?:,\\s*(\\d{1,9})\\s*)?\\))?((?:\\s+(?:SIGNED|UNSIGNED|ZEROFILL)\\b)*).*",
            Pattern.DOTALL);

    /**
     * Whether {@code declared} holds everything {@code stored} can, and more, so that widening the
     * column loses nothing. False if each type has values the other lacks, such as {@code INT} and
     * {@code INT UNSIGNED}, or if either type is not understood.
     */
    static boolean isNarrower(String stored, String declared) {
        ColumnWidth actual = parse(stored);
        ColumnWidth wanted = parse(declared);
        return actual != null && wanted != null && actual.kind == wanted.kind
                && actual.first <= wanted.first && actual.second <= wanted.second && !actual.equals(wanted);
    }

    private static ColumnWidth parse(String definition) {
        Matcher type = TYPE.matcher(definition.toUpperCase(Locale.ROOT));
        if (!type.matches()) {
            return null;
        }
        String size = type.group(2);
        long length = size == null ? 1 : Long.parseLong(size);
        boolean unsigned = type.group(4).contains("UNSIGNED") || type.group(4).contains("ZEROFILL");
        return switch (type.group(1)) {
            case "CHAR", "VARCHAR" -> new ColumnWidth(Kind.TEXT, length, UTF8MB4_BYTES * length);
            case "TINYTEXT" -> same(Kind.TEXT, 0xFFL);
            // MySQL picks a type of another size for TEXT(n) and BLOB(n).
            case "TEXT" -> size == null ? same(Kind.TEXT, 0xFFFFL) : null;
            case "MEDIUMTEXT" -> same(Kind.TEXT, 0xFFFFFFL);
            case "LONGTEXT" -> same(Kind.TEXT, 0xFFFFFFFFL);
            case "BINARY", "VARBINARY" -> same(Kind.BINARY, length);
            case "TINYBLOB" -> same(Kind.BINARY, 0xFFL);
            case "BLOB" -> size == null ? same(Kind.BINARY, 0xFFFFL) : null;
            case "MEDIUMBLOB" -> same(Kind.BINARY, 0xFFFFFFL);
            case "LONGBLOB" -> same(Kind.BINARY, 0xFFFFFFFFL);
            case "TINYINT" -> integer(8, unsigned);
            case "SMALLINT" -> integer(16, unsigned);
            case "MEDIUMINT" -> integer(24, unsigned);
            case "INT", "INTEGER" -> integer(32, unsigned);
            case "BIGINT" -> integer(64, unsigned);
            case "DECIMAL", "NUMERIC" -> decimal(size == null ? 10 : length, type.group(3));
            // FLOAT(p) and the deprecated (M,D) forms have limits of their own.
            case "FLOAT" -> size == null ? same(Kind.FLOATING, 4) : null;
            case "DOUBLE" -> size == null ? same(Kind.FLOATING, 8) : null;
            default -> null;
        };
    }

    private static ColumnWidth same(Kind kind, long limit) {
        return new ColumnWidth(kind, limit, limit);
    }

    private static ColumnWidth integer(int bits, boolean unsigned) {
        return unsigned ? new ColumnWidth(Kind.INTEGER, 0, bits) : same(Kind.INTEGER, bits - 1);
    }

    private static ColumnWidth decimal(long precision, String scale) {
        long fraction = scale == null ? 0 : Long.parseLong(scale);
        return new ColumnWidth(Kind.DECIMAL, precision - fraction, fraction);
    }
}
