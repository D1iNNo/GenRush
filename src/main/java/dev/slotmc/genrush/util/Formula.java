package dev.slotmc.genrush.util;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small math expression evaluator used for every configurable formula.
 * Supports + - * / % ^, parentheses, variables ({level} or level) and
 * functions: min max floor ceil round sqrt abs log ln log10 pow exp clamp.
 * Expressions are compiled once and cached.
 */
public final class Formula {
    private Formula() {}

    private interface Node { double eval(Map<String, Double> v); }

    private static final Map<String, Node> CACHE = new ConcurrentHashMap<>();

    public static double eval(String expr, Map<String, Double> vars) {
        if (expr == null || expr.isBlank()) return 0;
        Node n = CACHE.computeIfAbsent(expr, e -> new Parser(e.replace("{", "").replace("}", "")).parse());
        double r = n.eval(vars == null ? Map.of() : vars);
        return Double.isNaN(r) ? 0 : r;
    }

    public static double eval(String expr, Object... kv) {
        Map<String, Double> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), ((Number) kv[i + 1]).doubleValue());
        return eval(expr, m);
    }

    private static final java.util.regex.Pattern CALC = java.util.regex.Pattern.compile("\\{calc:([^{}]*(?:\\{[^{}]*}[^{}]*)*)}");

    /** Replaces every {calc:expression} with its result (whole numbers without decimals). */
    public static String calcTags(String s) { return calcTags(s, false); }

    /** Same, with {@code commas} = whole numbers as 1,234,567 (for text players read, not for commands). */
    public static String calcTags(String s, boolean commas) {
        if (s == null || !s.contains("{calc:")) return s;
        java.util.regex.Matcher m = CALC.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            double v;
            try { v = eval(m.group(1), Map.of()); } catch (Exception e) { v = 0; }
            boolean whole = v == Math.floor(v) && Math.abs(v) < 9e15;
            String out = whole ? (commas ? Num.commas(v) : String.valueOf((long) v)) : String.valueOf(v);
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(out));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Throws IllegalArgumentException if invalid. */
    public static void validate(String expr) {
        new Parser(expr.replace("{", "").replace("}", "")).parse();
    }

    private static final class Parser {
        private final String s;
        private int pos = -1, ch;

        Parser(String s) { this.s = s; }

        void next() { ch = (++pos < s.length()) ? s.charAt(pos) : -1; }

        boolean eat(int c) {
            while (ch == ' ') next();
            if (ch == c) { next(); return true; }
            return false;
        }

        Node parse() {
            next();
            Node x = expr();
            if (pos < s.length()) throw new IllegalArgumentException("Unexpected '" + (char) ch + "' in formula: " + s);
            return x;
        }

        Node expr() {
            Node x = term();
            for (;;) {
                if (eat('+')) { Node a = x, b = term(); x = v -> a.eval(v) + b.eval(v); }
                else if (eat('-')) { Node a = x, b = term(); x = v -> a.eval(v) - b.eval(v); }
                else return x;
            }
        }

        Node term() {
            Node x = factor();
            for (;;) {
                if (eat('*')) { Node a = x, b = factor(); x = v -> a.eval(v) * b.eval(v); }
                else if (eat('/')) { Node a = x, b = factor(); x = v -> { double d = b.eval(v); return d == 0 ? 0 : a.eval(v) / d; }; }
                else if (eat('%')) { Node a = x, b = factor(); x = v -> { double d = b.eval(v); return d == 0 ? 0 : a.eval(v) % d; }; }
                else return x;
            }
        }

        Node factor() {
            if (eat('+')) return factor();
            if (eat('-')) { Node a = factor(); return v -> -a.eval(v); }
            Node x;
            int start = this.pos;
            if (eat('(')) {
                x = expr();
                if (!eat(')')) throw new IllegalArgumentException("Missing ')' in formula: " + s);
            } else if ((ch >= '0' && ch <= '9') || ch == '.') {
                while ((ch >= '0' && ch <= '9') || ch == '.' || ch == 'e' || ch == 'E') next();
                double d = Double.parseDouble(s.substring(start, this.pos));
                x = v -> d;
            } else if (Character.isLetter(ch) || ch == '_') {
                while (Character.isLetterOrDigit(ch) || ch == '_') next();
                String name = s.substring(start, this.pos).trim();
                if (eat('(')) {
                    java.util.List<Node> args = new java.util.ArrayList<>();
                    if (!eat(')')) {
                        do { args.add(expr()); } while (eat(','));
                        if (!eat(')')) throw new IllegalArgumentException("Missing ')' after " + name + " in formula: " + s);
                    }
                    x = function(name.toLowerCase(), args.toArray(new Node[0]));
                } else {
                    x = v -> v.getOrDefault(name, 0.0);
                }
            } else {
                throw new IllegalArgumentException("Unexpected '" + (ch == -1 ? "end" : String.valueOf((char) ch)) + "' in formula: " + s);
            }
            if (eat('^')) { Node a = x, b = factor(); x = v -> Math.pow(a.eval(v), b.eval(v)); }
            return x;
        }

        Node function(String n, Node[] a) {
            switch (n) {
                case "min": return v -> { double m = Double.MAX_VALUE; for (Node x : a) m = Math.min(m, x.eval(v)); return m; };
                case "max": return v -> { double m = -Double.MAX_VALUE; for (Node x : a) m = Math.max(m, x.eval(v)); return m; };
                case "floor": return v -> Math.floor(a[0].eval(v));
                case "ceil": return v -> Math.ceil(a[0].eval(v));
                case "round": return v -> Math.round(a[0].eval(v));
                case "sqrt": return v -> Math.sqrt(a[0].eval(v));
                case "abs": return v -> Math.abs(a[0].eval(v));
                case "ln": case "log": return v -> Math.log(a[0].eval(v));
                case "log10": return v -> Math.log10(a[0].eval(v));
                case "exp": return v -> Math.exp(a[0].eval(v));
                case "pow": return v -> Math.pow(a[0].eval(v), a[1].eval(v));
                case "clamp": return v -> Math.max(a[1].eval(v), Math.min(a[2].eval(v), a[0].eval(v)));
                default: throw new IllegalArgumentException("Unknown function '" + n + "' in formula: " + s);
            }
        }
    }
}
