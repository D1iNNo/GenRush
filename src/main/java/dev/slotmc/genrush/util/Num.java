package dev.slotmc.genrush.util;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;

public final class Num {
    private Num() {}

    private static List<String> suffixes = List.of("", "k", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc",
            "UDc", "DDc", "TDc", "QaDc", "QiDc", "SxDc", "SpDc", "OcDc", "NoDc", "Vg");
    private static final ThreadLocal<DecimalFormat> TWO = ThreadLocal.withInitial(() -> new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US)));
    private static final ThreadLocal<DecimalFormat> COMMAS = ThreadLocal.withInitial(() -> new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.US)));

    public static void setSuffixes(List<String> list) {
        if (list != null && !list.isEmpty()) suffixes = list;
    }

    /** 1234567 -> 1.23M */
    public static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        boolean neg = v < 0;
        v = Math.abs(v);
        if (v < 1000) return (neg ? "-" : "") + TWO.get().format(v);
        int idx = (int) Math.floor(Math.log10(v) / 3 + 1e-9);
        idx = Math.max(0, Math.min(idx, suffixes.size() - 1));
        v = v / Math.pow(1000, idx);
        String num = TWO.get().format(v);
        if (num.equals("1,000") && idx < suffixes.size() - 1) { idx++; num = "1"; } // 999.999 rounding
        return (neg ? "-" : "") + num + suffixes.get(idx);
    }

    /** 1234567 -> 1,234,567 */
    public static String commas(double v) {
        return COMMAS.get().format(Math.floor(v));
    }

    public static String dec(double v) {
        return TWO.get().format(v);
    }

    /** Accepts 1000, 1.5k, 2M, 3.2B, 1e12 ... returns NaN if invalid. */
    public static double parse(String s) {
        if (s == null || s.isBlank()) return Double.NaN;
        s = s.trim().replace(",", "");
        try { return Double.parseDouble(s); } catch (NumberFormatException ignored) {}
        for (int i = suffixes.size() - 1; i > 0; i--) {
            String suf = suffixes.get(i);
            if (s.toLowerCase().endsWith(suf.toLowerCase())) {
                try {
                    return Double.parseDouble(s.substring(0, s.length() - suf.length())) * Math.pow(1000, i);
                } catch (NumberFormatException ignored) {}
            }
        }
        return Double.NaN;
    }

    /** "1h30m", "90s", "2d", "600" (seconds) -> seconds; -1 if invalid */
    public static long parseTime(String s) {
        if (s == null || s.isBlank()) return -1;
        s = s.trim().toLowerCase();
        try { return Long.parseLong(s); } catch (NumberFormatException ignored) {}
        long total = 0; StringBuilder num = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isDigit(c)) { num.append(c); continue; }
            if (num.length() == 0) return -1;
            long n = Long.parseLong(num.toString()); num.setLength(0);
            switch (c) {
                case 's': total += n; break;
                case 'm': total += n * 60; break;
                case 'h': total += n * 3600; break;
                case 'd': total += n * 86400; break;
                case 'w': total += n * 604800; break;
                default: return -1;
            }
        }
        if (num.length() > 0) total += Long.parseLong(num.toString());
        return total;
    }

    public static String time(long seconds) {
        if (seconds <= 0) return "0s";
        long d = seconds / 86400, h = (seconds % 86400) / 3600, m = (seconds % 3600) / 60, s = seconds % 60;
        StringBuilder b = new StringBuilder();
        if (d > 0) b.append(d).append("d ");
        if (h > 0) b.append(h).append("h ");
        if (m > 0) b.append(m).append("m ");
        if (s > 0 && d == 0) b.append(s).append("s");
        return b.toString().trim();
    }

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_LETTERS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    /** 1 -> I, 14 -> XIV. 0 and below stay digits. */
    public static String roman(int n) {
        if (n <= 0) return String.valueOf(n);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ROMAN_VALUES.length; i++) while (n >= ROMAN_VALUES[i]) { b.append(ROMAN_LETTERS[i]); n -= ROMAN_VALUES[i]; }
        return b.toString();
    }

    public static String bar(double progress, int length, String done, String todo, String ch) {
        progress = Math.max(0, Math.min(1, progress));
        int filled = (int) Math.round(progress * length);
        StringBuilder b = new StringBuilder(done);
        for (int i = 0; i < length; i++) {
            if (i == filled) b.append(todo);
            b.append(ch);
        }
        return b.toString();
    }
}
