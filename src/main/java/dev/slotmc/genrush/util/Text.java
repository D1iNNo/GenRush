package dev.slotmc.genrush.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Colour handling. Supports, everywhere in every config:
 *   &a &l ...              classic codes
 *   &#97CFF5  #97CFF5      hex (with or without the &)
 *   {#97CFF5}  <#97CFF5>   hex, alternative styles
 *   <gradient:#FF0000:#0000FF>text</gradient>   gradients (2+ stops)
 */
public final class Text {
    private Text() {}

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private static final Pattern GRADIENT = Pattern.compile("<gradient:([^>]+)>(.*?)</gradient>", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEX = Pattern.compile("(?:&#|\\{#|<#|(?<![&§A-Za-z0-9])#)([A-Fa-f0-9]{6})[}>]?");

    /** Converts every supported colour format into a § string. */
    public static String color(String s) {
        if (s == null || s.isEmpty()) return "";
        s = applySmallCaps(s);
        s = applyGradients(s);
        Matcher m = HEX.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(hexToLegacy(m.group(1))));
        m.appendTail(sb);
        s = sb.toString();
        char[] c = s.toCharArray();
        for (int i = 0; i < c.length - 1; i++) {
            if (c[i] == '&' && "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx".indexOf(c[i + 1]) > -1) {
                c[i] = '§';
                c[i + 1] = Character.toLowerCase(c[i + 1]);
            }
        }
        return new String(c);
    }

    public static List<String> color(List<String> list) {
        List<String> out = new ArrayList<>(list.size());
        for (String s : list) out.add(color(s));
        return out;
    }

    public static Component component(String s) {
        return LEGACY.deserialize(color(s));
    }

    /** For item names / lore: no default italics. */
    public static Component item(String s) {
        return LEGACY.deserialize(color(s)).decoration(TextDecoration.ITALIC, false);
    }

    public static String strip(String s) {
        return s == null ? "" : color(s).replaceAll("§[0-9a-fk-orx]", "");
    }

    public static String hexToLegacy(String hex) {
        StringBuilder b = new StringBuilder("§x");
        for (char ch : hex.toLowerCase().toCharArray()) b.append('§').append(ch);
        return b.toString();
    }

    private static final Pattern SMALL_CAPS = Pattern.compile("<sc>(.*?)(?:</sc>|$)", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    private static final String SC_FROM = "abcdefghijklmnopqrstuvwxyz";
    private static final String SC_TO = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

    /**
     * &lt;sc&gt;Text&lt;/sc&gt; becomes ꜱᴍᴀʟʟ ᴄᴀᴘꜱ (the closing tag is optional at the end of a line). Colour codes,
     * &lt;tags&gt;, {placeholders} and %placeholders% inside it are left alone.
     */
    public static String smallCaps(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean wordStart = true;    // at the start of a word (colour codes in between don't count)
        boolean coloured = false;    // a colour code right before this word
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean code = c == '&' || c == '§';
            int end = switch (c) {
                case '&', '§' -> i + 1 < s.length() && s.charAt(i + 1) == '#' ? i + 7 : i + 1;
                case '<' -> s.indexOf('>', i);
                case '{' -> s.indexOf('}', i);
                case '%' -> placeholderEnd(s, i);
                // a bare #RRGGBB (a {color} placeholder filled before colouring)
                case '#' -> i + 6 < s.length() && s.substring(i + 1, i + 7).matches("[0-9A-Fa-f]{6}") ? i + 6 : -1;
                // a /command stays readable. A coloured one (&f/cell create <name>&7) up to the next colour code,
                // with its arguments; a plain one up to the next space.
                case '/' -> wordStart ? commandEnd(s, i, coloured) : -1;
                default -> -1;
            };
            if (end > i) {
                end = Math.min(end, s.length() - 1);
                out.append(s, i, end + 1);
                i = end;
                if (code) coloured = true;
                else wordStart = coloured = false;
                continue;
            }
            wordStart = c == ' ' || c == '(';
            coloured = false;
            int k = SC_FROM.indexOf(Character.toLowerCase(c));
            out.append(k >= 0 ? SC_TO.charAt(k) : c);
        }
        return out.toString();
    }

    /** A %placeholder%: a closing % with only letters, digits and _ in between (not "45% ... 75%"). */
    private static int placeholderEnd(String s, int i) {
        int j = s.indexOf('%', i + 1);
        if (j <= i + 1) return -1;
        for (int k = i + 1; k < j; k++) {
            char c = s.charAt(k);
            if (!Character.isLetterOrDigit(c) && c != '_') return -1;
        }
        return j;
    }

    private static int commandEnd(String s, int i, boolean coloured) {
        int j = i + 1;
        while (j < s.length() && (coloured || s.charAt(j) != ' ') && s.charAt(j) != '&' && s.charAt(j) != '§' && s.charAt(j) != '<') j++;
        return j - 1;
    }

    private static String applySmallCaps(String s) {
        if (!s.toLowerCase().contains("<sc>")) return s;
        Matcher m = SMALL_CAPS.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement(smallCaps(m.group(1))));
        m.appendTail(sb);
        // a second <sc> inside one that runs to the end of the line is already converted: drop the tag
        return sb.toString().replaceAll("(?i)</?sc>", "");
    }

    private static String applyGradients(String s) {
        if (!s.toLowerCase().contains("<gradient:")) return s;
        Matcher m = GRADIENT.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String[] stops = m.group(1).split(":");
            int[][] rgb = new int[stops.length][];
            boolean ok = stops.length >= 2;
            for (int i = 0; i < stops.length && ok; i++) {
                String h = stops[i].replace("#", "").trim();
                if (!h.matches("[A-Fa-f0-9]{6}")) { ok = false; break; }
                int v = Integer.parseInt(h, 16);
                rgb[i] = new int[]{(v >> 16) & 255, (v >> 8) & 255, v & 255};
            }
            String body = m.group(2);
            if (!ok) { m.appendReplacement(sb, Matcher.quoteReplacement(body)); continue; }
            // keep format codes (&l etc) that appear in the body
            StringBuilder fmt = new StringBuilder();
            StringBuilder out = new StringBuilder();
            String plain = body.replaceAll("[&§][k-oK-O]", "");
            for (int i = 0; i + 1 < body.length(); i++) {
                char a = body.charAt(i), b = Character.toLowerCase(body.charAt(i + 1));
                if ((a == '&' || a == '§') && "klmno".indexOf(b) > -1) fmt.append('§').append(b);
            }
            int n = plain.length();
            for (int i = 0; i < n; i++) {
                double t = n <= 1 ? 0 : (double) i / (n - 1);
                double seg = t * (rgb.length - 1);
                int idx = Math.min((int) seg, rgb.length - 2);
                double lt = seg - idx;
                int r = (int) Math.round(rgb[idx][0] + (rgb[idx + 1][0] - rgb[idx][0]) * lt);
                int g = (int) Math.round(rgb[idx][1] + (rgb[idx + 1][1] - rgb[idx][1]) * lt);
                int bl = (int) Math.round(rgb[idx][2] + (rgb[idx + 1][2] - rgb[idx][2]) * lt);
                out.append(hexToLegacy(String.format("%02x%02x%02x", r, g, bl))).append(fmt).append(plain.charAt(i));
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(out.toString()));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String replace(String s, Map<String, String> ph) {
        if (s == null) return "";
        if (ph == null || ph.isEmpty()) return s;
        for (Map.Entry<String, String> e : ph.entrySet()) s = s.replace("{" + e.getKey() + "}", e.getValue());
        return s;
    }

    /** Width the &lt;center&gt; tag centres in: a line of 60 struck-through spaces, like the message dividers. */
    private static final int CENTER_PX = 240;

    /**
     * Lines starting with &lt;center&gt; get leading spaces so they sit in the middle of a {@link #CENTER_PX}
     * wide line (default Minecraft font widths, bold counted).
     */
    public static String center(String s) {
        if (s == null || !s.contains("<center>")) return s;
        String[] lines = s.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].startsWith("<center>")) continue;
            String line = lines[i].substring(8);
            int pad = Math.max(0, (CENTER_PX - width(color(line))) / 2 / 4);
            lines[i] = "&r" + " ".repeat(pad) + line;
        }
        return String.join("\n", lines);
    }

    /** Pixel width of a § string in the default font. */
    private static int width(String s) {
        int w = 0;
        boolean bold = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '§' && i + 1 < s.length()) {
                char code = Character.toLowerCase(s.charAt(++i));
                if (code == 'l') bold = true;
                else if (code == 'r' || "0123456789abcdefx".indexOf(code) >= 0) bold = false;
                continue;
            }
            w += charWidth(c) + (bold && c != ' ' ? 1 : 0);
        }
        return w;
    }

    private static int charWidth(char c) {
        return switch (c) {
            case 'i', '!', ',', '.', ':', ';', '|', '\'' -> 2;
            case 'l', '`' -> 3;
            case 'I', 't', '[', ']', ' ', '"', '(', ')', '*', '{', '}' -> 4;
            case 'f', 'k', '<', '>' -> 5;
            case '@', '~', '★', '✦' -> 7;
            default -> 6;
        };
    }

    public static List<String> replace(List<String> list, Map<String, String> ph) {
        List<String> out = new ArrayList<>();
        for (String s : list) {
            String r = replace(s, ph);
            // a placeholder may expand to several lines with \n
            for (String part : r.split("\n", -1)) out.add(part);
        }
        return out;
    }

    /**
     * A "done" confirmation of an admin give command (Gave..., now has...). Not sent to the console when config.yml
     * quiet-console is on: crates, votes and other plugins run those commands from the console for every reward.
     */
    public static void done(CommandSender to, String msg) {
        if (to instanceof org.bukkit.command.ConsoleCommandSender && dev.slotmc.genrush.GenRush.get().getConfig().getBoolean("quiet-console", true)) return;
        send(to, msg);
    }

    public static void send(CommandSender to, String msg) {
        if (msg == null || msg.isEmpty()) return;
        to.sendMessage(component(msg));
    }

    public static void actionBar(Player p, String msg) {
        if (msg == null || msg.isEmpty()) return;
        p.sendActionBar(component(msg));
    }

    public static String capitalize(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.replace('_', ' ').split(" ")) {
            if (w.isEmpty()) continue;
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase()).append(' ');
        }
        return b.toString().trim();
    }
}
