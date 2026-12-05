package dev.slotmc.genrush.zone;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerAcknowledgeBlockChanges;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import dev.slotmc.genrush.GenRush;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Packet side of the zones (same idea as SlotCore's MinePackets):
 *  - digging a spot is cancelled before the server sees it and handled by {@link Zones#dig} (instant break)
 *  - right clicks on spots are swallowed
 *  - server block updates for a spot are rewritten to what that player should see there
 *  - players hidden by a zone stay in the tab list (the player list removal from hidePlayer is dropped)
 */
public final class ZonePackets extends PacketListenerAbstract {
    private final GenRush plugin;

    public ZonePackets(GenRush plugin) {
        super(PacketListenerPriority.HIGH);
        this.plugin = plugin;
    }

    private static void ack(Player p, int sequence) {
        if (sequence <= 0) return;
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacketSilently(p, new WrapperPlayServerAcknowledgeBlockChanges(sequence));
        } catch (Exception ignored) { }
    }

    private static String world(Player p) {
        try { return p.getWorld().getName(); } catch (Exception e) { return null; }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            if (!(event.getPlayer() instanceof Player p)) return;
            String w = world(p);
            if (w == null) return;
            WrapperPlayClientPlayerDigging dig = new WrapperPlayClientPlayerDigging(event);
            DiggingAction a = dig.getAction();
            if (a != DiggingAction.START_DIGGING && a != DiggingAction.FINISHED_DIGGING && a != DiggingAction.CANCELLED_DIGGING) return;
            Vector3i pos = dig.getBlockPosition();
            Zone z = plugin.zones().zoneAt(p, w, pos.getX(), pos.getY(), pos.getZ());
            if (z == null) return;
            event.setCancelled(true);
            int seq = dig.getSequence();
            int index = z.index(pos.getX(), pos.getY(), pos.getZ());
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                if (a == DiggingAction.START_DIGGING) plugin.zones().dig(p, z, index);
                ack(p, seq);
                if (a != DiggingAction.START_DIGGING) plugin.zones().sendSpot(p, z, index);
            });
        } else if (event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            if (!(event.getPlayer() instanceof Player p)) return;
            String w = world(p);
            if (w == null) return;
            WrapperPlayClientPlayerBlockPlacement place = new WrapperPlayClientPlayerBlockPlacement(event);
            Vector3i pos = place.getBlockPosition();
            Zone z = plugin.zones().zoneAt(p, w, pos.getX(), pos.getY(), pos.getZ());
            if (z == null) return;
            int index = z.index(pos.getX(), pos.getY(), pos.getZ());
            if (plugin.zones().shown(z, plugin.zones().view(p, z), index) == z.brokenId) return;   // clicking through a broken spot
            event.setCancelled(true);
            int seq = place.getSequence();
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                ack(p, seq);
                plugin.zones().sendSpot(p, z, index);
            });
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.PLAYER_INFO_REMOVE) {
            // a zone hid these players (Paper's hidePlayer): they leave the world, not the tab list
            if (!(event.getPlayer() instanceof Player p)) return;
            WrapperPlayServerPlayerInfoRemove rm = new WrapperPlayServerPlayerInfoRemove(event);
            List<UUID> ids = new ArrayList<>(rm.getProfileIds());
            if (!ids.removeIf(id -> plugin.zones().keepInTab(p.getUniqueId(), id))) return;
            if (ids.isEmpty()) event.setCancelled(true);
            else { rm.setProfileIds(ids); event.markForReEncode(true); }
        } else if (event.getPacketType() == PacketType.Play.Server.BLOCK_CHANGE) {
            if (!(event.getPlayer() instanceof Player p)) return;
            String w = world(p);
            if (w == null) return;
            WrapperPlayServerBlockChange bc = new WrapperPlayServerBlockChange(event);
            Vector3i pos = bc.getBlockPosition();
            int fake = plugin.zones().fakeId(p, w, pos.getX(), pos.getY(), pos.getZ());
            if (fake >= 0 && bc.getBlockId() != fake) {
                bc.setBlockID(fake);
                event.markForReEncode(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.MULTI_BLOCK_CHANGE) {
            if (!(event.getPlayer() instanceof Player p)) return;
            String w = world(p);
            if (w == null) return;
            WrapperPlayServerMultiBlockChange mb = new WrapperPlayServerMultiBlockChange(event);
            boolean changed = false;
            for (WrapperPlayServerMultiBlockChange.EncodedBlock b : mb.getBlocks()) {
                int fake = plugin.zones().fakeId(p, w, b.getX(), b.getY(), b.getZ());
                if (fake >= 0 && b.getBlockId() != fake) { b.setBlockId(fake); changed = true; }
            }
            if (changed) { mb.setBlocks(mb.getBlocks()); event.markForReEncode(true); }
        }
    }
}
