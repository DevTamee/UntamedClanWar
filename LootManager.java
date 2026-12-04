package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

final class LootManager {

    private record LootEntry(Material material, int minAmount, int maxAmount, int weight, String name,
                             List<String> lore, List<String> enchants) {
    }

    private record LootTier(String id, String displayName, int openSeconds, int fallHeight, double fallSpeed,
                            int minRolls, int maxRolls, int despawnSeconds, List<LootEntry> entries) {
    }

    private static final class Drop {
        final LootTier tier;
        final String worldName;
        final int landingX;
        final int landingY;
        final int landingZ;
        double currentY;
        UUID blockDisplayId;
        UUID labelId;
        boolean landed;
        boolean open;
        int openRemaining;
        int despawnRemaining;
        long blockKey;

        Drop(LootTier tier, String worldName, int landingX, int landingY, int landingZ, double startY) {
            this.tier = tier;
            this.worldName = worldName;
            this.landingX = landingX;
            this.landingY = landingY;
            this.landingZ = landingZ;
            this.currentY = startY;
        }
    }

    private final UntamedClanWar plugin;
    private final Map<String, LootTier> tiers = new LinkedHashMap<>();
    private final List<Drop> drops = new ArrayList<>();
    private final Map<Long, Drop> dropByBlockKey = new HashMap<>();
    private BukkitTask task;
    private long tickCounter;

    LootManager(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    void load(YamlConfiguration loot) {
        tiers.clear();
        ConfigurationSection tierSection = Resources.section(loot, "tiers");
        if (tierSection == null) {
            return;
        }
        for (String id : tierSection.getKeys(false)) {
            ConfigurationSection section = tierSection.getConfigurationSection(id);
            if (section == null) {
                continue;
            }
            List<LootEntry> entries = new ArrayList<>();
            for (Map<?, ?> raw : section.getMapList("items")) {
                LootEntry entry = parseEntry(raw);
                if (entry != null) {
                    entries.add(entry);
                } else {
                    plugin.getLogger().warning("Bad loot item in tier " + id + ": " + raw);
                }
            }
            int minRolls = Math.max(1, section.getInt("rolls.min", 3));
            int maxRolls = Math.max(minRolls, section.getInt("rolls.max", 6));
            tiers.put(id.toLowerCase(Locale.ROOT), new LootTier(
                    id.toLowerCase(Locale.ROOT),
                    section.getString("display-name", id),
                    Math.max(0, section.getInt("open-seconds", 20)),
                    Math.max(5, section.getInt("fall-height", 80)),
                    Math.max(0.5, section.getDouble("fall-speed", 4.0)),
                    minRolls, maxRolls,
                    Math.max(0, section.getInt("despawn-seconds", 120)),
                    entries));
        }
    }

    List<String> tierIds() {
        return new ArrayList<>(tiers.keySet());
    }

    private LootEntry parseEntry(Map<?, ?> raw) {
        Object materialValue = raw.get("material");
        if (materialValue == null) {
            return null;
        }
        Material material = Material.matchMaterial(String.valueOf(materialValue));
        if (material == null || material.isAir()) {
            return null;
        }
        int minAmount = 1;
        int maxAmount = 1;
        Object amountValue = raw.get("amount");
        if (amountValue != null) {
            String amountText = String.valueOf(amountValue);
            if (amountText.contains("-")) {
                String[] parts = amountText.split("-");
                minAmount = parseInt(parts[0], 1);
                maxAmount = parts.length > 1 ? parseInt(parts[1], minAmount) : minAmount;
            } else {
                minAmount = parseInt(amountText, 1);
                maxAmount = minAmount;
            }
        }
        maxAmount = Math.max(minAmount, maxAmount);
        int weight = raw.get("weight") != null ? Math.max(1, parseInt(String.valueOf(raw.get("weight")), 1)) : 1;
        String name = raw.get("name") != null ? String.valueOf(raw.get("name")) : null;
        return new LootEntry(material, Math.max(1, minAmount), Math.max(1, maxAmount), weight, name,
                stringList(raw.get("lore")), stringList(raw.get("enchants")));
    }

    private static List<String> stringList(Object value) {
        List<String> result = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object element : list) {
                result.add(String.valueOf(element));
            }
        }
        return result;
    }

    private static int parseInt(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    // spawning

    void startTask() {
        if (task == null) {
            task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        }
    }

    void shutdown() {
        clearAll();
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void clearAll() {
        for (Drop drop : new ArrayList<>(drops)) {
            removeDrop(drop, true);
        }
        drops.clear();
        dropByBlockKey.clear();
    }

    void spawnDrop(CommandSender sender, String tierId, String pointArgument) {
        Messages messages = plugin.messages();
        LootTier tier = tiers.get(tierId.toLowerCase(Locale.ROOT));
        if (tier == null) {
            messages.send(sender, "loot.unknown-tier", Placeholder.unparsed("tier", tierId));
            return;
        }
        Location target = null;
        if ("here".equalsIgnoreCase(pointArgument) && sender instanceof Player player) {
            target = player.getLocation();
        } else if (pointArgument != null && !"here".equalsIgnoreCase(pointArgument)) {
            Point point = plugin.clans().dropPoint(pointArgument);
            if (point == null) {
                messages.send(sender, "loot.unknown-point", Placeholder.unparsed("point", pointArgument));
                return;
            }
            target = point.toLocation();
        } else {
            List<Point> points = new ArrayList<>(plugin.clans().dropPoints().values());
            Point chosen = !points.isEmpty()
                    ? points.get(ThreadLocalRandom.current().nextInt(points.size()))
                    : plugin.clans().center();
            target = chosen != null ? chosen.toLocation() : null;
        }
        if (target == null || target.getWorld() == null) {
            messages.send(sender, "loot.no-location");
            return;
        }
        launch(tier, target);
    }

    private void launch(LootTier tier, Location target) {
        World world = target.getWorld();
        if (world == null) {
            return;
        }
        Settings settings = plugin.settings();
        int landingX = target.getBlockX();
        int landingZ = target.getBlockZ();
        int landingY = world.getHighestBlockYAt(landingX, landingZ) + 1;
        double startY = Math.min(landingY + tier.fallHeight(), world.getMaxHeight() - 3);
        Drop drop = new Drop(tier, world.getName(), landingX, landingY, landingZ, startY);
        Material blockMaterial = settings.lootBlockMaterial;
        BlockDisplay blockDisplay = world.spawn(new Location(world, landingX, startY, landingZ), BlockDisplay.class, display -> {
            display.setBlock(blockMaterial.createBlockData());
            display.setPersistent(false);
            display.setGlowing(true);
            display.setViewRange(4.0f);
        });
        drop.blockDisplayId = blockDisplay.getUniqueId();
        TextDisplay label = world.spawn(labelLocation(world, drop, startY), TextDisplay.class, display -> {
            display.setPersistent(false);
            display.setBillboard(Display.Billboard.CENTER);
            display.setViewRange(4.0f);
            display.text(labelText(drop));
        });
        drop.labelId = label.getUniqueId();
        drops.add(drop);

        int fallSeconds = (int) Math.ceil((startY - landingY) / tier.fallSpeed());
        plugin.messages().broadcast("loot.announce",
                Placeholder.component("tier", Text.MINI.deserialize(tier.displayName())),
                Placeholder.unparsed("x", String.valueOf(landingX)),
                Placeholder.unparsed("y", String.valueOf(landingY)),
                Placeholder.unparsed("z", String.valueOf(landingZ)),
                Placeholder.unparsed("fall", String.valueOf(fallSeconds)),
                Placeholder.unparsed("open", String.valueOf(tier.openSeconds())));
        Text.play(Bukkit.getServer(), settings.sound("loot-drop"));
        plugin.cutscenes().play("loot-drop",
                new CutsceneContext(null, new Point(world.getName(), landingX, landingY, landingZ, 0f, 0f), null), null);
    }

    private Location labelLocation(World world, Drop drop, double y) {
        return new Location(world, drop.landingX + 0.5, y + plugin.settings().lootLabelOffset, drop.landingZ + 0.5);
    }

    private Component labelText(Drop drop) {
        Messages messages = plugin.messages();
        Component tierName = Text.MINI.deserialize(drop.tier.displayName());
        if (!drop.landed) {
            int seconds = (int) Math.ceil(Math.max(0.0, drop.currentY - drop.landingY) / drop.tier.fallSpeed());
            return messages.parse("loot.label-falling", Placeholder.component("tier", tierName),
                    Placeholder.unparsed("seconds", String.valueOf(seconds)));
        }
        if (!drop.open) {
            return messages.parse("loot.label-locked", Placeholder.component("tier", tierName),
                    Placeholder.unparsed("seconds", String.valueOf(drop.openRemaining)));
        }
        return messages.parse("loot.label-open", Placeholder.component("tier", tierName));
    }

    // tick

    private void tick() {
        if (drops.isEmpty()) {
            return;
        }
        tickCounter++;
        boolean secondBoundary = tickCounter % 20 == 0;
        Settings settings = plugin.settings();
        Iterator<Drop> iterator = drops.iterator();
        while (iterator.hasNext()) {
            Drop drop = iterator.next();
            World world = Bukkit.getWorld(drop.worldName);
            if (world == null) {
                removeDrop(drop, false);
                iterator.remove();
                continue;
            }
            if (!drop.landed) {
                drop.currentY -= drop.tier.fallSpeed() / 20.0;
                if (drop.currentY <= drop.landingY) {
                    land(world, drop);
                } else {
                    moveDisplays(world, drop);
                }
            }
            if (settings.lootSmokeEnabled && !drop.open && tickCounter % settings.lootSmokeIntervalTicks == 0) {
                smoke(world, drop);
            }
            if (secondBoundary && !secondTick(world, drop)) {
                iterator.remove();
            }
        }
    }

    private void moveDisplays(World world, Drop drop) {
        Entity blockDisplay = drop.blockDisplayId != null ? Bukkit.getEntity(drop.blockDisplayId) : null;
        if (blockDisplay != null) {
            blockDisplay.teleport(new Location(world, drop.landingX, drop.currentY, drop.landingZ));
        }
        Entity label = drop.labelId != null ? Bukkit.getEntity(drop.labelId) : null;
        if (label != null) {
            label.teleport(labelLocation(world, drop, drop.currentY));
        }
    }

    private void land(World world, Drop drop) {
        drop.landed = true;
        drop.currentY = drop.landingY;
        Entity blockDisplay = drop.blockDisplayId != null ? Bukkit.getEntity(drop.blockDisplayId) : null;
        if (blockDisplay != null) {
            blockDisplay.remove();
        }
        drop.blockDisplayId = null;
        Block block = world.getBlockAt(drop.landingX, drop.landingY, drop.landingZ);
        block.setType(plugin.settings().lootBlockMaterial);
        fillContainer(block, drop.tier);
        drop.blockKey = block.getBlockKey();
        dropByBlockKey.put(drop.blockKey, drop);
        drop.openRemaining = drop.tier.openSeconds();
        Entity label = drop.labelId != null ? Bukkit.getEntity(drop.labelId) : null;
        if (label instanceof TextDisplay display) {
            display.teleport(labelLocation(world, drop, drop.landingY));
            display.text(labelText(drop));
        }
        if (drop.openRemaining <= 0) {
            drop.open = true;
            drop.despawnRemaining = drop.tier.despawnSeconds();
        }
        Text.playAt(world, drop.landingX + 0.5, drop.landingY, drop.landingZ + 0.5, plugin.settings().sound("loot-landed"));
        plugin.messages().broadcast("loot.landed",
                Placeholder.component("tier", Text.MINI.deserialize(drop.tier.displayName())),
                Placeholder.unparsed("x", String.valueOf(drop.landingX)),
                Placeholder.unparsed("y", String.valueOf(drop.landingY)),
                Placeholder.unparsed("z", String.valueOf(drop.landingZ)),
                Placeholder.unparsed("open", String.valueOf(drop.tier.openSeconds())));
    }

    private boolean secondTick(World world, Drop drop) {
        Entity label = drop.labelId != null ? Bukkit.getEntity(drop.labelId) : null;
        if (!drop.landed) {
            if (label instanceof TextDisplay display) {
                display.text(labelText(drop));
            }
            return true;
        }
        if (!drop.open) {
            drop.openRemaining--;
            if (drop.openRemaining <= 0) {
                drop.open = true;
                drop.despawnRemaining = drop.tier.despawnSeconds();
                plugin.messages().broadcast("loot.opened",
                        Placeholder.component("tier", Text.MINI.deserialize(drop.tier.displayName())),
                        Placeholder.unparsed("x", String.valueOf(drop.landingX)),
                        Placeholder.unparsed("y", String.valueOf(drop.landingY)),
                        Placeholder.unparsed("z", String.valueOf(drop.landingZ)));
                Text.playAt(world, drop.landingX + 0.5, drop.landingY, drop.landingZ + 0.5, plugin.settings().sound("loot-opened"));
            }
            if (label instanceof TextDisplay display) {
                display.text(labelText(drop));
            }
            return true;
        }
        if (drop.tier.despawnSeconds() > 0) {
            drop.despawnRemaining--;
            if (drop.despawnRemaining <= 0) {
                removeDrop(drop, true);
                return false;
            }
        }
        return true;
    }

    private void smoke(World world, Drop drop) {
        Settings settings = plugin.settings();
        double baseX = drop.landingX + 0.5;
        double baseZ = drop.landingZ + 0.5;
        for (Player player : world.getPlayers()) {
            for (int step = 0; step <= settings.lootSmokeHeight; step += 2) {
                player.spawnParticle(settings.lootSmokeParticle, baseX, drop.landingY + step, baseZ,
                        settings.lootSmokeCount, 0.2, 0.5, 0.2, 0.01);
            }
        }
    }

    private void removeDrop(Drop drop, boolean clearBlock) {
        if (drop.blockDisplayId != null) {
            Entity entity = Bukkit.getEntity(drop.blockDisplayId);
            if (entity != null) {
                entity.remove();
            }
        }
        if (drop.labelId != null) {
            Entity entity = Bukkit.getEntity(drop.labelId);
            if (entity != null) {
                entity.remove();
            }
        }
        if (drop.landed) {
            dropByBlockKey.remove(drop.blockKey);
            if (clearBlock) {
                World world = Bukkit.getWorld(drop.worldName);
                if (world != null) {
                    Block block = world.getBlockAt(drop.landingX, drop.landingY, drop.landingZ);
                    if (block.getType() == plugin.settings().lootBlockMaterial) {
                        if (block.getState() instanceof Container container) {
                            container.getInventory().clear();
                        }
                        block.setType(Material.AIR);
                    }
                }
            }
        }
    }

    // block queries

    boolean isDropBlock(Block block) {
        if (dropByBlockKey.isEmpty()) {
            return false;
        }
        Drop drop = dropByBlockKey.get(block.getBlockKey());
        return drop != null && drop.worldName.equals(block.getWorld().getName());
    }

    boolean isLocked(Block block) {
        Drop drop = dropByBlockKey.get(block.getBlockKey());
        return drop != null && !drop.open && drop.worldName.equals(block.getWorld().getName());
    }

    void sendLocked(Player player, Block block) {
        Drop drop = dropByBlockKey.get(block.getBlockKey());
        if (drop == null) {
            return;
        }
        plugin.messages().actionBar(player, "loot.locked", Placeholder.unparsed("seconds", String.valueOf(drop.openRemaining)));
    }

    // loot rolling

    private void fillContainer(Block block, LootTier tier) {
        if (!(block.getState() instanceof Container container)) {
            return;
        }
        Inventory inventory = container.getInventory();
        if (tier.entries().isEmpty()) {
            return;
        }
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            slots.add(slot);
        }
        Collections.shuffle(slots, ThreadLocalRandom.current());
        int rolls = tier.minRolls() >= tier.maxRolls()
                ? tier.minRolls()
                : ThreadLocalRandom.current().nextInt(tier.minRolls(), tier.maxRolls() + 1);
        int totalWeight = 0;
        for (LootEntry entry : tier.entries()) {
            totalWeight += entry.weight();
        }
        for (int roll = 0; roll < rolls && roll < slots.size(); roll++) {
            LootEntry picked = pick(tier.entries(), totalWeight);
            if (picked != null) {
                inventory.setItem(slots.get(roll), buildItem(picked));
            }
        }
    }

    private LootEntry pick(List<LootEntry> entries, int totalWeight) {
        int target = ThreadLocalRandom.current().nextInt(Math.max(1, totalWeight));
        int running = 0;
        for (LootEntry entry : entries) {
            running += entry.weight();
            if (target < running) {
                return entry;
            }
        }
        return entries.isEmpty() ? null : entries.get(entries.size() - 1);
    }

    private ItemStack buildItem(LootEntry entry) {
        int amount = entry.minAmount() >= entry.maxAmount()
                ? entry.minAmount()
                : ThreadLocalRandom.current().nextInt(entry.minAmount(), entry.maxAmount() + 1);
        ItemStack stack = new ItemStack(entry.material(), Math.min(amount, entry.material().getMaxStackSize()));
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (entry.name() != null) {
                meta.displayName(Text.MINI.deserialize(entry.name()).decoration(TextDecoration.ITALIC, false));
            }
            if (!entry.lore().isEmpty()) {
                List<Component> lore = new ArrayList<>();
                for (String line : entry.lore()) {
                    lore.add(Text.MINI.deserialize(line).decoration(TextDecoration.ITALIC, false));
                }
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        for (String enchantText : entry.enchants()) {
            String[] parts = enchantText.split(":");
            NamespacedKey key = NamespacedKey.minecraft(parts[0].trim().toLowerCase(Locale.ROOT));
            Enchantment enchantment = Registry.ENCHANTMENT.get(key);
            if (enchantment != null) {
                stack.addUnsafeEnchantment(enchantment, parts.length > 1 ? parseInt(parts[1], 1) : 1);
            }
        }
        return stack;
    }
}
