package com.untamed.clanwar;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

// clans point
final class ClanManager {

    private final UntamedClanWar plugin;
    private final File file;
    private final Map<String, Clan> clans = new LinkedHashMap<>();
    private final Map<UUID, Clan> byMember = new HashMap<>();
    private final Map<String, Point> dropPoints = new LinkedHashMap<>();
    private Point center;
    private Point lobby;
    private Point spectator;

    private final Object writeLock = new Object();
    private long saveSequence;
    private long writtenSequence;

    ClanManager(UntamedClanWar plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "data.yml");
    }

    void load() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        clans.clear();
        dropPoints.clear();
        ConfigurationSection clanSection = yaml.getConfigurationSection("clans");
        if (clanSection != null) {
            for (String id : clanSection.getKeys(false)) {
                ConfigurationSection section = clanSection.getConfigurationSection(id);
                if (section == null) {
                    continue;
                }
                Clan clan = new Clan(id, section.getString("name", id));
                clan.color(section.getString("color", "white"));
                String leaderText = section.getString("leader");
                if (leaderText != null) {
                    clan.leader(parseUuid(leaderText));
                }
                ConfigurationSection memberSection = section.getConfigurationSection("members");
                if (memberSection != null) {
                    for (String uuidText : memberSection.getKeys(false)) {
                        UUID uuid = parseUuid(uuidText);
                        if (uuid != null) {
                            clan.members().put(uuid, memberSection.getString(uuidText, "unknown"));
                        }
                    }
                }
                clan.spawn(Point.readFrom(section.getConfigurationSection("spawn")));
                clan.core(Point.readFrom(section.getConfigurationSection("core")));
                clans.put(id, clan);
            }
        }
        center = Point.readFrom(yaml.getConfigurationSection("arena.center"));
        lobby = Point.readFrom(yaml.getConfigurationSection("arena.lobby"));
        spectator = Point.readFrom(yaml.getConfigurationSection("arena.spectator"));
        ConfigurationSection dropSection = yaml.getConfigurationSection("drop-points");
        if (dropSection != null) {
            for (String name : dropSection.getKeys(false)) {
                Point point = Point.readFrom(dropSection.getConfigurationSection(name));
                if (point != null) {
                    dropPoints.put(name, point);
                }
            }
        }
        rebuildIndex();
    }

    private static UUID parseUuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void rebuildIndex() {
        byMember.clear();
        for (Clan clan : clans.values()) {
            for (UUID uuid : clan.members().keySet()) {
                byMember.put(uuid, clan);
            }
        }
    }

    private String serialize() {
        YamlConfiguration yaml = new YamlConfiguration();
        ConfigurationSection clanSection = yaml.createSection("clans");
        for (Clan clan : clans.values()) {
            ConfigurationSection section = clanSection.createSection(clan.id());
            section.set("name", clan.displayName());
            section.set("color", clan.color());
            if (clan.leader() != null) {
                section.set("leader", clan.leader().toString());
            }
            ConfigurationSection memberSection = section.createSection("members");
            for (Map.Entry<UUID, String> entry : clan.members().entrySet()) {
                memberSection.set(entry.getKey().toString(), entry.getValue());
            }
            if (clan.spawn() != null) {
                clan.spawn().writeTo(section.createSection("spawn"));
            }
            if (clan.core() != null) {
                clan.core().writeTo(section.createSection("core"));
            }
        }
        if (center != null) {
            center.writeTo(yaml.createSection("arena.center"));
        }
        if (lobby != null) {
            lobby.writeTo(yaml.createSection("arena.lobby"));
        }
        if (spectator != null) {
            spectator.writeTo(yaml.createSection("arena.spectator"));
        }
        ConfigurationSection dropSection = yaml.createSection("drop-points");
        for (Map.Entry<String, Point> entry : dropPoints.entrySet()) {
            entry.getValue().writeTo(dropSection.createSection(entry.getKey()));
        }
        return yaml.saveToString();
    }

    // Serializes
    void save() {
        String data = serialize();
        long sequence = ++saveSequence;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> write(data, sequence));
    }

    void saveBlocking() {
        String data = serialize();
        long sequence = ++saveSequence;
        write(data, sequence);
    }

    private void write(String data, long sequence) {
        synchronized (writeLock) {
            if (sequence < writtenSequence) {
                return;
            }
            try {
                Path target = file.toPath();
                Path parent = target.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Path temp = target.resolveSibling("data.yml.tmp");
                Files.writeString(temp, data, StandardCharsets.UTF_8);
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                writtenSequence = sequence;
            } catch (IOException exception) {
                plugin.getLogger().severe("Could not save data.yml: " + exception.getMessage());
            }
        }
    }

    // clans

    Collection<Clan> all() {
        return Collections.unmodifiableCollection(clans.values());
    }

    List<String> ids() {
        return new ArrayList<>(clans.keySet());
    }

    Clan getClan(String id) {
        if (id == null) {
            return null;
        }
        return clans.get(id.toLowerCase(Locale.ROOT));
    }

    Clan getClanOf(UUID uuid) {
        return byMember.get(uuid);
    }

    Clan create(String rawId, String displayName) {
        String id = rawId.toLowerCase(Locale.ROOT);
        if (!id.matches("[a-z0-9_-]{1,32}") || clans.containsKey(id)) {
            return null;
        }
        Clan clan = new Clan(id, displayName);
        clans.put(id, clan);
        return clan;
    }

    boolean delete(String id) {
        Clan removed = clans.remove(id.toLowerCase(Locale.ROOT));
        if (removed == null) {
            return false;
        }
        rebuildIndex();
        return true;
    }

    boolean addMember(Clan clan, UUID uuid, String name) {
        if (byMember.containsKey(uuid)) {
            return false;
        }
        clan.members().put(uuid, name);
        byMember.put(uuid, clan);
        if (clan.leader() == null) {
            clan.leader(uuid);
        }
        return true;
    }

    Clan removeMember(UUID uuid) {
        Clan clan = byMember.remove(uuid);
        if (clan == null) {
            return null;
        }
        clan.members().remove(uuid);
        if (uuid.equals(clan.leader())) {
            clan.leader(clan.members().isEmpty() ? null : clan.members().keySet().iterator().next());
        }
        return clan;
    }

    // arena points

    Point center() {
        return center;
    }

    void center(Point point) {
        this.center = point;
    }

    Point lobby() {
        return lobby;
    }

    void lobby(Point point) {
        this.lobby = point;
    }

    Point spectator() {
        return spectator;
    }

    void spectator(Point point) {
        this.spectator = point;
    }

    Map<String, Point> dropPoints() {
        return dropPoints;
    }

    Point dropPoint(String name) {
        if (name == null) {
            return null;
        }
        for (Map.Entry<String, Point> entry : dropPoints.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
