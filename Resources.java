package com.untamed.clanwar;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

final class Resources {

    private Resources() {
    }

    static YamlConfiguration load(JavaPlugin plugin, String fileName) {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), fileName));
        try (InputStream stream = plugin.getResource(fileName)) {
            if (stream != null) {
                YamlConfiguration defaults = YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
                yaml.setDefaults(defaults);
            }
        } catch (IOException exception) {
            plugin.getLogger().warning("Could not read default " + fileName + ": " + exception.getMessage());
        }
        return yaml;
    }

    static ConfigurationSection section(ConfigurationSection root, String path) {
        Object value = root.get(path);
        if (value instanceof ConfigurationSection section) {
            return section;
        }
        return null;
    }
}
