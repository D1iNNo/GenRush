package dev.slotmc.genrush.util;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Config-driven chest GUI. Every menu file section looks like:
 *
 *   title: "&#97CFF5Pickaxe"
 *   rows: 6
 *   background: false      # optional: opt out of the menu texture (config.yml menu-background, resource pack
 *                          # font slotmc:menu). Textured menus leave out blank glass panes and have a white title.
 *                          # Or the name of a special texture (enchanter_1 ...).
 *   labels:                # optional, textured menus: text on the first slot row (tabs)
 *     - { text: "COINS", x: 34, color: "#FFFFFF" }   # x = centre, px from the menu's left edge
 *   filler: { material: BLACK_STAINED_GLASS_PANE, name: " " }
 *   items:                 # any extra decoration / custom buttons
 *     border:
 *       slots: [0,1,2,3]
 *       material: GRAY_STAINED_GLASS_PANE
 *       stripe: LIGHT_GRAY_STAINED_GLASS_PANE   # optional: odd slots use this material (striped frames)
 *       name: " "
 *     discord:
 *       slot: 53
 *       material: PAPER
 *       name: "&9Discord"
 *       commands: ["[player] discord", "[console] say hi {player}", "[close]"]
 */
public class Menu implements InventoryHolder {
    private Inventory inv;
    /** The title without the texture glyphs, for players who can't see the pack (Bedrock). */
    private final Component plainTitle;
    private final Map<Integer, Consumer<InventoryClickEvent>> actions = new HashMap<>();
    private Runnable onClose;
    private Consumer<InventoryClickEvent> bottomClick;
    /** This menu draws the resource pack texture: blank glass panes are left out (see {@link #set}). */
    private final boolean textured;

    /** config.yml menu-background: menus are textured unless their section says background: false. */
    private static boolean texturedByDefault = false;

    public static void setTextured(boolean on) { texturedByDefault = on; }

    public Menu(ConfigurationSection sec, Map<String, String> ph) {
        int rows = Math.max(1, Math.min(6, sec == null ? 6 : sec.getInt("rows", 6)));
        String title = sec == null ? "Menu" : Text.replace(sec.getString("title", "Menu"), ph);
        // background: true / false, or the name of a special texture (TEXTURES)
        String texture = sec != null && sec.isString("background") ? sec.getString("background") : null;
        boolean bg = texture != null ? texturedByDefault : sec == null ? texturedByDefault : sec.getBoolean("background", texturedByDefault);
        this.textured = bg;
        char glyph = texture != null && TEXTURES.containsKey(texture) ? TEXTURES.get(texture) : (char) ('\uE000' + rows);
        List<Map<?, ?>> labels = sec == null ? List.of() : sec.getMapList("labels");
        this.plainTitle = Text.component(title);
        this.inv = Bukkit.createInventory(this, rows * 9, bg ? background(glyph, Text.component(title), labels) : Text.component(title));
        if (sec == null) return;
        if (!bg && sec.isConfigurationSection("filler")) {
            ItemStack f = Items.build(sec.getConfigurationSection("filler"), ph);
            for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, f);
        }
        ConfigurationSection items = sec.getConfigurationSection("items");
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection is = items.getConfigurationSection(key);
                if (is == null) continue;
                ItemStack item = Items.build(is, ph);
                ItemStack odd = is.contains("stripe") ? item.withType(Items.material(is.getString("stripe"), item.getType())) : item;
                List<String> cmds = is.getStringList("commands");
                for (int slot : slots(is)) {
                    set(slot, slot % 2 == 0 ? item : odd, cmds.isEmpty() ? null : e -> runCommands((Player) e.getWhoClicked(), cmds, ph));
                }
            }
        }
    }

    /** Resource pack font with the menu textures (tools/gui-textures): one glyph per chest height. */
    private static final Key MENU_FONT = Key.key("slotmc", "menu");
    /** The default font's letters 16 px lower, on a menu's first slot row (labels). */
    private static final Key TAB_FONT = Key.key("slotmc", "menu_tab");
    /** Special textures a menu can name with background: (the enchanter, with tab 1 / 2 / 3 pressed). */
    private static final Map<String, Character> TEXTURES = Map.of(
            "enchanter_1", '\uE011', "enchanter_2", '\uE012', "enchanter_3", '\uE013');

    /**
     * The title of a textured menu: the texture glyph, shifted 8 px left onto the chest's corner, then back to where
     * titles start and on to centre the title, then the title itself in white. Then the labels
     * ({text, x = centre in px from the menu's left edge, color}) on the first slot row.
     */
    private static Component background(char texture, Component title, List<Map<?, ?>> labels) {
        int titleWidth = textWidth(title, false), shift = Math.max(0, Math.round((176 - titleWidth) / 2f) - 8);
        var out = Component.text()
                .append(Component.text("\uF801" + texture + "\uF802" + spaces(shift)).font(MENU_FONT).color(NamedTextColor.WHITE))
                .append(white(title));   // siblings: the title keeps the normal font
        int cursor = 8 + shift + titleWidth;
        for (Map<?, ?> l : labels) {
            String text = String.valueOf(l.get("text"));
            Object x = l.get("x");
            if (text.equals("null") || !(x instanceof Number n)) continue;
            Component label = Text.component(text);
            int w = textWidth(label, false), start = Math.round(n.intValue() - w / 2f);
            TextColor color = l.get("color") == null ? null : TextColor.fromHexString(String.valueOf(l.get("color")));
            out.append(Component.text(spaces(start - cursor)).font(MENU_FONT))
               .append(label.font(TAB_FONT).colorIfAbsent(color == null ? NamedTextColor.WHITE : color));
            cursor = start + w;
        }
        return out.build();
    }

    /** The title without its colours, in white (the texture's title bar is blue); bold and the rest stay. */
    private static Component white(Component c) {
        List<Component> kids = new ArrayList<>();
        for (Component child : c.children()) kids.add(white(child));
        return c.color(null).children(kids).colorIfAbsent(NamedTextColor.WHITE);
    }

    /** A blank-named glass pane: filler or frame decoration, which the texture replaces. */
    private static boolean decoration(ItemStack item) {
        if (item == null || !item.getType().name().endsWith("GLASS_PANE")) return false;
        ItemMeta meta = item.getItemMeta();
        return meta == null || !meta.hasDisplayName() || PlainTextComponentSerializer.plainText().serialize(meta.displayName()).isBlank();
    }

    /** Space glyphs in slotmc:menu adding up to {@code px}: \uF811-\uF818 move -1..-128 px, \uF821-\uF828 +1..+128. */
    private static String spaces(int px) {
        StringBuilder sb = new StringBuilder();
        char base = px < 0 ? '\uF811' : '\uF821';
        int n = Math.abs(px);
        for (int bit = 7; bit >= 0; bit--) if ((n & (1 << bit)) != 0) sb.append((char) (base + bit));
        return sb.toString();
    }

    /** Width in px of text in the default font (a bold character is 1 px wider). */
    private static int textWidth(Component c, boolean bold) {
        TextDecoration.State st = c.decoration(TextDecoration.BOLD);
        boolean b = st == TextDecoration.State.NOT_SET ? bold : st == TextDecoration.State.TRUE;
        int w = 0;
        if (c instanceof TextComponent t) for (char ch : t.content().toCharArray()) w += advance(ch) + (b ? 1 : 0);
        for (Component child : c.children()) w += textWidth(child, b);
        return w;
    }

    private static int advance(char ch) {
        if ("i!.,:;|'".indexOf(ch) >= 0) return 2;
        if (ch == 'l' || ch == '`') return 3;
        if ("It[] ".indexOf(ch) >= 0) return 4;
        if ("fk<>\"(){}*".indexOf(ch) >= 0) return 5;
        if (ch == '@' || ch == '~') return 7;
        return 6;
    }

    public static List<Integer> slots(ConfigurationSection is) { return slots(is, "slots"); }

    /** Slot list under {@code key}: numbers and ranges like "10-16". Falls back to a single "slot". */
    public static List<Integer> slots(ConfigurationSection is, String key) {
        List<Integer> out = new ArrayList<>();
        if (is.isList(key)) {
            for (Object o : is.getList(key)) {
                String s = String.valueOf(o);
                if (s.contains("-")) {
                    String[] p = s.split("-");
                    try { for (int i = Integer.parseInt(p[0].trim()); i <= Integer.parseInt(p[1].trim()); i++) out.add(i); } catch (NumberFormatException ignored) {}
                } else {
                    try { out.add(Integer.parseInt(s.trim())); } catch (NumberFormatException ignored) {}
                }
            }
        } else if (is.contains("slot")) out.add(is.getInt("slot"));
        return out;
    }

    public static void runCommands(Player p, List<String> cmds, Map<String, String> ph) { runCommands(p, cmds, ph, false); }

    /** @param quiet skip the [message] lines (the player turned those messages off), still run the rest */
    public static void runCommands(Player p, List<String> cmds, Map<String, String> ph, boolean quiet) {
        for (String raw : cmds) {
            String c = Text.replace(raw, ph).replace("{player}", p.getName()).trim();
            c = Formula.calcTags(c, c.startsWith("[message]"));
            if (c.startsWith("[close]")) { p.closeInventory(); continue; }
            if (c.startsWith("[message]")) { if (!quiet) Text.send(p, c.substring(9).trim()); continue; }
            if (c.startsWith("[link]")) { link(p, c.substring(6).trim()); continue; }
            if (c.startsWith("[player]")) { p.performCommand(c.substring(8).trim()); continue; }
            if (c.startsWith("[console]")) c = c.substring(9).trim();
            if (c.startsWith("/")) c = c.substring(1);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c);
        }
    }

    /** "[link] url | text": sends the text, clickable to open the url (just the url if there is no text). */
    private static void link(Player p, String arg) {
        int bar = arg.indexOf('|');
        String url = (bar < 0 ? arg : arg.substring(0, bar)).trim();
        String text = bar < 0 ? url : arg.substring(bar + 1).trim();
        if (url.isEmpty()) return;
        p.sendMessage(Text.component(text)
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(url))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.component("&7Click to open &f" + url))));
    }

    /**
     * Runs a rewards section for reaching {@code n} (a rank, a rebirth...):
     * "specific.&lt;n&gt;" plus every "every.&lt;k&gt;" where n is a multiple of k.
     */
    public static void runRewards(Player p, ConfigurationSection rewards, int n, Map<String, String> ph) { runRewards(p, rewards, n, ph, false); }

    public static void runRewards(Player p, ConfigurationSection rewards, int n, Map<String, String> ph, boolean quiet) {
        if (rewards == null) return;
        List<String> specific = rewards.getStringList("specific." + n);
        if (!specific.isEmpty()) runCommands(p, specific, ph, quiet);
        ConfigurationSection every = rewards.getConfigurationSection("every");
        if (every != null) for (String k : every.getKeys(false)) {
            try {
                int step = Integer.parseInt(k);
                if (step > 0 && n % step == 0) runCommands(p, every.getStringList(k), ph, quiet);
            } catch (NumberFormatException ignored) { }
        }
    }

    public Menu set(int slot, ItemStack item, Consumer<InventoryClickEvent> action) {
        if (slot < 0 || slot >= inv.getSize()) return this;
        if (textured && decoration(item)) item = null;   // the texture is the frame
        inv.setItem(slot, item);
        if (action == null) actions.remove(slot); else actions.put(slot, action);
        return this;
    }

    public Menu onClose(Runnable r) { this.onClose = r; return this; }

    /** Handler for clicks in the player's own inventory while this menu is open. */
    public Menu onBottomClick(Consumer<InventoryClickEvent> c) { this.bottomClick = c; return this; }

    public void open(Player p) {
        // Bedrock can't draw the texture glyphs (they show as boxes): the same menu under its plain title
        if (textured && p.getUniqueId().getMostSignificantBits() == 0 && !inv.getViewers().contains(p)) {
            Inventory plain = Bukkit.createInventory(this, inv.getSize(), plainTitle);
            plain.setContents(inv.getContents());
            inv = plain;
        }
        p.openInventory(inv);
    }

    @Override
    public Inventory getInventory() { return inv; }

    public static class Listen implements Listener {
        @EventHandler(ignoreCancelled = false)
        public void onClick(InventoryClickEvent e) {
            if (!(e.getView().getTopInventory().getHolder() instanceof Menu menu)) return;
            e.setCancelled(true);
            if (e.getClickedInventory() == null) return;
            if (e.getClickedInventory() != e.getView().getTopInventory()) {
                if (menu.bottomClick != null) {
                    try { menu.bottomClick.accept(e); } catch (Exception ex) { ex.printStackTrace(); }
                }
                return;
            }
            Consumer<InventoryClickEvent> a = menu.actions.get(e.getRawSlot());
            if (a != null) {
                try { a.accept(e); } catch (Exception ex) { ex.printStackTrace(); }
            }
        }

        @EventHandler
        public void onDrag(InventoryDragEvent e) {
            if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
        }

        @EventHandler
        public void onClose(InventoryCloseEvent e) {
            if (e.getInventory().getHolder() instanceof Menu menu && menu.onClose != null) menu.onClose.run();
        }
    }
}
