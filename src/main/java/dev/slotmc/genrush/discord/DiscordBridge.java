package dev.slotmc.genrush.discord;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.slotmc.genrush.GenRush;
import dev.slotmc.genrush.util.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Link to the GensRush Discord bot (a separate Node bot, see the gensrush-bot repo) over a WebSocket.
 * The plugin connects to the bot with the shared key from config.yml discord, and keeps reconnecting.
 * Sends: server status, chat, join / quit, /link codes and each online player's rank. Receives: Discord chat
 * from #game-chat and link results.
 */
public final class DiscordBridge implements Listener, WebSocket.Listener {
    private static final String NAME = "\u0000N", MESSAGE = "\u0000M";
    private static final char[] CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();

    private final GenRush plugin;
    private final Gson gson = new Gson();
    private final SecureRandom random = new SecureRandom();
    private final AtomicBoolean reconnecting = new AtomicBoolean();
    private final StringBuilder incoming = new StringBuilder();
    private volatile WebSocket ws;
    private volatile boolean stopped;
    private CompletableFuture<?> sending = CompletableFuture.completedFuture(null);
    private BukkitTask statusTask, rankTask;

    public DiscordBridge(GenRush plugin) { this.plugin = plugin; }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("discord");
        return c != null ? c : plugin.getConfig().createSection("discord");
    }

    public boolean enabled() { return cfg().getBoolean("enabled") && !cfg().getString("key", "").isBlank(); }

    public boolean connected() { return ws != null; }

    public void start() {
        stopped = false;
        if (!enabled()) return;
        connect();
        statusTask = Bukkit.getScheduler().runTaskTimer(plugin, this::sendStatus, 20 * 30, 20 * 30);
        // ranks can change any time (store purchases), so resend them every few minutes
        rankTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::sendRank), 20 * 300, 20 * 300);
    }

    public void stop() {
        stopped = true;
        if (statusTask != null) statusTask.cancel();
        if (rankTask != null) rankTask.cancel();
        WebSocket w = ws;
        ws = null;
        if (w != null) {
            try { w.sendClose(WebSocket.NORMAL_CLOSURE, "server stopping").get(2, java.util.concurrent.TimeUnit.SECONDS); }
            catch (Exception ignored) { w.abort(); }
        }
    }

    /** config reload: reconnect with the new settings. */
    public void restart() {
        stop();
        start();
    }

    private void connect() {
        if (stopped) return;
        String url = cfg().getString("url", "ws://172.18.0.1:25578");
        HttpClient.newHttpClient().newWebSocketBuilder()
                .header("Authorization", "Bearer " + cfg().getString("key", ""))
                .connectTimeout(Duration.ofSeconds(10))
                .buildAsync(URI.create(url), this)
                .whenComplete((w, ex) -> {
                    if (ex != null) {
                        retry();
                        return;
                    }
                    if (stopped) { w.abort(); return; }
                    ws = w;
                    plugin.getLogger().info("Discord bot connected.");
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        sendStatus();
                        Bukkit.getOnlinePlayers().forEach(this::sendRank);
                    });
                });
    }

    private void retry() {
        if (stopped || !reconnecting.compareAndSet(false, true)) return;
        Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            reconnecting.set(false);
            connect();
        }, 20L * cfg().getInt("reconnect-seconds", 15));
    }

    private synchronized void send(Map<String, Object> m) {
        WebSocket w = ws;
        if (w == null) return;
        String json = gson.toJson(m);
        // a WebSocket only takes one message at a time: queue each send behind the last one
        sending = sending.handle((r, e) -> null).thenCompose(x -> w.sendText(json, true));
    }

    private static Map<String, Object> msg(String type, Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /* ---------- WebSocket.Listener ---------- */

    @Override
    public void onOpen(WebSocket w) { w.request(1); }

    @Override
    public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
        incoming.append(data);
        if (last) {
            String text = incoming.toString();
            incoming.setLength(0);
            Bukkit.getScheduler().runTask(plugin, () -> handle(text));
        }
        w.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
        lost(w);
        return null;
    }

    @Override
    public void onError(WebSocket w, Throwable error) { lost(w); }

    private void lost(WebSocket w) {
        // an old connection closing (after a reload, or one the bot replaced) must not start another connection,
        // or the two keep replacing each other
        if (ws != w) return;
        ws = null;
        if (stopped) return;
        plugin.getLogger().warning("Discord bot disconnected, reconnecting...");
        retry();
    }

    /* ---------- from the bot ---------- */

    private void handle(String text) {
        JsonObject m;
        try { m = JsonParser.parseString(text).getAsJsonObject(); } catch (Exception e) { return; }
        String type = m.has("type") ? m.get("type").getAsString() : "";
        switch (type) {
            case "chat" -> {
                if (!cfg().getBoolean("discord-to-game", true)) return;
                String name = str(m, "name"), message = str(m, "message"), linked = str(m, "linked");
                String format = cfg().getString("discord-format", "&#5865F2&lDISCORD &8» &f{name}&7: &f{message}");
                Component c = Text.component(format.replace("{name}", NAME).replace("{message}", MESSAGE))
                        .replaceText(TextReplacementConfig.builder().matchLiteral(NAME)
                                .replacement(Component.text(linked.isEmpty() ? name : linked)).build())
                        .replaceText(TextReplacementConfig.builder().matchLiteral(MESSAGE).replacement(Component.text(message)).build());
                Bukkit.getOnlinePlayers().forEach(p -> p.sendMessage(c));
                Bukkit.getConsoleSender().sendMessage(c);
            }
            case "linked" -> {
                Player p = player(m);
                if (p != null) {
                    plugin.msg(p, "discord-linked", Map.of("discord", str(m, "discord")));
                    sendRank(p);
                }
            }
            case "unlinked" -> {
                Player p = player(m);
                if (p != null) plugin.msg(p, "discord-unlinked");
            }
            default -> { }
        }
    }

    private static String str(JsonObject m, String k) {
        return m.has(k) && !m.get(k).isJsonNull() ? m.get(k).getAsString() : "";
    }

    private static Player player(JsonObject m) {
        try { return Bukkit.getPlayer(UUID.fromString(str(m, "uuid"))); } catch (Exception e) { return null; }
    }

    /* ---------- to the bot ---------- */

    private void sendStatus() {
        List<String> names = Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        send(msg("status", "online", names.size(), "max", Bukkit.getMaxPlayers(), "players", names));
    }

    private void sendRank(Player p) {
        send(msg("rank", "uuid", p.getUniqueId().toString(), "name", p.getName(), "rank", plugin.chat().group(p)));
    }

    /** /link: a code to type into /link in Discord. */
    public void link(Player p) {
        if (!connected()) {
            plugin.msg(p, "discord-offline");
            return;
        }
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < 6; i++) code.append(CODE_CHARS[random.nextInt(CODE_CHARS.length)]);
        send(msg("code", "code", code.toString(), "uuid", p.getUniqueId().toString(), "name", p.getName()));
        plugin.msg(p, "discord-code", Map.of("code", code.toString(), "invite", cfg().getString("invite", "")));
    }

    /** /unlink in game. */
    public void unlink(Player p) {
        if (!connected()) {
            plugin.msg(p, "discord-offline");
            return;
        }
        send(msg("unlink", "uuid", p.getUniqueId().toString()));
        plugin.msg(p, "discord-unlinked");
    }

    /** Sends a line to #game-chat (for other systems, e.g. big milestones). */
    public void broadcast(String message) {
        send(msg("broadcast", "message", Text.strip(Text.color(message))));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        if (!cfg().getBoolean("game-to-discord", true) || ws == null) return;
        Player p = e.getPlayer();
        String group = plugin.chat().group(p);
        send(msg("chat", "uuid", p.getUniqueId().toString(), "name", p.getName(),
                "rank", group.equals("default") ? null : Text.capitalize(group),
                "message", PlainTextComponentSerializer.plainText().serialize(e.message())));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (cfg().getBoolean("join-quit", true))
            send(msg("join", "uuid", p.getUniqueId().toString(), "name", p.getName(), "first", !p.hasPlayedBefore()));
        sendRank(p);
        Bukkit.getScheduler().runTask(plugin, this::sendStatus);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (cfg().getBoolean("join-quit", true))
            send(msg("quit", "uuid", p.getUniqueId().toString(), "name", p.getName()));
        Bukkit.getScheduler().runTask(plugin, this::sendStatus);
    }
}
