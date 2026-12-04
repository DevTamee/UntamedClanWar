package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

// core block/display
final class CoreManager {

    private final UntamedClanWar plugin;
    private final Map<Long, Clan> coreByBlockKey = new HashMap<>();
    private final Map<String, UUID> displayByClan = new HashMap<>();
    private final Map<String, UUID> modelByClan = new HashMap<>();
    private final Map<String, BlockData> originalBlocks = new HashMap<>();
    private final List<int[]> chunkTickets = new ArrayList<>();
    private String worldName;

    CoreManager(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    void spawnAll(Collection<Clan> clans) {
        removeAll();
        Settings settings = plugin.settings();
        for (Clan clan : clans) {
            Point point = clan.core();
            if (point == null) {
                continue;
            }
            World world = Bukkit.getWorld(point.worldName());
            if (world == null) {
                continue;
            }
            Block block = world.getBlockAt(point.blockX(), point.blockY(), point.blockZ());
            worldName = world.getName();
            originalBlocks.put(clan.id(), block.getBlockData());
            block.setType(settings.coreModelEnabled ? settings.coreModelBlockMaterial : settings.coreMaterial, false);
            coreByBlockKey.put(block.getBlockKey(), clan);
            int chunkX = block.getX() >> 4;
            int chunkZ = block.getZ() >> 4;
            world.addPluginChunkTicket(chunkX, chunkZ, plugin);
            chunkTickets.add(new int[] {chunkX, chunkZ});
            spawnDisplay(clan, block.getLocation());
            if (settings.coreModelEnabled) {
                spawnModel(clan, block.getLocation());
            }
        }
    }

    void removeAll() {
        for (String clanId : new ArrayList<>(displayByClan.keySet())) {
            removeDisplay(clanId);
        }
        for (String clanId : new ArrayList<>(modelByClan.keySet())) {
            removeModel(clanId);
        }
        for (Map.Entry<String, BlockData> entry : originalBlocks.entrySet()) {
            Clan clan = plugin.clans().getClan(entry.getKey());
            if (clan == null || clan.core() == null) {
                continue;
            }
            World world = Bukkit.getWorld(clan.core().worldName());
            if (world == null) {
                continue;
            }
            world.getBlockAt(clan.core().blockX(), clan.core().blockY(), clan.core().blockZ()).setBlockData(entry.getValue(), false);
        }
        World world = worldName != null ? Bukkit.getWorld(worldName) : null;
        if (world != null) {
            for (int[] ticket : chunkTickets) {
                world.removePluginChunkTicket(ticket[0], ticket[1], plugin);
            }
        }
        chunkTickets.clear();
        originalBlocks.clear();
        coreByBlockKey.clear();
        worldName = null;
    }

    Clan clanAt(Block block) {
        if (coreByBlockKey.isEmpty() || worldName == null) {
            return null;
        }
        if (!block.getWorld().getName().equals(worldName)) {
            return null;
        }
        return coreByBlockKey.get(block.getBlockKey());
    }

    boolean isCoreBlock(Block block) {
        return clanAt(block) != null;
    }

    // listener
    boolean applyDamage(Clan clan, double amount) {
        if (!clan.coreAlive()) {
            return false;
        }
        clan.coreHealth(Math.max(0.0, clan.coreHealth() - amount));
        refreshDisplay(clan);
        return clan.coreHealth() <= 0.0;
    }

    void setHealth(Clan clan, double value) {
        clan.coreHealth(Math.max(0.0, Math.min(clan.coreMaxHealth(), value)));
        refreshDisplay(clan);
    }

    void refreshDisplay(Clan clan) {
        UUID displayId = displayByClan.get(clan.id());
        if (displayId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(displayId);
        if (entity instanceof TextDisplay display) {
            display.text(buildText(clan));
        }
    }

    // destoryed
    void destroyVisuals(Clan clan) {
        removeDisplay(clan.id());
        removeModel(clan.id());
        Point point = clan.core();
        if (point == null) {
            return;
        }
        World world = Bukkit.getWorld(point.worldName());
        if (world == null) {
            return;
        }
        Block block = world.getBlockAt(point.blockX(), point.blockY(), point.blockZ());
        coreByBlockKey.remove(block.getBlockKey());
        block.setType(plugin.settings().coreDestroyedMaterial, false);
    }

    private void spawnDisplay(Clan clan, Location blockLocation) {
        Settings settings = plugin.settings();
        World world = blockLocation.getWorld();
        if (world == null) {
            return;
        }
        Location at = blockLocation.clone().add(0.5, settings.coreDisplayHeight, 0.5);
        float scale = settings.coreDisplayScale;
        Transformation transformation = new Transformation(
                new Vector3f(0f, 0f, 0f), new AxisAngle4f(0f, 0f, 0f, 1f),
                new Vector3f(scale, scale, scale), new AxisAngle4f(0f, 0f, 0f, 1f));
        Component text = buildText(clan);
        TextDisplay display = world.spawn(at, TextDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setViewRange(settings.coreDisplayViewRange);
            entity.setShadowed(true);
            entity.setTransformation(transformation);
            entity.text(text);
        });
        displayByClan.put(clan.id(), display.getUniqueId());
    }

    // model
    private void spawnModel(Clan clan, Location blockLocation) {
        Settings settings = plugin.settings();
        World world = blockLocation.getWorld();
        if (world == null) {
            return;
        }
        ItemStack stack = new ItemStack(settings.coreModelBaseMaterial);
        ItemMeta meta = stack.getItemMeta();
        ItemModels.apply(meta, settings.coreModelItem, settings.coreModelCustomModelData);
        if (meta != null) {
            stack.setItemMeta(meta);
        }
        float scale = settings.coreModelScale;
        Transformation transformation = new Transformation(
                new Vector3f(0f, 0f, 0f), new AxisAngle4f(0f, 0f, 0f, 1f),
                new Vector3f(scale, scale, scale), new AxisAngle4f(0f, 0f, 0f, 1f));
        Location at = blockLocation.clone().add(0.5, settings.coreModelYOffset, 0.5);
        ItemDisplay display = world.spawn(at, ItemDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setItemStack(stack);
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setViewRange(settings.coreDisplayViewRange);
            entity.setTransformation(transformation);
        });
        modelByClan.put(clan.id(), display.getUniqueId());
    }

    private void removeModel(String clanId) {
        UUID modelId = modelByClan.remove(clanId);
        if (modelId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(modelId);
        if (entity != null) {
            entity.remove();
        }
    }

    private void removeDisplay(String clanId) {
        UUID displayId = displayByClan.remove(clanId);
        if (displayId == null) {
            return;
        }
        Entity entity = Bukkit.getEntity(displayId);
        if (entity != null) {
            entity.remove();
        }
    }

    private Component buildText(Clan clan) {
        Settings settings = plugin.settings();
        double ratio = clan.coreMaxHealth() <= 0.0 ? 0.0 : Math.max(0.0, Math.min(1.0, clan.coreHealth() / clan.coreMaxHealth()));
        return Text.MINI.deserialize(settings.coreDisplayFormat,
                Text.clan(clan),
                Messages.number("hp", clan.coreHealth()),
                Messages.number("max", clan.coreMaxHealth()),
                Placeholder.component("bar", bar(ratio)));
    }

    private Component bar(double ratio) {
        Settings settings = plugin.settings();
        int length = settings.coreBarLength;
        int filled = (int) Math.round(ratio * length);
        NamedTextColor color = ratio > 0.5 ? NamedTextColor.GREEN : ratio > 0.25 ? NamedTextColor.YELLOW : NamedTextColor.RED;
        Component filledPart = Component.text(settings.coreBarChar.repeat(filled), color);
        Component emptyPart = Component.text(settings.coreBarChar.repeat(length - filled), NamedTextColor.DARK_GRAY);
        return filledPart.append(emptyPart);
    }
}
