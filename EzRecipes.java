package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapelessRecipe;

final class EzRecipes {

    private final UntamedClanWar plugin;
    private final List<NamespacedKey> keys = new ArrayList<>();
    private final Set<NamespacedKey> keySet = new HashSet<>();

    EzRecipes(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    void register() {
        unregister();
        YamlConfiguration config = plugin.config();
        if (!config.getBoolean("ez-recipes.enabled", true)) {
            return;
        }
        add(config, "gap", new ItemStack(Material.GOLDEN_APPLE), Material.APPLE, 1, Material.GOLD_INGOT, 4);
        add(config, "web", new ItemStack(Material.COBWEB), Material.STRING, 9);
        add(config, "obsidian", new ItemStack(Material.OBSIDIAN, 2), Material.WATER_BUCKET, 1, Material.LAVA_BUCKET, 1);
        add(config, "xp", new ItemStack(Material.EXPERIENCE_BOTTLE), Material.GLASS_BOTTLE, 1, Material.EMERALD, 1);
        add(config, "pearl", new ItemStack(Material.ENDER_PEARL), Material.ENDER_EYE, 1, Material.SLIME_BALL, 1);
        add(config, "arrows", new ItemStack(Material.ARROW, 4), Material.STICK, 1, Material.FLINT, 1, Material.FEATHER, 1);
        add(config, "ladder", new ItemStack(Material.LADDER, 4), Material.STICK, 3);
    }

    void unregister() {
        for (NamespacedKey key : keys) {
            Bukkit.removeRecipe(key);
        }
        keys.clear();
        keySet.clear();
    }

    private void add(YamlConfiguration config, String id, ItemStack result, Object... parts) {
        if (!config.getBoolean("ez-recipes." + id, true)) {
            return;
        }
        NamespacedKey key = new NamespacedKey(plugin, "ez_" + id);
        ShapelessRecipe recipe = new ShapelessRecipe(key, result);
        for (int index = 0; index < parts.length; index += 2) {
            recipe.addIngredient((Integer) parts[index + 1], (Material) parts[index]);
        }
        if (Bukkit.addRecipe(recipe)) {
            keys.add(key);
            keySet.add(key);
        }
    }

    void discover(Player player) {
        if (!keys.isEmpty()) {
            player.discoverRecipes(keys);
        }
    }

    void onPrepare(PrepareItemCraftEvent event) {
        if (!plugin.config().getBoolean("ez-recipes.only-during-event", false) || plugin.game().isRunning()) {
            return;
        }
        Recipe recipe = event.getRecipe();
        if (recipe instanceof ShapelessRecipe shapeless && keySet.contains(shapeless.getKey())) {
            event.getInventory().setResult(null);
        }
    }
}
