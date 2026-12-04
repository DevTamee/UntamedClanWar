package com.untamed.clanwar;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

// respawn
final class Beacons {

    private final UntamedClanWar plugin;
    private final NamespacedKey key;
    private final Map<String, Location> placed = new HashMap<>();
    private final Map<String, Long> cooldownUntil = new HashMap<>();

    Beacons(UntamedClanWar plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "respawnbeacon");
    }

    boolean isBeaconItem(ItemStack item) {
        if (item == null || item.getType() != Material.BEACON || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    private ItemStack create(Clan clan) {
        ItemStack item = new ItemStack(Material.BEACON);
        ItemMeta meta = item.getItemMeta();
        Messages messages = plugin.messages();
        meta.displayName(messages.parse("beacon.item-name", Text.clan(clan)).decoration(TextDecoration.ITALIC, false));
        meta.lore(messages.parseList("beacon.item-lore").stream()
                .map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private boolean holdsBeaconItem(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (isBeaconItem(item)) {
                return true;
            }
        }
        return false;
    }

    // beacon
    void give(Player player) {
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        GameManager game = plugin.game();
        if (!settings.beaconEnabled) {
            messages.send(player, "error.no-permission");
            return;
        }
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            messages.send(player, "invite.no-clan");
            return;
        }
        if (!game.isRunning()) {
            messages.send(player, "beacon.running-only");
            return;
        }
        if (!player.getUniqueId().equals(clan.king())) {
            messages.send(player, "beacon.not-king");
            return;
        }
        if (placed.containsKey(clan.id()) || holdsBeaconItem(player)) {
            messages.send(player, "beacon.have");
            return;
        }
        long wait = cooldownUntil.getOrDefault(clan.id(), 0L) - System.currentTimeMillis();
        if (wait > 0) {
            messages.send(player, "beacon.cooldown", Placeholder.unparsed("seconds", String.valueOf((wait + 999L) / 1000L)));
            return;
        }
        PlayerInventory inventory = player.getInventory();
        Map<Integer, ItemStack> leftovers = inventory.addItem(create(clan));
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
        messages.send(player, "beacon.given");
    }

    void handlePlace(BlockPlaceEvent event) {
        if (!isBeaconItem(event.getItemInHand())) {
            return;
        }
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null || !plugin.game().isRunning() || placed.containsKey(clan.id())) {
            event.setCancelled(true);
            return;
        }
        Location spot = event.getBlockPlaced().getLocation();
        double min = settings.beaconMinEnemyCoreDistance;
        for (Clan other : plugin.clans().all()) {
            if (other == clan || other.core() == null) {
                continue;
            }
            Location core = other.core().toLocation();
            if (core != null && core.getWorld() == spot.getWorld() && core.distance(spot) < min) {
                event.setCancelled(true);
                messages.send(player, "beacon.too-close", Placeholder.unparsed("dist", String.valueOf((int) min)));
                return;
            }
        }
        placed.put(clan.id(), spot);
        for (Player member : Bukkit.getOnlinePlayers()) {
            if (plugin.clans().getClanOf(member.getUniqueId()) == clan) {
                messages.send(member, "beacon.placed", Placeholder.unparsed("player", player.getName()),
                        Placeholder.unparsed("x", String.valueOf(spot.getBlockX())),
                        Placeholder.unparsed("y", String.valueOf(spot.getBlockY())),
                        Placeholder.unparsed("z", String.valueOf(spot.getBlockZ())));
            }
        }
    }

    boolean handleBreak(BlockBreakEvent event) {
        Clan owner = ownerOf(event.getBlock());
        if (owner == null) {
            return false;
        }
        event.setDropItems(false);
        event.setExpToDrop(0);
        Player breaker = event.getPlayer();
        Clan breakerClan = plugin.clans().getClanOf(breaker.getUniqueId());
        lose(owner, breakerClan == owner ? "beacon.removed" : "beacon.destroyed");
        return true;
    }

    private void lose(Clan clan, String messageKey) {
        placed.remove(clan.id());
        cooldownUntil.put(clan.id(), System.currentTimeMillis() + plugin.settings().beaconCooldownSeconds * 1000L);
        for (Player member : Bukkit.getOnlinePlayers()) {
            if (plugin.clans().getClanOf(member.getUniqueId()) == clan) {
                plugin.messages().send(member, messageKey);
            }
        }
    }

    private Clan ownerOf(Block block) {
        for (Map.Entry<String, Location> entry : placed.entrySet()) {
            Location at = entry.getValue();
            if (at.getWorld() == block.getWorld() && at.getBlockX() == block.getX()
                    && at.getBlockY() == block.getY() && at.getBlockZ() == block.getZ()) {
                return plugin.clans().getClan(entry.getKey());
            }
        }
        return null;
    }

    boolean isBeaconBlock(Block block) {
        return !placed.isEmpty() && block.getType() == Material.BEACON && ownerOf(block) != null;
    }

    void protect(List<Block> blocks) {
        if (!placed.isEmpty()) {
            blocks.removeIf(this::isBeaconBlock);
        }
    }

    // clan respawn
    Location respawnFor(Clan clan) {
        Location at = placed.get(clan.id());
        if (at == null || at.getWorld() == null) {
            return null;
        }
        if (at.getBlock().getType() != Material.BEACON) {
            lose(clan, "beacon.destroyed");
            return null;
        }
        return at.clone().add(0.5, 1.0, 0.5);
    }

    void strip(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (isBeaconItem(contents[slot])) {
                inventory.setItem(slot, null);
            }
        }
    }

    void clearAll() {
        for (Location at : placed.values()) {
            if (at.getWorld() != null && at.getBlock().getType() == Material.BEACON) {
                at.getBlock().setType(Material.AIR);
            }
        }
        placed.clear();
        cooldownUntil.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            strip(player);
        }
    }
}
