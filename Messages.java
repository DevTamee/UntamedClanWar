package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

// Reads messages.yml
final class Messages {

    private YamlConfiguration yaml = new YamlConfiguration();

    void load(YamlConfiguration loaded) {
        this.yaml = loaded;
    }

    String raw(String key) {
        String value = yaml.getString(key);
        return value != null ? value : "<red>Missing message: " + key;
    }

    Component parse(String key, TagResolver... resolvers) {
        return Text.MINI.deserialize(raw(key), withPrefix(resolvers));
    }

    Component parseText(String text, TagResolver... resolvers) {
        return Text.MINI.deserialize(text, withPrefix(resolvers));
    }

    List<Component> parseList(String key, TagResolver... resolvers) {
        List<Component> result = new ArrayList<>();
        TagResolver[] all = withPrefix(resolvers);
        for (String line : yaml.getStringList(key)) {
            result.add(Text.MINI.deserialize(line, all));
        }
        return result;
    }

    void send(CommandSender sender, String key, TagResolver... resolvers) {
        if (sender != null) {
            sender.sendMessage(parse(key, resolvers));
        }
    }

    void broadcast(String key, TagResolver... resolvers) {
        Bukkit.getServer().sendMessage(parse(key, resolvers));
    }

    void actionBar(Player player, String key, TagResolver... resolvers) {
        if (player != null) {
            player.sendActionBar(parse(key, resolvers));
        }
    }

    static TagResolver number(String name, double value) {
        return Placeholder.unparsed(name, String.valueOf((int) Math.ceil(value)));
    }

    private TagResolver[] withPrefix(TagResolver[] resolvers) {
        TagResolver[] all = Arrays.copyOf(resolvers, resolvers.length + 1);
        all[resolvers.length] = Placeholder.parsed("prefix", yaml.getString("prefix", ""));
        return all;
    }
}
