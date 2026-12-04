package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.entity.EntityDamageEvent;

/** Typed copy of config.yml. Read once on load and reload, never inside hot events. */
final class Settings {

    YamlConfiguration yaml = new YamlConfiguration();

    // game
    int minClans;
    int minMembersPerClan;
    boolean clearInventoryOnStart;
    boolean autoSpectateNonParticipants;
    boolean teleportToLobbyOnEnd;
    GameMode startGameMode = GameMode.SURVIVAL;
    GameMode endGameMode = GameMode.SURVIVAL;
    boolean friendlyFire;
    boolean keepInventory;

    // phases
    int grindSeconds;
    int votingSeconds;
    int pvpSeconds;
    int endingSeconds;
    List<Integer> warningSeconds = new ArrayList<>();
    boolean openVoteGuiOnStart;
    boolean voteChangeAllowed;
    boolean voteShowCounts;

    // core
    Material coreMaterial = Material.BEACON;
    Material coreDestroyedMaterial = Material.AIR;
    double coreMaxHealth;
    double coreHitDamage;
    long coreHitCooldownMillis;
    boolean coreOwnClanCanHit;
    int coreNoBuildRadius;
    final Map<Material, Double> toolMultipliers = new HashMap<>();
    String coreDisplayFormat = "";
    String coreBarChar = "|";
    int coreBarLength;
    double coreDisplayHeight;
    float coreDisplayViewRange;
    float coreDisplayScale;
    boolean coreModelEnabled;
    String coreModelItem = "";
    int coreModelCustomModelData;
    Material coreModelBaseMaterial = Material.PAPER;
    Material coreModelBlockMaterial = Material.BARRIER;
    float coreModelScale = 1.0f;
    double coreModelYOffset = 0.5;

    // regions
    int islandRadius;
    boolean protectIslandsBeforePvp;

    // king
    double kingMaxHealth;
    double kingCoreDamagePercent;
    boolean kingCanRespawn;
    boolean kingDeathEliminatesClanWithoutCore;
    boolean kingPromoteOnDisconnect;
    Material crownMaterial = Material.NETHERITE_HELMET;
    String crownItemModel = "";
    int crownCustomModelData;
    boolean crownRenderOnHead = true;

    // respawn and disconnect
    int respawnDelaySeconds;
    int respawnProtectionSeconds;
    boolean spectateAtDeathLocation;
    int disconnectGraceSeconds;

    // down system
    boolean downEnabled;
    boolean downOnlyInPvp;
    boolean downRequireAliveTeammate;
    double downHealth;
    int downBleedOutSeconds;
    int downReviveSeconds;
    double downReviveRadius;
    double downReviveHealth;
    boolean downPauseBleedWhileReviving;
    boolean downGlowing;
    int downSlownessAmplifier;
    final Set<EntityDamageEvent.DamageCause> downSkipCauses = EnumSet.noneOf(EntityDamageEvent.DamageCause.class);

    // lightning
    int lightningFinalDeath;
    int lightningClanEliminated;
    int lightningWinningKill;
    int lightningIntervalTicks;

    // blocked commands
    boolean blockCommandsEnabled;
    boolean blockCommandsWhitelist;
    boolean blockCommandsParticipantsOnly;
    final Set<String> blockedCommands = new HashSet<>();

    // scoreboard/tab etc
    boolean scoreboardEnabled;
    String scoreboardTitle = "";
    List<String> scoreboardLines = new ArrayList<>();
    String clanLine = "";
    String clanLineEliminated = "";
    int scoreboardMaxClanLines;
    String scoreboardDateFormat = "MM/dd/yy";
    boolean killFeedChat;
    boolean leaderInvites = true;
    boolean headsEnabled = true;
    double headHeal = 25.0;
    int headMaxPerMinute = 6;
    boolean beaconEnabled = true;
    int beaconCooldownSeconds = 300;
    double beaconMinEnemyCoreDistance = 30.0;
    int pingCooldownSeconds = 3;
    int pingSeconds = 6;
    boolean downNoJump = true;
    int clanMaxMembers;
    int inviteExpireSeconds = 60;
    boolean killFeedActionBar = true;
    int killFeedActionBarSeconds = 4;
    boolean tabEnabled;
    String tabFormat = "";
    String tabEliminatedFormat = "";
    String tabSpectatorFormat = "";
    String tabKingSuffix = "";
    String tabDownedSuffix = "";
    String tabHeader = "";
    String tabFooter = "";
    boolean bossBarEnabled;

    // loot
    Material lootBlockMaterial = Material.CHEST;
    boolean lootSmokeEnabled;
    Particle lootSmokeParticle = Particle.CAMPFIRE_SIGNAL_SMOKE;
    int lootSmokeIntervalTicks;
    int lootSmokeHeight;
    int lootSmokeCount;
    double lootLabelOffset;

    // winner
    List<String> winnerCommands = new ArrayList<>();
    List<String> winnerMemberCommands = new ArrayList<>();
    boolean fireworksEnabled;
    int fireworkSeconds;

    void load(YamlConfiguration source) {
        this.yaml = source;

        minClans = Math.max(1, yaml.getInt("game.min-clans"));
        minMembersPerClan = Math.max(1, yaml.getInt("game.min-members-per-clan"));
        clearInventoryOnStart = yaml.getBoolean("game.clear-inventory-on-start");
        autoSpectateNonParticipants = yaml.getBoolean("game.auto-spectate-non-participants");
        teleportToLobbyOnEnd = yaml.getBoolean("game.teleport-to-lobby-on-end");
        startGameMode = gameMode(yaml.getString("game.start-gamemode"), GameMode.SURVIVAL);
        endGameMode = gameMode(yaml.getString("game.end-gamemode"), GameMode.SURVIVAL);
        friendlyFire = yaml.getBoolean("game.friendly-fire");
        keepInventory = yaml.getBoolean("game.keep-inventory");

        grindSeconds = Math.max(1, yaml.getInt("phases.grind.duration-seconds"));
        votingSeconds = Math.max(1, yaml.getInt("phases.voting.duration-seconds"));
        pvpSeconds = Math.max(0, yaml.getInt("phases.pvp.duration-seconds"));
        endingSeconds = Math.max(1, yaml.getInt("phases.ending.duration-seconds"));
        warningSeconds = new ArrayList<>(yaml.getIntegerList("phases.warning-seconds"));
        openVoteGuiOnStart = yaml.getBoolean("phases.voting.open-gui-on-start");
        voteChangeAllowed = yaml.getBoolean("phases.voting.allow-vote-change");
        voteShowCounts = yaml.getBoolean("phases.voting.show-vote-counts");

        coreMaterial = material(yaml.getString("core.material"), Material.BEACON);
        coreDestroyedMaterial = material(yaml.getString("core.destroyed-material"), Material.AIR);
        coreMaxHealth = Math.max(1.0, yaml.getDouble("core.max-health"));
        coreHitDamage = Math.max(0.0, yaml.getDouble("core.hit-damage"));
        coreHitCooldownMillis = Math.max(0, yaml.getInt("core.hit-cooldown-ticks")) * 50L;
        coreOwnClanCanHit = yaml.getBoolean("core.own-clan-can-hit");
        coreNoBuildRadius = Math.max(0, yaml.getInt("core.no-build-radius"));
        toolMultipliers.clear();
        ConfigurationSection multipliers = Resources.section(yaml, "core.tool-multipliers");
        if (multipliers != null) {
            for (String key : multipliers.getKeys(false)) {
                Material tool = Material.matchMaterial(key);
                if (tool != null) {
                    toolMultipliers.put(tool, multipliers.getDouble(key));
                }
            }
        }
        coreDisplayFormat = yaml.getString("core.display.format", "");
        coreBarChar = yaml.getString("core.display.bar-char", "|");
        coreBarLength = Math.max(1, yaml.getInt("core.display.bar-length"));
        coreDisplayHeight = yaml.getDouble("core.display.height");
        coreDisplayViewRange = (float) yaml.getDouble("core.display.view-range");
        coreDisplayScale = (float) Math.max(0.1, yaml.getDouble("core.display.scale"));
        coreModelEnabled = yaml.getBoolean("core.model.enabled");
        coreModelItem = yaml.getString("core.model.item-model", "");
        coreModelCustomModelData = Math.max(0, yaml.getInt("core.model.custom-model-data"));
        coreModelBaseMaterial = material(yaml.getString("core.model.base-material"), Material.PAPER);
        coreModelBlockMaterial = material(yaml.getString("core.model.block-material"), Material.BARRIER);
        coreModelScale = (float) Math.max(0.1, yaml.getDouble("core.model.scale"));
        coreModelYOffset = yaml.getDouble("core.model.y-offset");

        headsEnabled = yaml.getBoolean("heads.enabled", true);
        headHeal = Math.max(0.0, yaml.getDouble("heads.heal-per-head", 25.0));
        headMaxPerMinute = Math.max(0, yaml.getInt("heads.max-per-minute", 6));
        beaconEnabled = yaml.getBoolean("beacon.enabled", true);
        beaconCooldownSeconds = Math.max(0, yaml.getInt("beacon.cooldown-seconds", 300));
        beaconMinEnemyCoreDistance = Math.max(0.0, yaml.getDouble("beacon.min-enemy-core-distance", 30.0));
        pingCooldownSeconds = Math.max(0, yaml.getInt("ping.cooldown-seconds", 3));
        pingSeconds = Math.max(1, yaml.getInt("ping.seconds", 6));
        downNoJump = yaml.getBoolean("down.no-jump", true);
        leaderInvites = yaml.getBoolean("clans.leader-invites", true);
        clanMaxMembers = Math.max(0, yaml.getInt("clans.max-members"));
        inviteExpireSeconds = Math.max(5, yaml.getInt("clans.invite-expire-seconds", 60));

        islandRadius = Math.max(0, yaml.getInt("regions.island-radius"));
        protectIslandsBeforePvp = yaml.getBoolean("regions.protect-islands-before-pvp");

        kingMaxHealth = Math.max(1.0, yaml.getDouble("king.max-health"));
        kingCoreDamagePercent = Math.max(0.0, yaml.getDouble("king.core-damage-percent"));
        kingCanRespawn = yaml.getBoolean("king.can-respawn");
        kingDeathEliminatesClanWithoutCore = yaml.getBoolean("king.death-eliminates-clan-without-core");
        kingPromoteOnDisconnect = "PROMOTE".equalsIgnoreCase(yaml.getString("king.on-disconnect-expire"));
        crownMaterial = material(yaml.getString("king.crown.material"), Material.NETHERITE_HELMET);
        crownItemModel = yaml.getString("king.crown.item-model", "");
        crownCustomModelData = Math.max(0, yaml.getInt("king.crown.custom-model-data"));
        crownRenderOnHead = yaml.getBoolean("king.crown.render-on-head", true);

        respawnDelaySeconds = Math.max(0, yaml.getInt("respawn.delay-seconds"));
        respawnProtectionSeconds = Math.max(0, yaml.getInt("respawn.protection-seconds"));
        spectateAtDeathLocation = yaml.getBoolean("respawn.spectate-at-death-location");
        disconnectGraceSeconds = Math.max(0, yaml.getInt("disconnect.grace-seconds"));

        downEnabled = yaml.getBoolean("down.enabled");
        downOnlyInPvp = yaml.getBoolean("down.only-in-pvp");
        downRequireAliveTeammate = yaml.getBoolean("down.require-alive-teammate");
        downHealth = Math.max(1.0, yaml.getDouble("down.health"));
        downBleedOutSeconds = Math.max(1, yaml.getInt("down.bleed-out-seconds"));
        downReviveSeconds = Math.max(1, yaml.getInt("down.revive-seconds"));
        downReviveRadius = Math.max(1.0, yaml.getDouble("down.revive-radius"));
        downReviveHealth = Math.max(1.0, yaml.getDouble("down.revive-health"));
        downPauseBleedWhileReviving = yaml.getBoolean("down.pause-bleed-while-reviving");
        downGlowing = yaml.getBoolean("down.glowing");
        downSlownessAmplifier = Math.max(0, yaml.getInt("down.slowness-amplifier"));
        downSkipCauses.clear();
        for (String causeName : yaml.getStringList("down.skip-causes")) {
            try {
                downSkipCauses.add(EntityDamageEvent.DamageCause.valueOf(causeName.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // unknown cause name in config, skip it
            }
        }

        lightningFinalDeath = Math.max(0, yaml.getInt("lightning.strikes.final-death"));
        lightningClanEliminated = Math.max(0, yaml.getInt("lightning.strikes.clan-eliminated"));
        lightningWinningKill = Math.max(0, yaml.getInt("lightning.strikes.winning-kill"));
        lightningIntervalTicks = Math.max(1, yaml.getInt("lightning.interval-ticks"));

        blockCommandsEnabled = yaml.getBoolean("block-commands.enabled");
        blockCommandsWhitelist = "WHITELIST".equalsIgnoreCase(yaml.getString("block-commands.mode"));
        blockCommandsParticipantsOnly = yaml.getBoolean("block-commands.participants-only");
        blockedCommands.clear();
        for (String entry : yaml.getStringList("block-commands.list")) {
            String cleaned = entry.trim().toLowerCase(Locale.ROOT);
            if (cleaned.startsWith("/")) {
                cleaned = cleaned.substring(1);
            }
            if (!cleaned.isEmpty()) {
                blockedCommands.add(cleaned);
            }
        }

        scoreboardEnabled = yaml.getBoolean("scoreboard.enabled");
        scoreboardTitle = yaml.getString("scoreboard.title", "");
        scoreboardLines = new ArrayList<>(yaml.getStringList("scoreboard.lines"));
        clanLine = yaml.getString("scoreboard.clan-line", "");
        clanLineEliminated = yaml.getString("scoreboard.clan-line-eliminated", "");
        scoreboardMaxClanLines = Math.max(1, yaml.getInt("scoreboard.max-clan-lines"));
        scoreboardDateFormat = yaml.getString("scoreboard.date-format", "MM/dd/yy");
        killFeedChat = yaml.getBoolean("kill-feed.chat");
        killFeedActionBar = yaml.getBoolean("kill-feed.action-bar", true);
        killFeedActionBarSeconds = Math.max(1, yaml.getInt("kill-feed.action-bar-seconds", 4));
        tabEnabled = yaml.getBoolean("tab.enabled");
        tabFormat = yaml.getString("tab.format", "");
        tabEliminatedFormat = yaml.getString("tab.eliminated-format", "");
        tabSpectatorFormat = yaml.getString("tab.spectator-format", "");
        tabKingSuffix = yaml.getString("tab.king-suffix", "");
        tabDownedSuffix = yaml.getString("tab.downed-suffix", "");
        tabHeader = yaml.getString("tab.header", "");
        tabFooter = yaml.getString("tab.footer", "");
        bossBarEnabled = yaml.getBoolean("bossbar.enabled");

        lootBlockMaterial = material(yaml.getString("loot.block-material"), Material.CHEST);
        lootSmokeEnabled = yaml.getBoolean("loot.smoke.enabled");
        lootSmokeParticle = particle(yaml.getString("loot.smoke.particle"), Particle.CAMPFIRE_SIGNAL_SMOKE);
        lootSmokeIntervalTicks = Math.max(1, yaml.getInt("loot.smoke.interval-ticks"));
        lootSmokeHeight = Math.max(1, yaml.getInt("loot.smoke.height"));
        lootSmokeCount = Math.max(1, yaml.getInt("loot.smoke.count"));
        lootLabelOffset = yaml.getDouble("loot.label-offset");

        winnerCommands = new ArrayList<>(yaml.getStringList("winner.commands"));
        winnerMemberCommands = new ArrayList<>(yaml.getStringList("winner.member-commands"));
        fireworksEnabled = yaml.getBoolean("winner.fireworks.enabled");
        fireworkSeconds = Math.max(0, yaml.getInt("winner.fireworks.duration-seconds"));
    }

    String sound(String name) {
        return yaml.getString("sounds." + name);
    }

    double toolMultiplier(Material tool) {
        Double multiplier = toolMultipliers.get(tool);
        return multiplier != null ? multiplier : 1.0;
    }

    private static Material material(String name, Material fallback) {
        if (name == null) {
            return fallback;
        }
        Material material = Material.matchMaterial(name.trim());
        return material != null ? material : fallback;
    }

    private static GameMode gameMode(String name, GameMode fallback) {
        if (name == null) {
            return fallback;
        }
        try {
            return GameMode.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }

    private static Particle particle(String name, Particle fallback) {
        if (name == null) {
            return fallback;
        }
        try {
            return Particle.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }
}
