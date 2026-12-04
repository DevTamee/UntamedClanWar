package com.untamed.clanwar;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

// main event
final class GameManager {

    enum Phase { IDLE, GRIND, VOTING, PVP, ENDING }

    private final UntamedClanWar plugin;
    private final NamespacedKey crownKey;
    private long feedSerial;
    private final List<Clan> eliminationOrder = new ArrayList<>();
    private final Map<UUID, Long> lastCoreHit = new HashMap<>();
    private final Set<UUID> managedSpectators = new HashSet<>();
    private Phase phase = Phase.IDLE;
    private int secondsRemaining = -1;
    private int phaseTotalSeconds = 1;
    private boolean paused;
    private Clan winner;
    private BukkitTask secondTask;
    private BukkitTask fireworkTask;

    GameManager(UntamedClanWar plugin) {
        this.plugin = plugin;
        this.crownKey = new NamespacedKey(plugin, "crown");
    }

    // state

    Phase phase() {
        return phase;
    }

    boolean isRunning() {
        return phase != Phase.IDLE;
    }

    boolean isPaused() {
        return paused;
    }

    int secondsRemaining() {
        return secondsRemaining;
    }

    int phaseTotalSeconds() {
        return phaseTotalSeconds;
    }

    Clan winner() {
        return winner;
    }

    boolean isPvpOpen() {
        return phase == Phase.PVP && !paused && !plugin.cutscenes().isBlockingBusy();
    }

    static Player attackerOf(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    // start, stop, phases

    List<Component> validate() {
        List<Component> problems = new ArrayList<>();
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        Collection<Clan> clans = plugin.clans().all();
        if (clans.size() < settings.minClans) {
            problems.add(messages.parse("start.too-few-clans",
                    Placeholder.unparsed("min", String.valueOf(settings.minClans)),
                    Placeholder.unparsed("count", String.valueOf(clans.size()))));
        }
        String coreWorld = null;
        for (Clan clan : clans) {
            if (clan.members().size() < settings.minMembersPerClan) {
                problems.add(messages.parse("start.clan-too-small", Text.clan(clan),
                        Placeholder.unparsed("min", String.valueOf(settings.minMembersPerClan))));
            }
            if (clan.spawn() == null || clan.spawn().toLocation() == null) {
                problems.add(messages.parse("start.missing-spawn", Text.clan(clan)));
            }
            if (clan.core() == null || clan.core().toLocation() == null) {
                problems.add(messages.parse("start.missing-core", Text.clan(clan)));
            } else if (coreWorld == null) {
                coreWorld = clan.core().worldName();
            } else if (!coreWorld.equals(clan.core().worldName())) {
                problems.add(messages.parse("start.different-world", Text.clan(clan)));
            }
        }
        return problems;
    }

    void start(CommandSender sender) {
        Messages messages = plugin.messages();
        if (phase != Phase.IDLE) {
            messages.send(sender, "error.already-running");
            return;
        }
        List<Component> problems = validate();
        if (!problems.isEmpty()) {
            messages.send(sender, "start.blocked");
            for (Component problem : problems) {
                sender.sendMessage(problem);
            }
            return;
        }
        Settings settings = plugin.settings();
        for (Clan clan : plugin.clans().all()) {
            clan.resetRuntime(settings.coreMaxHealth);
        }
        eliminationOrder.clear();
        lastCoreHit.clear();
        managedSpectators.clear();
        winner = null;
        paused = false;
        plugin.cores().spawnAll(plugin.clans().all());
        phase = Phase.GRIND;
        plugin.hud().start();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Clan clan = plugin.clans().getClanOf(player.getUniqueId());
            if (clan != null) {
                prepareMember(player, clan);
            } else if (settings.autoSpectateNonParticipants) {
                makeSpectator(player, true);
            }
        }
        if (secondTask != null) {
            secondTask.cancel();
        }
        secondTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
        beginPhase(Phase.GRIND);
    }

    void stop(CommandSender sender) {
        if (phase == Phase.IDLE) {
            plugin.messages().send(sender, "error.not-running");
            return;
        }
        reset();
        plugin.messages().send(sender, "game.stopped");
    }

    void shutdown() {
        if (phase != Phase.IDLE) {
            reset();
        }
        if (secondTask != null) {
            secondTask.cancel();
            secondTask = null;
        }
    }

    private void beginPhase(Phase next) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        phase = next;
        int duration = switch (next) {
            case GRIND -> settings.grindSeconds;
            case VOTING -> settings.votingSeconds;
            case PVP -> settings.pvpSeconds > 0 ? settings.pvpSeconds : -1;
            case ENDING -> settings.endingSeconds;
            case IDLE -> -1;
        };
        secondsRemaining = duration;
        phaseTotalSeconds = Math.max(1, duration);
        TagResolver timeTag = Placeholder.unparsed("time", Text.time(duration));
        switch (next) {
            case GRIND -> {
                messages.broadcast("phase.grind.chat", timeTag);
                broadcastTitle("phase.grind.title", "phase.grind.subtitle", timeTag);
                Text.play(Bukkit.getServer(), settings.sound("grind-start"));
                plugin.cutscenes().play("grind-start", CutsceneContext.NONE, null);
            }
            case VOTING -> {
                plugin.votes().open();
                messages.broadcast("phase.voting.chat", timeTag);
                broadcastTitle("phase.voting.title", "phase.voting.subtitle", timeTag);
                Text.play(Bukkit.getServer(), settings.sound("voting-start"));
                plugin.cutscenes().play("voting-start", CutsceneContext.NONE, () -> {
                    if (phase == Phase.VOTING && plugin.settings().openVoteGuiOnStart) {
                        plugin.votes().openGuiForAll();
                    }
                });
            }
            case PVP -> {
                long deadline = System.currentTimeMillis() + Math.max(1, settings.disconnectGraceSeconds) * 1000L;
                for (Clan clan : plugin.clans().all()) {
                    for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
                        if (entry.getValue().state == MemberState.ALIVE && Bukkit.getPlayer(entry.getKey()) == null) {
                            entry.getValue().graceDeadlineMillis = deadline;
                        }
                    }
                }
                messages.broadcast("phase.pvp.chat", timeTag);
                broadcastTitle("phase.pvp.title", "phase.pvp.subtitle", timeTag);
                Text.play(Bukkit.getServer(), settings.sound("pvp-start"));
                plugin.cutscenes().play("pvp-start", CutsceneContext.NONE, () -> {
                    if (phase == Phase.PVP) {
                        Text.play(Bukkit.getServer(), plugin.settings().sound("pvp-open"));
                        broadcastTitle("phase.pvp.open-title", "phase.pvp.open-subtitle");
                    }
                });
            }
            default -> {
            }
        }
        plugin.hud().update();
    }

    private void broadcastTitle(String titleKey, String subtitleKey, TagResolver... resolvers) {
        Messages messages = plugin.messages();
        Bukkit.getServer().showTitle(Title.title(messages.parse(titleKey, resolvers), messages.parse(subtitleKey, resolvers)));
    }

    void advancePhase() {
        switch (phase) {
            case GRIND -> beginPhase(Phase.VOTING);
            case VOTING -> {
                finishVoting();
                beginPhase(Phase.PVP);
            }
            case PVP -> resolveTimeout();
            case ENDING -> reset();
            default -> {
            }
        }
    }

    private void finishVoting() {
        VoteManager votes = plugin.votes();
        for (Clan clan : plugin.clans().all()) {
            UUID kingId = votes.resolve(clan);
            if (kingId == null) {
                plugin.messages().broadcast("king.none", Text.clan(clan));
                continue;
            }
            assignKing(clan, kingId);
        }
        votes.close();
        votes.clear();
        plugin.cutscenes().play("king-reveal", CutsceneContext.NONE, null);
    }

    private void tickSecond() {
        if (phase == Phase.IDLE) {
            return;
        }
        processMembers(System.currentTimeMillis());
        boolean frozen = paused || plugin.cutscenes().isBlockingBusy();
        if (!frozen && secondsRemaining > 0) {
            secondsRemaining--;
            if (phase != Phase.ENDING && plugin.settings().warningSeconds.contains(secondsRemaining)) {
                Messages messages = plugin.messages();
                messages.broadcast("phase.warning",
                        Placeholder.unparsed("time", Text.time(secondsRemaining)),
                        Placeholder.parsed("phase", messages.raw("phase-name." + phase.name().toLowerCase(Locale.ROOT))));
            }
            if (secondsRemaining == 0) {
                onTimerEnd();
            }
        }
        plugin.hud().update();
    }

    private void onTimerEnd() {
        switch (phase) {
            case GRIND, VOTING -> advancePhase();
            case PVP -> resolveTimeout();
            case ENDING -> reset();
            default -> {
            }
        }
    }

    private void processMembers(long now) {
        for (Clan clan : plugin.clans().all()) {
            for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
                UUID uuid = entry.getKey();
                MemberRuntime runtime = entry.getValue();
                Player player = Bukkit.getPlayer(uuid);
                if (player != null && uuid.equals(clan.king())) {
                    syncKingHealth(player);
                }
                switch (runtime.state) {
                    case RESPAWNING -> processRespawning(clan, uuid, runtime, player, now);
                    case DOWNED -> processDowned(clan, uuid, runtime, player, now);
                    case ALIVE -> {
                        if (player == null && runtime.graceDeadlineMillis > 0 && now >= runtime.graceDeadlineMillis) {
                            graceExpired(clan, uuid, runtime);
                        }
                    }
                    case ELIMINATED -> {
                    }
                }
            }
        }
    }

    private void processRespawning(Clan clan, UUID uuid, MemberRuntime runtime, Player player, long now) {
        if (player == null) {
            return;
        }
        long remainingMillis = runtime.respawnAtMillis - now;
        if (remainingMillis > 0) {
            Messages messages = plugin.messages();
            int seconds = (int) Math.ceil(remainingMillis / 1000.0);
            player.showTitle(Title.title(
                    messages.parse("respawn.title", Placeholder.unparsed("seconds", String.valueOf(seconds))),
                    messages.parse("respawn.subtitle"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO)));
            return;
        }
        if (player.isDead() || plugin.cutscenes().isViewing(uuid)) {
            return;
        }
        respawnMember(clan, player, runtime);
    }

    private void graceExpired(Clan clan, UUID uuid, MemberRuntime runtime) {
        runtime.graceDeadlineMillis = 0;
        runtime.state = MemberState.ELIMINATED;
        plugin.messages().broadcast("member.disconnected-out", Text.clan(clan),
                Placeholder.unparsed("player", clan.memberName(uuid)));
        if (uuid.equals(clan.king()) && phase == Phase.PVP) {
            if (plugin.settings().kingPromoteOnDisconnect) {
                promoteBackupKing(clan);
            } else {
                onKingKilled(clan, null, null);
            }
        }
        if (phase == Phase.PVP) {
            checkClanElimination(clan);
            checkWin();
        }
    }

    // players

    private double maxHealth(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        return attribute != null ? attribute.getValue() : 20.0;
    }

    private void resetMaxHealth(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null) {
            attribute.setBaseValue(attribute.getDefaultValue());
        }
    }

    private Location spawnLocation(Clan clan) {
        Point point = clan.spawn();
        Location location = point != null ? point.toLocation() : null;
        if (location == null && clan.core() != null) {
            location = clan.core().toLocation();
            if (location != null) {
                location.add(0.5, 1.0, 0.5);
            }
        }
        return location;
    }

    private void prepareMember(Player player, Clan clan) {
        MemberRuntime runtime = clan.runtime(player.getUniqueId());
        if (runtime == null) {
            return;
        }
        Settings settings = plugin.settings();
        runtime.prepared = true;
        runtime.state = MemberState.ALIVE;
        runtime.graceDeadlineMillis = 0;
        player.setGameMode(settings.startGameMode);
        if (settings.clearInventoryOnStart) {
            player.getInventory().clear();
        }
        clearDownEffects(player);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        resetMaxHealth(player);
        player.setHealth(maxHealth(player));
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setFireTicks(0);
        Location spawn = spawnLocation(clan);
        if (spawn != null) {
            player.teleport(spawn);
        }
    }

    private void makeSpectator(Player player, boolean teleport) {
        managedSpectators.add(player.getUniqueId());
        player.setGameMode(GameMode.SPECTATOR);
        if (teleport && plugin.clans().spectator() != null) {
            Location target = plugin.clans().spectator().toLocation();
            if (target != null) {
                player.teleport(target);
            }
        }
    }

    private void respawnMember(Clan clan, Player player, MemberRuntime runtime) {
        Settings settings = plugin.settings();
        runtime.state = MemberState.ALIVE;
        runtime.graceDeadlineMillis = 0;
        runtime.lastAttacker = null;
        clearDownEffects(player);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        player.setGameMode(settings.startGameMode);
        Location spawn = spawnLocation(clan);
        if (spawn != null) {
            player.teleport(spawn);
        }
        if (player.getUniqueId().equals(clan.king())) {
            crown(clan, player);
        } else {
            resetMaxHealth(player);
            player.setHealth(maxHealth(player));
        }
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setFireTicks(0);
        player.setFallDistance(0f);
        if (settings.respawnProtectionSeconds > 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE,
                    settings.respawnProtectionSeconds * 20, 4, false, true, true));
        }
        plugin.messages().send(player, "respawn.done");
    }

    private void restorePlayer(Player player, Location lobby) {
        Settings settings = plugin.settings();
        clearDownEffects(player);
        uncrown(player);
        for (PotionEffect effect : new ArrayList<>(player.getActivePotionEffects())) {
            player.removePotionEffect(effect.getType());
        }
        resetMaxHealth(player);
        if (!player.isDead()) {
            player.setHealth(maxHealth(player));
        }
        player.setGameMode(settings.endGameMode);
        player.setFireTicks(0);
        if (settings.teleportToLobbyOnEnd && lobby != null) {
            player.teleport(lobby);
        }
    }

    void handleJoin(Player player) {
        if (phase == Phase.IDLE) {
            dropStrayCrown(player);
            return;
        }
        plugin.hud().attach(player);
        Settings settings = plugin.settings();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            if (settings.autoSpectateNonParticipants) {
                makeSpectator(player, true);
            }
            return;
        }
        MemberRuntime runtime = clan.runtime(player.getUniqueId());
        if (runtime == null) {
            makeSpectator(player, true);
            return;
        }
        runtime.graceDeadlineMillis = 0;
        if (runtime.state == MemberState.ELIMINATED) {
            clearDownEffects(player);
            uncrown(player);
            makeSpectator(player, false);
            return;
        }
        if (!runtime.prepared) {
            prepareMember(player, clan);
            return;
        }
        if (runtime.state == MemberState.DOWNED) {
            applyDownVisuals(player);
        }
        if (!player.getUniqueId().equals(clan.king())) {
            uncrown(player);
        }
    }

    void handleQuit(Player player) {
        if (phase != Phase.PVP) {
            return;
        }
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            return;
        }
        MemberRuntime runtime = clan.runtime(player.getUniqueId());
        if (runtime != null && runtime.state == MemberState.ALIVE) {
            runtime.graceDeadlineMillis = System.currentTimeMillis() + Math.max(1, plugin.settings().disconnectGraceSeconds) * 1000L;
        }
    }

    boolean isParticipant(Player player) {
        return plugin.clans().getClanOf(player.getUniqueId()) != null;
    }

    boolean isDowned(Player player) {
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            return false;
        }
        MemberRuntime runtime = clan.runtime(player.getUniqueId());
        return runtime != null && runtime.state == MemberState.DOWNED;
    }

    // build rules

    boolean isBuildBlocked(Player player, Block block) {
        if (phase == Phase.IDLE || player.hasPermission("clanwar.bypass.build")) {
            return false;
        }
        Settings settings = plugin.settings();
        Clan own = plugin.clans().getClanOf(player.getUniqueId());
        boolean beforePvp = phase == Phase.GRIND || phase == Phase.VOTING;
        for (Clan clan : plugin.clans().all()) {
            Point core = clan.core();
            if (core == null || !core.worldName().equals(block.getWorld().getName())) {
                continue;
            }
            double deltaX = block.getX() - core.blockX();
            double deltaY = block.getY() - core.blockY();
            double deltaZ = block.getZ() - core.blockZ();
            if (clan.coreAlive() && settings.coreNoBuildRadius > 0) {
                double radius = settings.coreNoBuildRadius;
                if (deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ <= radius * radius) {
                    return true;
                }
            }
            if (beforePvp && settings.protectIslandsBeforePvp && clan != own && settings.islandRadius > 0) {
                double radius = settings.islandRadius;
                if (deltaX * deltaX + deltaZ * deltaZ <= radius * radius) {
                    return true;
                }
            }
        }
        return false;
    }

    // core

    // hitcore function
    void hitCore(Player attacker, Clan target) {
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        if (!isPvpOpen()) {
            messages.actionBar(attacker, "core.not-open");
            return;
        }
        Clan attackerClan = plugin.clans().getClanOf(attacker.getUniqueId());
        if (attackerClan == null) {
            return;
        }
        MemberRuntime runtime = attackerClan.runtime(attacker.getUniqueId());
        if (runtime == null || runtime.state != MemberState.ALIVE) {
            return;
        }
        if (attackerClan == target && !settings.coreOwnClanCanHit) {
            messages.actionBar(attacker, "core.own");
            return;
        }
        long now = System.currentTimeMillis();
        Long last = lastCoreHit.get(attacker.getUniqueId());
        if (last != null && now - last < settings.coreHitCooldownMillis) {
            return;
        }
        lastCoreHit.put(attacker.getUniqueId(), now);
        double damage = settings.coreHitDamage * settings.toolMultiplier(attacker.getInventory().getItemInMainHand().getType());
        Point point = target.core();
        Location coreLocation = point != null ? point.toLocation() : null;
        if (coreLocation != null && coreLocation.getWorld() != null) {
            World world = coreLocation.getWorld();
            world.spawnParticle(Particle.CRIT, coreLocation.clone().add(0.5, 0.6, 0.5), 12, 0.35, 0.35, 0.35, 0.1);
            Text.playAt(world, coreLocation.getX() + 0.5, coreLocation.getY() + 0.5, coreLocation.getZ() + 0.5, settings.sound("core-hit"));
        }
        damageCore(target, damage, attacker);
    }

    void damageCore(Clan clan, double amount, Player source) {
        if (!clan.coreAlive()) {
            return;
        }
        if (plugin.cores().applyDamage(clan, amount)) {
            onCoreDestroyed(clan, source);
        }
    }

    private void onCoreDestroyed(Clan clan, Player destroyer) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        clan.coreAlive(false);
        clan.coreHealth(0.0);
        Point point = clan.core();
        Location location = point != null ? point.toLocation() : null;
        plugin.cores().destroyVisuals(clan);
        if (location != null && location.getWorld() != null) {
            World world = location.getWorld();
            world.spawnParticle(Particle.EXPLOSION_EMITTER, location.clone().add(0.5, 0.5, 0.5), 3);
            Text.playAt(world, location.getX() + 0.5, location.getY() + 0.5, location.getZ() + 0.5, settings.sound("core-destroyed"));
        }
        Clan destroyerClan = destroyer != null ? plugin.clans().getClanOf(destroyer.getUniqueId()) : null;
        messages.broadcast("core.destroyed", Text.clan(clan), Text.clan(destroyerClan, "destroyer"),
                Placeholder.unparsed("destroyer", destroyer != null ? destroyer.getName() : "?"));
        for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
            MemberRuntime runtime = entry.getValue();
            if (runtime.state == MemberState.RESPAWNING) {
                runtime.state = MemberState.ELIMINATED;
            }
            Player member = Bukkit.getPlayer(entry.getKey());
            if (member != null) {
                member.showTitle(Title.title(messages.parse("core.lost-title"), messages.parse("core.lost-subtitle")));
            }
        }
        plugin.cutscenes().play("core-destroyed", new CutsceneContext(clan, clan.core(), null), null);
        if (phase == Phase.PVP) {
            checkClanElimination(clan);
            checkWin();
        }
        plugin.hud().update();
    }

    // deaths and downs

    void handleDamage(EntityDamageEvent event) {
        Settings settings = plugin.settings();
        if (!settings.downEnabled || phase == Phase.IDLE || phase == Phase.ENDING) {
            return;
        }
        if (settings.downOnlyInPvp && phase != Phase.PVP) {
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        if (settings.downSkipCauses.contains(event.getCause())) {
            return;
        }
        UUID victimId = victim.getUniqueId();
        Clan clan = plugin.clans().getClanOf(victimId);
        if (clan == null) {
            return;
        }
        MemberRuntime runtime = clan.runtime(victimId);
        if (runtime == null || runtime.state != MemberState.ALIVE) {
            return;
        }
        if (victim.getHealth() - event.getFinalDamage() > 0.0) {
            return;
        }
        if (settings.downRequireAliveTeammate && !hasReviver(clan, victimId)) {
            return;
        }
        event.setCancelled(true);
        Player attacker = event instanceof EntityDamageByEntityEvent byEntity ? attackerOf(byEntity.getDamager()) : null;
        enterDown(clan, victim, runtime, attacker);
    }

    private boolean hasReviver(Clan clan, UUID victimId) {
        for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
            if (entry.getKey().equals(victimId) || entry.getValue().state != MemberState.ALIVE) {
                continue;
            }
            Player teammate = Bukkit.getPlayer(entry.getKey());
            if (teammate != null && !teammate.isDead()) {
                return true;
            }
        }
        return false;
    }

    private void enterDown(Clan clan, Player victim, MemberRuntime runtime, Player attacker) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        runtime.state = MemberState.DOWNED;
        runtime.downUntilMillis = System.currentTimeMillis() + settings.downBleedOutSeconds * 1000L;
        runtime.reviveSeconds = 0;
        runtime.lastAttacker = attacker != null ? attacker.getUniqueId() : null;
        victim.setHealth(Math.min(maxHealth(victim), settings.downHealth));
        victim.setFireTicks(0);
        applyDownEffects(victim);
        applyDownVisuals(victim);
        victim.setSprinting(false);
        victim.showTitle(Title.title(messages.parse("down.title"), messages.parse("down.subtitle")));
        Text.play(victim, settings.sound("down"));
        Location location = victim.getLocation();
        for (UUID memberId : clan.members().keySet()) {
            if (memberId.equals(victim.getUniqueId())) {
                continue;
            }
            MemberRuntime other = clan.runtime(memberId);
            Player teammate = Bukkit.getPlayer(memberId);
            if (teammate != null && other != null && other.state != MemberState.ELIMINATED) {
                messages.send(teammate, "down.team-alert",
                        Placeholder.unparsed("player", victim.getName()),
                        Placeholder.unparsed("x", String.valueOf(location.getBlockX())),
                        Placeholder.unparsed("y", String.valueOf(location.getBlockY())),
                        Placeholder.unparsed("z", String.valueOf(location.getBlockZ())));
            }
        }
        Clan attackerClan = attacker != null ? plugin.clans().getClanOf(attacker.getUniqueId()) : null;
        Component feed = attacker != null
                ? messages.parse("kill-feed.down-by", Text.clan(clan, "victim"), Text.clan(attackerClan, "killer"),
                        Placeholder.unparsed("victim", victim.getName()), Placeholder.unparsed("killer", attacker.getName()))
                : messages.parse("kill-feed.down", Text.clan(clan, "victim"), Placeholder.unparsed("victim", victim.getName()));
        postFeed(feed);
    }

    private void applyDownEffects(Player player) {
        Settings settings = plugin.settings();
        int ticks = (settings.downBleedOutSeconds + 30) * 20;
        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks,
                Math.max(1, settings.downSlownessAmplifier), false, false, false));
        if (settings.downNoJump) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 200, false, false, false));
        }
    }

   // force down

    private final Map<UUID, Location> crawlBlocks = new HashMap<>();
    private BukkitTask crawlTask;

    private void startCrawl(Player player) {
        crawlBlocks.putIfAbsent(player.getUniqueId(), null);
        if (crawlTask == null) {
            crawlTask = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickCrawl, 1L, 2L);
        }
    }

    private void stopCrawl(Player player) {
        if (!crawlBlocks.containsKey(player.getUniqueId())) {
            return;
        }
        Location old = crawlBlocks.remove(player.getUniqueId());
        if (old != null) {
            player.sendBlockChange(old, old.getBlock().getBlockData());
        }
    }

    private void tickCrawl() {
        Iterator<Map.Entry<UUID, Location>> iterator = crawlBlocks.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Location> entry = iterator.next();
            Player player = Bukkit.getPlayer(entry.getKey());
            Location old = entry.getValue();
            if (player == null || !isDowned(player)) {
                if (player != null && old != null) {
                    player.sendBlockChange(old, old.getBlock().getBlockData());
                }
                iterator.remove();
                continue;
            }
            Location above = player.getLocation().getBlock().getRelative(0, 1, 0).getLocation();
            if (old != null && !(old.getBlockX() == above.getBlockX() && old.getBlockY() == above.getBlockY()
                    && old.getBlockZ() == above.getBlockZ() && old.getWorld() == above.getWorld())) {
                player.sendBlockChange(old, old.getBlock().getBlockData());
                old = null;
            }
            if (above.getBlock().getType().isAir()) {
                player.sendBlockChange(above, Material.BARRIER.createBlockData());
                entry.setValue(above);
            } else {
                entry.setValue(null);
            }
        }
        if (crawlBlocks.isEmpty() && crawlTask != null) {
            crawlTask.cancel();
            crawlTask = null;
        }
    }

    /** The crown only gives its hearts while it is worn. */
    void syncKingHealth(Player player) {
        if (!isRunning()) {
            return;
        }
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null || !player.getUniqueId().equals(clan.king())) {
            return;
        }
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute == null) {
            return;
        }
        double target = isCrown(player.getInventory().getHelmet()) ? plugin.settings().kingMaxHealth : attribute.getDefaultValue();
        if (attribute.getBaseValue() == target) {
            return;
        }
        attribute.setBaseValue(target);
        if (!player.isDead() && player.getHealth() > attribute.getValue()) {
            player.setHealth(attribute.getValue());
        }
    }

    private void applyDownVisuals(Player player) {
        player.setPose(Pose.SWIMMING, true);
        startCrawl(player);
        if (plugin.settings().downGlowing) {
            player.setGlowing(true);
        }
    }

    private void clearDownEffects(Player player) {
        stopCrawl(player);
        player.removePotionEffect(PotionEffectType.SLOWNESS);
        player.removePotionEffect(PotionEffectType.JUMP_BOOST);
        player.setGlowing(false);
        player.setPose(Pose.STANDING, false);
    }

    private void processDowned(Clan clan, UUID uuid, MemberRuntime runtime, Player player, long now) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        if (player == null) {
            if (now >= runtime.downUntilMillis) {
                registerDeath(clan, uuid, clan.memberName(uuid), runtime, null, null);
            }
            return;
        }
        if (!player.hasPotionEffect(PotionEffectType.SLOWNESS)) {
            applyDownEffects(player);
        }
        Player reviver = findReviver(clan, uuid, player);
        if (reviver != null) {
            runtime.reviveSeconds++;
            if (settings.downPauseBleedWhileReviving) {
                runtime.downUntilMillis += 1000L;
            }
            if (runtime.reviveSeconds >= settings.downReviveSeconds) {
                revive(clan, player, runtime, reviver);
                return;
            }
            TagResolver progress = Placeholder.unparsed("progress", runtime.reviveSeconds + "/" + settings.downReviveSeconds);
            messages.actionBar(reviver, "down.reviving-other", Placeholder.unparsed("player", player.getName()), progress);
            messages.actionBar(player, "down.reviving-self", Placeholder.unparsed("player", reviver.getName()), progress);
            return;
        }
        runtime.reviveSeconds = 0;
        if (now >= runtime.downUntilMillis) {
            player.setHealth(0.0);
            return;
        }
        int secondsLeft = (int) Math.ceil((runtime.downUntilMillis - now) / 1000.0);
        messages.actionBar(player, "down.bleeding", Placeholder.unparsed("seconds", String.valueOf(secondsLeft)));
    }

    private Player findReviver(Clan clan, UUID downedId, Player downed) {
        double radius = plugin.settings().downReviveRadius;
        double radiusSquared = radius * radius;
        for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
            if (entry.getKey().equals(downedId) || entry.getValue().state != MemberState.ALIVE) {
                continue;
            }
            Player candidate = Bukkit.getPlayer(entry.getKey());
            if (candidate == null || !candidate.isSneaking() || candidate.isDead()) {
                continue;
            }
            if (!candidate.getWorld().equals(downed.getWorld())) {
                continue;
            }
            if (candidate.getLocation().distanceSquared(downed.getLocation()) <= radiusSquared) {
                return candidate;
            }
        }
        return null;
    }

    private void revive(Clan clan, Player player, MemberRuntime runtime, Player reviver) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        runtime.state = MemberState.ALIVE;
        runtime.reviveSeconds = 0;
        runtime.downUntilMillis = 0;
        runtime.lastAttacker = null;
        clearDownEffects(player);
        player.setHealth(Math.min(maxHealth(player), settings.downReviveHealth));
        Text.play(player, settings.sound("revived"));
        String reviverName = reviver != null ? reviver.getName() : "?";
        for (UUID memberId : clan.members().keySet()) {
            Player member = Bukkit.getPlayer(memberId);
            if (member != null) {
                messages.send(member, "down.revived", Placeholder.unparsed("player", player.getName()),
                        Placeholder.unparsed("reviver", reviverName));
            }
        }
        plugin.hud().update();
    }

    void handleDeath(PlayerDeathEvent event) {
        if (phase == Phase.IDLE || phase == Phase.ENDING) {
            return;
        }
        Player victim = event.getEntity();
        UUID victimId = victim.getUniqueId();
        Clan clan = plugin.clans().getClanOf(victimId);
        if (clan == null) {
            return;
        }
        MemberRuntime runtime = clan.runtime(victimId);
        if (runtime == null || (runtime.state != MemberState.ALIVE && runtime.state != MemberState.DOWNED)) {
            return;
        }
        if (plugin.settings().keepInventory) {
            event.setKeepInventory(true);
            event.setKeepLevel(true);
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
        event.getDrops().removeIf(this::isCrown);
        event.deathMessage(null);
        registerDeath(clan, victimId, victim.getName(), runtime, victim.getKiller(), victim.getLocation());
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Player dead = Bukkit.getPlayer(victimId);
            if (dead != null && dead.isDead()) {
                dead.spigot().respawn();
            }
        }, 2L);
    }

    private void registerDeath(Clan clan, UUID victimId, String victimName, MemberRuntime runtime,
                               Player killerHint, Location deathLocation) {
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        runtime.deaths++;
        runtime.deathPoint = Point.of(deathLocation);
        plugin.heads().drop(victimId, victimName, deathLocation);
        Player killer = killerHint;
        if (killer == null && runtime.lastAttacker != null) {
            killer = Bukkit.getPlayer(runtime.lastAttacker);
        }
        runtime.lastAttacker = null;
        runtime.reviveSeconds = 0;
        Clan killerClan = killer != null ? plugin.clans().getClanOf(killer.getUniqueId()) : null;
        if (killer != null && killerClan != null && killerClan != clan) {
            MemberRuntime killerRuntime = killerClan.runtime(killer.getUniqueId());
            if (killerRuntime != null) {
                killerRuntime.kills++;
            }
            killerClan.kills(killerClan.kills() + 1);
        }
        Component feed;
        if (killer != null && !killer.getUniqueId().equals(victimId)) {
            feed = messages.parse("kill-feed.player", Text.clan(clan, "victim"), Text.clan(killerClan, "killer"),
                    Placeholder.unparsed("victim", victimName), Placeholder.unparsed("killer", killer.getName()));
        } else {
            feed = messages.parse("kill-feed.other", Text.clan(clan, "victim"), Placeholder.unparsed("victim", victimName));
        }
        postFeed(feed);

        boolean wasKing = victimId.equals(clan.king());
        boolean respawnAllowed = clan.coreAlive() && !(wasKing && !settings.kingCanRespawn);
        Player victimPlayer = Bukkit.getPlayer(victimId);
        if (respawnAllowed) {
            runtime.state = MemberState.RESPAWNING;
            runtime.respawnAtMillis = System.currentTimeMillis() + settings.respawnDelaySeconds * 1000L;
            if (victimPlayer != null) {
                messages.send(victimPlayer, "death.respawning", Placeholder.unparsed("seconds", String.valueOf(settings.respawnDelaySeconds)));
            }
        } else {
            runtime.state = MemberState.ELIMINATED;
            if (victimPlayer != null) {
                messages.send(victimPlayer, "death.eliminated");
            }
        }
        Phase phaseBefore = phase;
        if (wasKing && phase == Phase.PVP) {
            onKingKilled(clan, killer, deathLocation);
        }
        if (phase == Phase.PVP) {
            checkClanElimination(clan);
            checkWin();
        }
        if (runtime.state == MemberState.ELIMINATED) {
            strikeLightning(clan, deathLocation, phaseBefore);
        }
        plugin.hud().update();
    }

    private void postFeed(Component feed) {
        Settings settings = plugin.settings();
        if (settings.killFeedChat) {
            Bukkit.getServer().sendMessage(feed);
        }
        if (settings.killFeedActionBar) {
            Bukkit.getServer().sendActionBar(feed);
            int repeats = Math.max(0, (settings.killFeedActionBarSeconds - 3 + 1) / 2);
            final long serial = ++feedSerial;
            for (int index = 1; index <= repeats; index++) {
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (serial == feedSerial) {
                        Bukkit.getServer().sendActionBar(feed);
                    }
                }, 40L * index);
            }
        }
    }

    private void strikeLightning(Clan clan, Location location, Phase phaseBefore) {
        if (location == null || location.getWorld() == null) {
            return;
        }
        Settings settings = plugin.settings();
        int strikes = settings.lightningFinalDeath;
        if (clan.eliminated()) {
            strikes = Math.max(strikes, settings.lightningClanEliminated);
        }
        if (phaseBefore == Phase.PVP && phase == Phase.ENDING) {
            strikes = Math.max(strikes, settings.lightningWinningKill);
        }
        World world = location.getWorld();
        Location strikeAt = location.clone();
        for (int index = 0; index < strikes; index++) {
            long delay = (long) index * settings.lightningIntervalTicks;
            if (delay == 0L) {
                world.strikeLightningEffect(strikeAt);
            } else {
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> world.strikeLightningEffect(strikeAt), delay);
            }
        }
    }

    void handleRespawn(PlayerRespawnEvent event) {
        if (phase == Phase.IDLE) {
            return;
        }
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        Clan clan = plugin.clans().getClanOf(uuid);
        if (clan == null) {
            return;
        }
        MemberRuntime runtime = clan.runtime(uuid);
        if (runtime == null) {
            return;
        }
        if (runtime.state == MemberState.ALIVE) {
            Location spawn = plugin.beacons().respawnFor(clan);
            if (spawn == null) {
                spawn = spawnLocation(clan);
            }
            if (spawn != null) {
                event.setRespawnLocation(spawn);
            }
            return;
        }
        Location target = null;
        if (plugin.settings().spectateAtDeathLocation && runtime.deathPoint != null) {
            target = runtime.deathPoint.toLocation();
            if (target != null && target.getWorld() != null && target.getY() < target.getWorld().getMinHeight() + 2) {
                target = null;
            }
        }
        if (target == null && plugin.clans().spectator() != null) {
            target = plugin.clans().spectator().toLocation();
        }
        if (target == null) {
            target = spawnLocation(clan);
        }
        if (target != null) {
            event.setRespawnLocation(target);
        }
        managedSpectators.add(uuid);
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Player respawned = Bukkit.getPlayer(uuid);
            if (respawned != null && respawned.isOnline()) {
                respawned.setGameMode(GameMode.SPECTATOR);
            }
        });
    }

    // kings

    boolean isCrown(ItemStack item) {
        if (item == null || item.getType() != plugin.settings().crownMaterial) {
            return false;
        }
        ItemMeta meta = item.getItemMeta();
        return meta != null && meta.getPersistentDataContainer().has(crownKey, PersistentDataType.BYTE);
    }

    private ItemStack createCrown(Clan clan) {
        ItemStack item = new ItemStack(plugin.settings().crownMaterial);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        Messages messages = plugin.messages();
        meta.displayName(messages.parse("king.crown-name", Text.clan(clan))
                .decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (Component line : messages.parseList("king.crown-lore", Text.clan(clan))) {
            lore.add(line.decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        meta.setUnbreakable(true);
        Settings settings = plugin.settings();
        ItemModels.apply(meta, settings.crownItemModel, settings.crownCustomModelData);
        if (settings.crownRenderOnHead) {
            try {
                EquippableComponent equippable = meta.getEquippable();
                equippable.setSlot(EquipmentSlot.HEAD);
                equippable.setModel(null);
                meta.setEquippable(equippable);
            } catch (RuntimeException exception) {
                plugin.getLogger().warning("Could not strip the armor model from the crown, set king.crown.render-on-head to false: " + exception.getMessage());
            }
        }
        meta.getPersistentDataContainer().set(crownKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private void crown(Clan clan, Player player) {
        Settings settings = plugin.settings();
        PlayerInventory inventory = player.getInventory();
        ItemStack old = inventory.getHelmet();
        if (old != null && !old.getType().isAir() && !isCrown(old)) {
            Map<Integer, ItemStack> leftovers = inventory.addItem(old);
            for (ItemStack leftover : leftovers.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), leftover);
            }
        }
        removeCrowns(player);
        inventory.setHelmet(createCrown(clan));
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null) {
            attribute.setBaseValue(settings.kingMaxHealth);
            player.setHealth(Math.min(attribute.getValue(), settings.kingMaxHealth));
        }
    }

    private void uncrown(Player player) {
        removeCrowns(player);
        AttributeInstance attribute = player.getAttribute(Attribute.MAX_HEALTH);
        if (attribute != null && attribute.getBaseValue() != attribute.getDefaultValue()) {
            attribute.setBaseValue(attribute.getDefaultValue());
            if (!player.isDead() && player.getHealth() > attribute.getValue()) {
                player.setHealth(attribute.getValue());
            }
        }
    }

    private boolean removeCrowns(Player player) {
        boolean found = false;
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (isCrown(contents[slot])) {
                inventory.setItem(slot, null);
                found = true;
            }
        }
        if (isCrown(player.getItemOnCursor())) {
            player.setItemOnCursor(null);
            found = true;
        }
        return found;
    }

    // crown debu
    private void dropStrayCrown(Player player) {
        plugin.heads().strip(player);
        plugin.beacons().strip(player);
        if (removeCrowns(player)) {
            resetMaxHealth(player);
            if (!player.isDead() && player.getHealth() > maxHealth(player)) {
                player.setHealth(maxHealth(player));
            }
        }
    }

    private void assignKing(Clan clan, UUID uuid) {
        UUID previous = clan.king();
        if (previous != null && !previous.equals(uuid)) {
            Player old = Bukkit.getPlayer(previous);
            if (old != null) {
                uncrown(old);
            }
        }
        clan.king(uuid);
        Player kingPlayer = Bukkit.getPlayer(uuid);
        MemberRuntime runtime = clan.runtime(uuid);
        if (kingPlayer != null && runtime != null && runtime.state == MemberState.ALIVE) {
            crown(clan, kingPlayer);
        }
        plugin.messages().broadcast("king.crowned", Text.clan(clan), Placeholder.unparsed("king", clan.memberName(uuid)));
        Text.play(Bukkit.getServer(), plugin.settings().sound("king-crowned"));
    }

    private boolean isAliveOnline(Clan clan, UUID uuid) {
        MemberRuntime runtime = clan.runtime(uuid);
        return runtime != null && runtime.state == MemberState.ALIVE && Bukkit.getPlayer(uuid) != null;
    }

    private void promoteBackupKing(Clan clan) {
        UUID previous = clan.king();
        UUID next = null;
        UUID leader = clan.leader();
        if (leader != null && !leader.equals(previous) && isAliveOnline(clan, leader)) {
            next = leader;
        } else {
            for (UUID memberId : clan.members().keySet()) {
                if (!memberId.equals(previous) && isAliveOnline(clan, memberId)) {
                    next = memberId;
                    break;
                }
            }
        }
        if (next == null) {
            clan.king(null);
            plugin.messages().broadcast("king.none", Text.clan(clan));
            return;
        }
        assignKing(clan, next);
    }

    private void onKingKilled(Clan clan, Player killer, Location location) {
        Settings settings = plugin.settings();
        UUID kingId = clan.king();
        plugin.messages().broadcast("king.killed", Text.clan(clan),
                Placeholder.unparsed("king", kingId != null ? clan.memberName(kingId) : "?"),
                Placeholder.unparsed("killer", killer != null ? killer.getName() : "?"));
        Text.play(Bukkit.getServer(), settings.sound("king-killed"));
        plugin.cutscenes().play("king-killed", new CutsceneContext(clan, Point.of(location), null), null);
        if (clan.coreAlive()) {
            double damage = clan.coreMaxHealth() * settings.kingCoreDamagePercent / 100.0;
            if (damage > 0.0) {
                damageCore(clan, damage, killer);
            }
        } else if (settings.kingDeathEliminatesClanWithoutCore) {
            eliminateClan(clan);
        }
    }

    // elimination and win

    private void checkClanElimination(Clan clan) {
        if (clan.eliminated() || phase != Phase.PVP) {
            return;
        }
        for (MemberRuntime runtime : clan.runtimeMap().values()) {
            if (runtime.state != MemberState.ELIMINATED) {
                return;
            }
        }
        markEliminated(clan);
    }

    private void markEliminated(Clan clan) {
        if (clan.eliminated()) {
            return;
        }
        clan.eliminated(true);
        eliminationOrder.add(clan);
        if (clan.coreAlive()) {
            clan.coreAlive(false);
            clan.coreHealth(0.0);
            plugin.cores().destroyVisuals(clan);
        }
        plugin.messages().broadcast("clan.eliminated", Text.clan(clan));
        Text.play(Bukkit.getServer(), plugin.settings().sound("clan-eliminated"));
        plugin.cutscenes().play("clan-eliminated", new CutsceneContext(clan, clan.core(), null), null);
        plugin.hud().update();
    }

    private void eliminateClan(Clan clan) {
        for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
            entry.getValue().state = MemberState.ELIMINATED;
            Player member = Bukkit.getPlayer(entry.getKey());
            if (member != null && !member.isDead()) {
                clearDownEffects(member);
                uncrown(member);
                makeSpectator(member, false);
            }
        }
        markEliminated(clan);
        checkWin();
    }

    private void checkWin() {
        if (phase != Phase.PVP || plugin.clans().all().size() < 2) {
            return;
        }
        List<Clan> remaining = new ArrayList<>();
        for (Clan clan : plugin.clans().all()) {
            if (!clan.eliminated()) {
                remaining.add(clan);
            }
        }
        if (remaining.size() > 1) {
            return;
        }
        Clan champion = remaining.size() == 1
                ? remaining.get(0)
                : (eliminationOrder.isEmpty() ? null : eliminationOrder.get(eliminationOrder.size() - 1));
        endGame(champion);
    }

    private void resolveTimeout() {
        Clan best = null;
        for (Clan clan : plugin.clans().all()) {
            if (clan.eliminated()) {
                continue;
            }
            if (best == null || isBetter(clan, best)) {
                best = clan;
            }
        }
        plugin.messages().broadcast("pvp.time-up");
        endGame(best);
    }

    private boolean isBetter(Clan candidate, Clan current) {
        if (candidate.coreHealth() != current.coreHealth()) {
            return candidate.coreHealth() > current.coreHealth();
        }
        if (candidate.membersInGame() != current.membersInGame()) {
            return candidate.membersInGame() > current.membersInGame();
        }
        return candidate.kills() > current.kills();
    }

    private void endGame(Clan champion) {
        if (phase == Phase.ENDING || phase == Phase.IDLE) {
            return;
        }
        Settings settings = plugin.settings();
        Messages messages = plugin.messages();
        winner = champion;
        phase = Phase.ENDING;
        secondsRemaining = settings.endingSeconds;
        phaseTotalSeconds = Math.max(1, settings.endingSeconds);
        plugin.votes().close();
        Text.play(Bukkit.getServer(), settings.sound("winner"));
        if (champion != null) {
            StringBuilder names = new StringBuilder();
            for (String name : champion.members().values()) {
                if (names.length() > 0) {
                    names.append(", ");
                }
                names.append(name);
            }
            messages.broadcast("winner.chat", Text.clan(champion),
                    Placeholder.unparsed("players", names.toString()),
                    Placeholder.unparsed("kills", String.valueOf(champion.kills())));
            broadcastTitle("winner.title", "winner.subtitle", Text.clan(champion));
            announceTopKiller();
            if (settings.fireworksEnabled) {
                startFireworks(champion);
            }
            runWinnerCommands(champion);
        } else {
            messages.broadcast("winner.none");
        }
        plugin.cutscenes().play("winner",
                new CutsceneContext(champion, champion != null ? champion.core() : null, null), null);
        plugin.hud().update();
    }

    private void announceTopKiller() {
        Clan topClan = null;
        UUID topPlayer = null;
        int topKills = 0;
        for (Clan clan : plugin.clans().all()) {
            for (Map.Entry<UUID, MemberRuntime> entry : clan.runtimeMap().entrySet()) {
                if (entry.getValue().kills > topKills) {
                    topKills = entry.getValue().kills;
                    topClan = clan;
                    topPlayer = entry.getKey();
                }
            }
        }
        if (topClan != null) {
            plugin.messages().broadcast("winner.top-killer", Text.clan(topClan),
                    Placeholder.unparsed("player", topClan.memberName(topPlayer)),
                    Placeholder.unparsed("kills", String.valueOf(topKills)));
        }
    }

    private void startFireworks(Clan champion) {
        if (fireworkTask != null) {
            fireworkTask.cancel();
        }
        int totalRuns = Math.max(1, plugin.settings().fireworkSeconds * 2);
        TextColor textColor = Text.color(champion.color());
        Color color = Color.fromRGB(textColor.red(), textColor.green(), textColor.blue());
        fireworkTask = new BukkitRunnable() {
            private int runs;

            @Override
            public void run() {
                runs++;
                List<UUID> ids = new ArrayList<>(champion.members().keySet());
                int limit = Math.min(ids.size(), 24);
                for (int index = 0; index < limit; index++) {
                    Player member = Bukkit.getPlayer(ids.get((runs * limit + index) % ids.size()));
                    if (member != null) {
                        spawnFirework(member.getLocation(), color);
                    }
                }
                if (runs >= totalRuns) {
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 10L);
    }

    private void spawnFirework(Location location, Color color) {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        world.spawn(location, Firework.class, firework -> {
            FireworkMeta meta = firework.getFireworkMeta();
            meta.addEffect(FireworkEffect.builder()
                    .with(FireworkEffect.Type.BALL_LARGE).withColor(color).withFade(Color.WHITE).flicker(true).build());
            meta.setPower(1);
            firework.setFireworkMeta(meta);
        });
    }

    private void runWinnerCommands(Clan champion) {
        Settings settings = plugin.settings();
        for (String command : settings.winnerCommands) {
            dispatch(command.replace("%clan%", champion.displayName()).replace("%clan_id%", champion.id()));
        }
        for (String template : settings.winnerMemberCommands) {
            for (String memberName : champion.members().values()) {
                dispatch(template.replace("%player%", memberName)
                        .replace("%clan%", champion.displayName()).replace("%clan_id%", champion.id()));
            }
        }
    }

    private void dispatch(String command) {
        String cleaned = command.startsWith("/") ? command.substring(1) : command;
        if (!cleaned.isBlank()) {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cleaned);
        }
    }

    // event end
    void reset() {
        Settings settings = plugin.settings();
        if (secondTask != null) {
            secondTask.cancel();
            secondTask = null;
        }
        if (fireworkTask != null) {
            fireworkTask.cancel();
            fireworkTask = null;
        }
        plugin.cutscenes().stopAll();
        plugin.votes().close();
        plugin.votes().clear();
        plugin.loot().clearAll();
        plugin.cores().removeAll();
        plugin.heads().clearAll();
        plugin.beacons().clearAll();
        if (crawlTask != null) {
            crawlTask.cancel();
            crawlTask = null;
        }
        Point lobbyPoint = plugin.clans().lobby();
        Location lobby = lobbyPoint != null ? lobbyPoint.toLocation() : null;
        for (Player player : Bukkit.getOnlinePlayers()) {
            boolean involved = plugin.clans().getClanOf(player.getUniqueId()) != null
                    || managedSpectators.contains(player.getUniqueId());
            if (involved) {
                restorePlayer(player, lobby);
            }
        }
        plugin.hud().stop();
        for (Clan clan : plugin.clans().all()) {
            clan.resetRuntime(settings.coreMaxHealth);
        }
        eliminationOrder.clear();
        lastCoreHit.clear();
        managedSpectators.clear();
        winner = null;
        paused = false;
        phase = Phase.IDLE;
        secondsRemaining = -1;
    }

    // admin actions

    void skip(CommandSender sender) {
        if (phase == Phase.IDLE) {
            plugin.messages().send(sender, "error.not-running");
            return;
        }
        advancePhase();
        if (phase != Phase.IDLE) {
            plugin.messages().send(sender, "game.skipped");
        }
    }

    void jump(CommandSender sender, String name) {
        Messages messages = plugin.messages();
        if (phase == Phase.IDLE || phase == Phase.ENDING) {
            messages.send(sender, "error.not-running");
            return;
        }
        Phase target;
        try {
            target = Phase.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            messages.send(sender, "error.unknown-phase");
            return;
        }
        if (target == Phase.IDLE || target == Phase.ENDING) {
            messages.send(sender, "error.unknown-phase");
            return;
        }
        if (phase == Phase.PVP && target != Phase.PVP) {
            messages.send(sender, "error.cannot-go-back");
            return;
        }
        if (phase == Phase.GRIND && target == Phase.PVP) {
            plugin.votes().open();
            finishVoting();
        } else if (phase == Phase.VOTING && target == Phase.PVP) {
            finishVoting();
        } else if (phase == Phase.VOTING && target == Phase.GRIND) {
            plugin.votes().close();
            plugin.votes().clear();
        }
        beginPhase(target);
        messages.send(sender, "game.jumped", Placeholder.unparsed("phase", target.name().toLowerCase(Locale.ROOT)));
    }

    void setPaused(CommandSender sender, boolean value) {
        if (phase == Phase.IDLE) {
            plugin.messages().send(sender, "error.not-running");
            return;
        }
        paused = value;
        plugin.messages().broadcast(value ? "game.paused" : "game.resumed");
        plugin.hud().update();
    }

    void adjustTime(CommandSender sender, boolean absolute, int seconds) {
        if (phase == Phase.IDLE) {
            plugin.messages().send(sender, "error.not-running");
            return;
        }
        if (absolute || secondsRemaining < 0) {
            secondsRemaining = Math.max(1, seconds);
        } else {
            secondsRemaining = Math.max(1, secondsRemaining + seconds);
        }
        phaseTotalSeconds = Math.max(phaseTotalSeconds, secondsRemaining);
        plugin.messages().send(sender, "game.time-set", Placeholder.unparsed("time", Text.time(secondsRemaining)));
        plugin.hud().update();
    }

    void setKing(CommandSender sender, Clan clan, Player target) {
        Messages messages = plugin.messages();
        if (phase == Phase.IDLE) {
            messages.send(sender, "error.not-running");
            return;
        }
        if (!clan.members().containsKey(target.getUniqueId())) {
            messages.send(sender, "error.not-in-clan", Text.clan(clan), Placeholder.unparsed("player", target.getName()));
            return;
        }
        assignKing(clan, target.getUniqueId());
    }

    void reviveAdmin(CommandSender sender, Player target) {
        Messages messages = plugin.messages();
        if (phase == Phase.IDLE) {
            messages.send(sender, "error.not-running");
            return;
        }
        Clan clan = plugin.clans().getClanOf(target.getUniqueId());
        MemberRuntime runtime = clan != null ? clan.runtime(target.getUniqueId()) : null;
        if (clan == null || runtime == null) {
            messages.send(sender, "error.not-participant", Placeholder.unparsed("player", target.getName()));
            return;
        }
        if (target.isDead()) {
            messages.send(sender, "error.player-dead", Placeholder.unparsed("player", target.getName()));
            return;
        }
        if (clan.eliminated()) {
            clan.eliminated(false);
            eliminationOrder.remove(clan);
        }
        if (runtime.state == MemberState.DOWNED) {
            revive(clan, target, runtime, null);
        } else {
            respawnMember(clan, target, runtime);
        }
        messages.send(sender, "admin.revived", Placeholder.unparsed("player", target.getName()));
    }

    void eliminatePlayerAdmin(CommandSender sender, Player target) {
        Messages messages = plugin.messages();
        if (phase == Phase.IDLE) {
            messages.send(sender, "error.not-running");
            return;
        }
        Clan clan = plugin.clans().getClanOf(target.getUniqueId());
        MemberRuntime runtime = clan != null ? clan.runtime(target.getUniqueId()) : null;
        if (clan == null || runtime == null) {
            messages.send(sender, "error.not-participant", Placeholder.unparsed("player", target.getName()));
            return;
        }
        runtime.state = MemberState.ELIMINATED;
        if (!target.isDead()) {
            clearDownEffects(target);
            uncrown(target);
            makeSpectator(target, false);
        }
        if (phase == Phase.PVP) {
            checkClanElimination(clan);
            checkWin();
        }
        messages.send(sender, "admin.eliminated-player", Placeholder.unparsed("player", target.getName()));
    }

    void eliminateClanAdmin(CommandSender sender, Clan clan) {
        if (phase == Phase.IDLE) {
            plugin.messages().send(sender, "error.not-running");
            return;
        }
        eliminateClan(clan);
        plugin.messages().send(sender, "admin.eliminated-clan", Text.clan(clan));
    }

    void coreAdmin(CommandSender sender, Clan clan, String action, double amount) {
        Messages messages = plugin.messages();
        if (phase == Phase.IDLE) {
            messages.send(sender, "error.not-running");
            return;
        }
        if (!clan.coreAlive()) {
            messages.send(sender, "error.core-destroyed", Text.clan(clan));
            return;
        }
        switch (action) {
            case "sethp" -> {
                plugin.cores().setHealth(clan, amount);
                if (clan.coreHealth() <= 0.0) {
                    onCoreDestroyed(clan, null);
                }
            }
            case "damage" -> damageCore(clan, amount, null);
            case "heal" -> plugin.cores().setHealth(clan, clan.coreHealth() + amount);
            case "destroy" -> {
                plugin.cores().setHealth(clan, 0.0);
                onCoreDestroyed(clan, null);
            }
            default -> {
                messages.send(sender, "error.core-action");
                return;
            }
        }
        messages.send(sender, "admin.core-updated", Text.clan(clan), Messages.number("hp", clan.coreHealth()));
    }

    List<Component> statusLines() {
        Messages messages = plugin.messages();
        List<Component> lines = new ArrayList<>();
        lines.add(messages.parse("status.header",
                Placeholder.parsed("phase", messages.raw("phase-name." + phase.name().toLowerCase(Locale.ROOT))),
                Placeholder.unparsed("time", Text.time(secondsRemaining)),
                Placeholder.unparsed("paused", paused ? "paused" : "running")));
        if (phase == Phase.IDLE) {
            return lines;
        }
        for (Clan clan : plugin.clans().all()) {
            UUID kingId = clan.king();
            lines.add(messages.parse(clan.eliminated() ? "status.clan-out" : "status.clan",
                    Text.clan(clan),
                    Messages.number("hp", clan.coreHealth()),
                    Messages.number("max", clan.coreMaxHealth()),
                    Placeholder.unparsed("players", String.valueOf(clan.membersInGame())),
                    Placeholder.unparsed("kills", String.valueOf(clan.kills())),
                    Placeholder.unparsed("king", kingId != null ? clan.memberName(kingId) : "-")));
        }
        return lines;
    }
}
