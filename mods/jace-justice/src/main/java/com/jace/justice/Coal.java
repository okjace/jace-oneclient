package com.jace.justice;

import java.math.BigInteger;
import java.util.Locale;

/** Coal amounts for the jail. There's no top limit, so they're BigIntegers. */
final class Coal {
    private Coal() {}

    /** Guards data.yml from a number pasted a million digits long. Far past anything anyone types. */
    static final int MAX_DIGITS = 10_000;

    /** A whole number of 1 or more (commas and underscores are fine), or the fallback. */
    static BigInteger parse(String s, BigInteger fallback) {
        BigInteger n = parse(s);
        return n == null ? fallback : n;
    }

    /** A whole number of 1 or more, or null if it isn't one. */
    static BigInteger parse(String s) {
        if (s == null) return null;
        String t = s.trim().replace(",", "").replace("_", "");
        if (t.startsWith("+")) t = t.substring(1);
        if (t.isEmpty() || t.length() > MAX_DIGITS) return null;
        for (int i = 0; i < t.length(); i++) if (!Character.isDigit(t.charAt(i)) || t.charAt(i) > '9') return null;
        BigInteger n = new BigInteger(t);
        return n.signum() > 0 ? n : null;
    }

    /** With commas: 9,999,999. */
    static String text(BigInteger n) {
        return String.format(Locale.ROOT, "%,d", n);
    }

    static String text(long n) {
        return String.format(Locale.ROOT, "%,d", n);
    }
}
