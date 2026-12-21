package com.ultikits.ultitools.interfaces.impl.data;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * SQLite 3.49.1 REAL to TEXT conversion (%!.15g), also used without a SQLite connection.
 * The driver widens Float before binding. Rounding the original double directly, even to
 * 15 significant digits, disagrees with SQLite at some decimal boundaries.
 * See sqlite3FpDecode and dekkerMul2 in SQLite's src/util.c and etGENERIC in src/printf.c.
 */
final class SqliteRealText {
    private static final MathContext PRECISION = new MathContext(15, RoundingMode.HALF_UP);
    private double high;
    private double low;
    private int exponent;

    private SqliteRealText(double magnitude) {
        high = magnitude;
    }

    static Object bind(Number number) {
        double value = number.doubleValue();
        if (!Double.isFinite(value)) {
            return number;
        }
        if (value == 0) {
            return "0.0";
        }
        BigDecimal rounded = new SqliteRealText(Math.abs(value)).rounded().stripTrailingZeros();
        int power = rounded.precision() - rounded.scale() - 1;
        boolean scientific = power < -4 || power >= PRECISION.getPrecision();
        String digits = (scientific ? rounded.movePointLeft(power) : rounded).toPlainString();
        String text = (value < 0 ? "-" : "") + digits + (digits.contains(".") ? "" : ".0");
        if (!scientific) {
            return text;
        }
        return text + (power < 0 ? "e-" : "e+") + (Math.abs(power) < 10 ? "0" : "") + Math.abs(power);
    }

    // Scale a positive finite magnitude to 18 or 19 digits. SQLite truncates both
    // parts separately before rounding. The corrections are the low parts of 10^n.
    private BigDecimal rounded() {
        while (high > 9.223372036854774784e118) {
            multiply(1e-100, -1.99918998026028836196e-117, 100);
        }
        while (high > 9.223372036854774784e28) {
            multiply(1e-10, -3.6432197315497741579e-27, 10);
        }
        while (high > 9.223372036854774784e18) {
            multiply(1e-1, -5.5511151231257827021e-18, 1);
        }
        while (high < 9.223372036854774784e-83) {
            multiply(1e100, -1.5902891109759918046e83, -100);
        }
        while (high < 9.223372036854774784e7) {
            multiply(1e10, 0, -10);
        }
        while (high < 9.22337203685477478e17) {
            multiply(1e1, 0, -1);
        }
        return BigDecimal.valueOf((long) high + (long) low, -exponent).round(PRECISION);
    }

    // Keep SQLite's split and evaluation order so the last retained digit agrees.
    private void multiply(double factor, double correction, int power) {
        double x = top(high);
        double y = top(factor);
        double dx = high - x;
        double dy = factor - y;
        double product = x * y;
        double cross = x * dy + dx * y;
        double sum = product + cross;
        double error = high * correction + low * factor + (product - sum + cross + dx * dy);
        high = sum + error;
        low = sum - high + error;
        exponent += power;
    }

    private static double top(double number) {
        return Double.longBitsToDouble(Double.doubleToRawLongBits(number) & 0xfffffffffc000000L);
    }
}
