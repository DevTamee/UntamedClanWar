package com.untamed.clanwar;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

final class Heads {

    private final UntamedClanWar plugin;
    private final NamespacedKey key;
    private final Set<UUID> dropped = new HashSet<>();
    private final Map<String, ArrayDeque<Long>> repairs = new HashMap<>();
    private final Map<UUID, Long> lastUse = new HashMap<>();

    Heads(UntamedClanWar plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "warhead");
    }

    boolean isHead(ItemStack item) {
        if (item == null || item.getType() != Material.PLAYER_HEAD || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    private ItemStack create(UUID id, String name) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        Messages messages = plugin.messages();
        meta.displayName(messages.parse("heads.item-name", Placeholder.unparsed("player", name))
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(messages.parseList("heads.item-lore").stream()
                .map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    void drop(UUID id, String name, Location at) {
        if (!plugin.settings().headsEnabled || at == null || at.getWorld() == null) {
            return;
        }
        Item entity = at.getWorld().dropItem(at, create(id, name));
        entity.setUnlimitedLifetime(true);
        entity.setInvulnerable(true);
        dropped.add(entity.getUniqueId());
    }

    // repar head
    void tryRepair(Player player, Clan coreOwner) {
        PlayerInventory inventory = player.getInventory();
        ItemStack hand = inventory.getItemInMainHand();
        if (!isHead(hand)) {
            return;
        }
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        Clan own = plugin.clans().getClanOf(player.getUniqueId());
        if (own == null || own != coreOwner) {
            messages.send(player, "heads.not-yours");
            return;
        }
        if (!own.coreAlive()) {
            messages.send(player, "heads.core-dead");
            return;
        }
        if (own.coreHealth() >= own.coreMaxHealth()) {
            messages.send(player, "heads.full");
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastUse.get(player.getUniqueId());
        if (last != null && now - last < 400L) {
            return;
        }
        lastUse.put(player.getUniqueId(), now);
        int limit = settings.headMaxPerMinute;
        if (limit > 0) {
            ArrayDeque<Long> times = repairs.computeIfAbsent(own.id(), id -> new ArrayDeque<>());
            while (!times.isEmpty() && now - times.peekFirst() > 60_000L) {
                times.pollFirst();
            }
            if (times.size() >= limit) {
                long wait = (60_000L - (now - times.peekFirst()) + 999L) / 1000L;
                messages.send(player, "heads.limit", Placeholder.unparsed("seconds", String.valueOf(wait)));
                return;
            }
            times.addLast(now);
        }
        ItemStack rest = hand.clone();
        rest.setAmount(hand.getAmount() - 1);
        inventory.setItemInMainHand(rest.getAmount() <= 0 ? null : rest);
        plugin.cores().setHealth(own, own.coreHealth() + settings.headHeal);
        Point point = own.core();
        Location at = point != null ? point.toLocation() : null;
        if (at != null && at.getWorld() != null) {
            World world = at.getWorld();
            Location top = at.clone().add(0.5, 1.2, 0.5);
            world.spawnParticle(Particle.HEART, top, 8, 0.4, 0.3, 0.4, 0.0);
            world.playSound(top, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f);
        }
        for (Player member : Bukkit.getOnlinePlayers()) {
            if (plugin.clans().getClanOf(member.getUniqueId()) == own) {
                messages.send(member, "heads.repaired", Text.clan(own),
                        Placeholder.unparsed("player", player.getName()),
                        Placeholder.unparsed("hp", String.valueOf((int) Math.ceil(own.coreHealth()))),
                        Placeholder.unparsed("max", String.valueOf((int) Math.ceil(own.coreMaxHealth()))));
            }
        }
        plugin.hud().update();
    }

    // head remove
    void strip(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (isHead(contents[slot])) {
                inventory.setItem(slot, null);
            }
        }
        if (isHead(player.getItemOnCursor())) {
            player.setItemOnCursor(null);
        }
    }

    void clearAll() {
        for (UUID id : dropped) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
        }
        dropped.clear();
        repairs.clear();
        lastUse.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            strip(player);
        }
    }
}
