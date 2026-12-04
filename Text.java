package com.untamed.clanwar;

import java.util.Locale;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.World;

final class Text {

    static final MiniMessage MINI = MiniMessage.miniMessage();

    private Text() {
    }

    static TextColor color(String name) {
        if (name == null || name.isBlank()) {
            return NamedTextColor.WHITE;
        }
        String trimmed = name.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("#")) {
            TextColor hex = TextColor.fromHexString(trimmed);
            return hex != null ? hex : NamedTextColor.WHITE;
        }
        NamedTextColor named = NamedTextColor.NAMES.value(trimmed);
        return named != null ? named : NamedTextColor.WHITE;
    }

    static TagResolver clan(Clan clan) {
        return clan(clan, "");
    }

    // clan prefix
    static TagResolver clan(Clan clan, String key) {
        String base = key.isEmpty() ? "clan" : key + "_clan";
        TextColor color = clan == null ? NamedTextColor.GRAY : color(clan.color());
        String name = clan == null ? "-" : clan.displayName();
        return TagResolver.resolver(
                Placeholder.component(base, Component.text(name, color)),
                Placeholder.styling(base + "_color", color));
    }

    static String plain(Component component) {
        if (component == null) {
            return "";
        }
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    static String time(int totalSeconds) {
        if (totalSeconds < 0) {
            return "--:--";
        }
        int hours = totalSeconds / 3600;
        int minutes = (totalSeconds % 3600) / 60;
        int seconds = totalSeconds % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    // sounds
    static Sound parseSound(String spec) {
        if (spec == null || spec.isBlank()) {
            return null;
        }
        String[] parts = spec.trim().split("\\s+");
        try {
            Key key = Key.key(parts[0]);
            float volume = parts.length > 1 ? Float.parseFloat(parts[1]) : 1.0f;
            float pitch = parts.length > 2 ? Float.parseFloat(parts[2]) : 1.0f;
            return Sound.sound(key, Sound.Source.MASTER, volume, pitch);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    static void play(Audience audience, String spec) {
        Sound sound = parseSound(spec);
        if (sound != null && audience != null) {
            audience.playSound(sound);
        }
    }

    static void playAt(World world, double x, double y, double z, String spec) {
        Sound sound = parseSound(spec);
        if (sound != null && world != null) {
            world.playSound(sound, x, y, z);
        }
    }
}
