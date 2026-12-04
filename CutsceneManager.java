package com.untamed.clanwar;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

final class CutsceneManager {

    private record Shot(Location center, int ticks, double radius, double height, double revolutions,
                        double startAngle, List<Location> path, Component actionBar) {
    }

    private record ViewerState(GameMode gameMode, Location location, boolean allowFlight, boolean flying) {
    }

    private static final class Pending {
        final String key;
        final CutsceneContext context;
        final Runnable onFinish;
        final Collection<UUID> forcedViewers;
        final boolean blocking;

        Pending(String key, CutsceneContext context, Runnable onFinish, Collection<UUID> forcedViewers, boolean blocking) {
            this.key = key;
            this.context = context;
            this.onFinish = onFinish;
            this.forcedViewers = forcedViewers;
            this.blocking = blocking;
        }
    }

    private static final class Active {
        final Pending pending;
        final List<Shot> shots;
        final Map<UUID, ViewerState> viewers = new LinkedHashMap<>();
        int shotIndex;
        int tickInShot;

        Active(Pending pending, List<Shot> shots) {
            this.pending = pending;
            this.shots = shots;
        }
    }

    private final UntamedClanWar plugin;
    private final Deque<Pending> queue = new ArrayDeque<>();
    private Active active;
    private BukkitTask task;

    CutsceneManager(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    boolean isViewing(UUID uuid) {
        return active != null && active.viewers.containsKey(uuid);
    }

    boolean isBlockingBusy() {
        if (active != null && active.pending.blocking) {
            return true;
        }
        for (Pending pending : queue) {
            if (pending.blocking) {
                return true;
            }
        }
        return false;
    }

    void play(String key, CutsceneContext context, Runnable onFinish) {
        play(key, context, onFinish, null);
    }

    // forced
    void play(String key, CutsceneContext context, Runnable onFinish, Collection<Player> forcedViewers) {
        YamlConfiguration yaml = plugin.config();
        String base = "cutscenes." + key;
        boolean preview = forcedViewers != null;
        if (!preview && !yaml.getBoolean(base + ".enabled")) {
            runCallback(onFinish);
            return;
        }
        boolean blocking = !preview && yaml.getBoolean(base + ".blocking");
        int maxQueue = Math.max(1, yaml.getInt("cutscenes.max-queue"));
        if (!blocking && queue.size() >= maxQueue) {
            runCallback(onFinish);
            return;
        }
        Collection<UUID> forcedIds = null;
        if (preview) {
            forcedIds = new ArrayList<>();
            for (Player player : forcedViewers) {
                forcedIds.add(player.getUniqueId());
            }
        }
        queue.add(new Pending(key, context, onFinish, forcedIds, blocking));
        if (active == null) {
            startNext();
        }
    }

    // callack
    void skipCurrent() {
        if (active != null) {
            finish(active);
        }
    }

    void stopAll() {
        queue.clear();
        Active current = active;
        active = null;
        if (current != null) {
            for (UUID viewerId : new ArrayList<>(current.viewers.keySet())) {
                restore(current, viewerId);
            }
        }
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    void shutdown() {
        stopAll();
    }

    void handleQuit(Player player) {
        Active current = active;
        if (current != null && current.viewers.containsKey(player.getUniqueId())) {
            restore(current, player.getUniqueId());
        }
    }

    private void startNext() {
        while (active == null && !queue.isEmpty()) {
            Pending pending = queue.poll();
            Active candidate = prepare(pending);
            if (candidate == null) {
                runCallback(pending.onFinish);
                continue;
            }
            active = candidate;
        }
        if (active != null) {
            if (task == null) {
                task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
            }
        } else if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private Active prepare(Pending pending) {
        YamlConfiguration yaml = plugin.config();
        String base = "cutscenes." + pending.key;
        List<Shot> shots = resolveShots(base, pending.context);
        if (shots.isEmpty()) {
            return null;
        }
        List<Player> viewerList = new ArrayList<>();
        if (pending.forcedViewers != null) {
            for (UUID viewerId : pending.forcedViewers) {
                Player player = Bukkit.getPlayer(viewerId);
                if (player != null) {
                    viewerList.add(player);
                }
            }
        } else {
            String mode = yaml.getString(base + ".viewers");
            if (mode == null) {
                mode = "ALL";
            }
            if ("NONE".equalsIgnoreCase(mode)) {
                return null;
            }
            boolean spectatorsOnly = "SPECTATORS".equalsIgnoreCase(mode);
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (spectatorsOnly && player.getGameMode() != GameMode.SPECTATOR) {
                    continue;
                }
                viewerList.add(player);
            }
        }
        if (viewerList.isEmpty()) {
            return null;
        }
        Active candidate = new Active(pending, shots);
        for (Player viewer : viewerList) {
            candidate.viewers.put(viewer.getUniqueId(), new ViewerState(
                    viewer.getGameMode(), viewer.getLocation(), viewer.getAllowFlight(), viewer.isFlying()));
            viewer.setGameMode(GameMode.SPECTATOR);
        }
        showIntro(base, pending.context, viewerList);
        return candidate;
    }

    private void showIntro(String base, CutsceneContext context, List<Player> viewers) {
        YamlConfiguration yaml = plugin.config();
        TagResolver resolver = context.clan() != null ? Text.clan(context.clan()) : TagResolver.empty();
        String titleText = yaml.getString(base + ".title");
        String subtitleText = yaml.getString(base + ".subtitle");
        String soundSpec = yaml.getString(base + ".sound");
        boolean hasTitle = (titleText != null && !titleText.isBlank()) || (subtitleText != null && !subtitleText.isBlank());
        Title title = null;
        if (hasTitle) {
            title = Title.title(
                    Text.MINI.deserialize(titleText != null ? titleText : "", resolver),
                    Text.MINI.deserialize(subtitleText != null ? subtitleText : "", resolver),
                    Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(2000), Duration.ofMillis(600)));
        }
        for (Player viewer : viewers) {
            if (title != null) {
                viewer.showTitle(title);
            }
            Text.play(viewer, soundSpec);
        }
    }

    private void tick() {
        Active current = active;
        if (current == null) {
            return;
        }
        Shot shot = current.shots.get(current.shotIndex);
        if (current.tickInShot == 0 && shot.actionBar() != null) {
            for (UUID viewerId : current.viewers.keySet()) {
                Player viewer = Bukkit.getPlayer(viewerId);
                if (viewer != null) {
                    viewer.sendActionBar(shot.actionBar());
                }
            }
        }
        Location camera = camera(shot, current.tickInShot / (double) shot.ticks());
        if (camera != null) {
            for (UUID viewerId : current.viewers.keySet()) {
                Player viewer = Bukkit.getPlayer(viewerId);
                if (viewer != null && viewer.isOnline()) {
                    viewer.teleport(camera.clone());
                }
            }
        }
        current.tickInShot++;
        if (current.tickInShot >= shot.ticks()) {
            current.shotIndex++;
            current.tickInShot = 0;
            if (current.shotIndex >= current.shots.size()) {
                finish(current);
            }
        }
    }

    private void finish(Active finished) {
        for (UUID viewerId : new ArrayList<>(finished.viewers.keySet())) {
            restore(finished, viewerId);
        }
        if (active == finished) {
            active = null;
        }
        runCallback(finished.pending.onFinish);
        startNext();
    }

    private void restore(Active from, UUID viewerId) {
        ViewerState state = from.viewers.remove(viewerId);
        if (state == null) {
            return;
        }
        Player player = Bukkit.getPlayer(viewerId);
        if (player == null) {
            return;
        }
        player.setGameMode(state.gameMode());
        player.teleport(state.location());
        player.setAllowFlight(state.allowFlight());
        player.setFlying(state.allowFlight() && state.flying());
        player.setFallDistance(0f);
    }

    private static void runCallback(Runnable callback) {
        if (callback != null) {
            callback.run();
        }
    }

    // shots

    private List<Shot> resolveShots(String base, CutsceneContext context) {
        List<Shot> shots = new ArrayList<>();
        YamlConfiguration yaml = plugin.config();
        for (Map<?, ?> raw : yaml.getMapList(base + ".shots")) {
            String type = text(raw, "type", "ORBIT_ARENA").toUpperCase(Locale.ROOT);
            int ticks = Math.max(5, (int) number(raw, "ticks", 60));
            double radius = number(raw, "radius", 20);
            double height = number(raw, "height", 12);
            double revolutions = number(raw, "revolutions", 0.25);
            double startAngle = number(raw, "start-angle", 0);
            String barText = text(raw, "action-bar", "");
            switch (type) {
                case "CLAN_TOUR" -> {
                    for (Clan clan : plugin.clans().all()) {
                        if (clan.eliminated()) {
                            continue;
                        }
                        Location center = locationOf(clan.core());
                        if (center != null) {
                            shots.add(orbit(center, ticks, radius, height, revolutions, startAngle, barText, clan));
                        }
                    }
                }
                case "KING_TOUR" -> {
                    for (Clan clan : plugin.clans().all()) {
                        UUID kingId = clan.king();
                        Player king = kingId != null ? Bukkit.getPlayer(kingId) : null;
                        if (king != null) {
                            shots.add(orbit(king.getLocation(), ticks, radius, height, revolutions, startAngle, barText, clan));
                        }
                    }
                }
                case "ORBIT_CORE" -> {
                    Clan clan = context.clan();
                    Location center = clan != null ? locationOf(clan.core()) : null;
                    if (center != null) {
                        shots.add(orbit(center, ticks, radius, height, revolutions, startAngle, barText, clan));
                    }
                }
                case "ORBIT_LOCATION" -> {
                    Location center = locationOf(context.location());
                    if (center != null) {
                        shots.add(orbit(center, ticks, radius, height, revolutions, startAngle, barText, context.clan()));
                    }
                }
                case "ORBIT_PLAYER" -> {
                    Player target = context.player() != null ? Bukkit.getPlayer(context.player()) : null;
                    if (target != null) {
                        shots.add(orbit(target.getLocation(), ticks, radius, height, revolutions, startAngle, barText, context.clan()));
                    }
                }
                case "ORBIT_ARENA" -> {
                    Location center = locationOf(plugin.clans().center());
                    if (center != null) {
                        shots.add(orbit(center, ticks, radius, height, revolutions, startAngle, barText, null));
                    }
                }
                case "PATH" -> {
                    Shot pathShot = pathShot(raw, ticks, barText, context);
                    if (pathShot != null) {
                        shots.add(pathShot);
                    }
                }
                default -> plugin.getLogger().warning("Unknown cutscene shot type " + type + " in " + base);
            }
        }
        return shots;
    }

    private Shot orbit(Location center, int ticks, double radius, double height, double revolutions,
                       double startAngle, String barText, Clan clan) {
        Component bar = null;
        if (barText != null && !barText.isBlank()) {
            bar = Text.MINI.deserialize(barText, clan != null ? Text.clan(clan) : TagResolver.empty());
        }
        return new Shot(center, ticks, radius, height, revolutions, startAngle, List.of(), bar);
    }

    private Shot pathShot(Map<?, ?> raw, int ticks, String barText, CutsceneContext context) {
        Object pointsValue = raw.get("points");
        if (!(pointsValue instanceof List<?> list) || list.size() < 2) {
            return null;
        }
        World world = pathWorld(context);
        if (world == null) {
            return null;
        }
        List<Location> path = new ArrayList<>();
        for (Object element : list) {
            String[] parts = String.valueOf(element).trim().split("\\s+");
            if (parts.length < 3) {
                continue;
            }
            try {
                double x = Double.parseDouble(parts[0]);
                double y = Double.parseDouble(parts[1]);
                double z = Double.parseDouble(parts[2]);
                float yaw = parts.length > 3 ? Float.parseFloat(parts[3]) : 0f;
                float pitch = parts.length > 4 ? Float.parseFloat(parts[4]) : 0f;
                path.add(new Location(world, x, y, z, yaw, pitch));
            } catch (NumberFormatException exception) {
                plugin.getLogger().warning("Bad cutscene path point: " + element);
            }
        }
        if (path.size() < 2) {
            return null;
        }
        Component bar = barText != null && !barText.isBlank() ? Text.MINI.deserialize(barText) : null;
        return new Shot(path.get(0), ticks, 0, 0, 0, 0, path, bar);
    }

    private World pathWorld(CutsceneContext context) {
        Point center = plugin.clans().center();
        if (center != null) {
            World world = Bukkit.getWorld(center.worldName());
            if (world != null) {
                return world;
            }
        }
        for (Clan clan : plugin.clans().all()) {
            if (clan.core() != null) {
                World world = Bukkit.getWorld(clan.core().worldName());
                if (world != null) {
                    return world;
                }
            }
        }
        return null;
    }

    private static Location locationOf(Point point) {
        if (point == null) {
            return null;
        }
        Location location = point.toLocation();
        if (location == null) {
            return null;
        }
        return location.add(0.5, 0.0, 0.5);
    }

    private Location camera(Shot shot, double progress) {
        if (!shot.path().isEmpty()) {
            return interpolatePath(shot.path(), progress);
        }
        Location center = shot.center();
        double angle = Math.toRadians(shot.startAngle() + 360.0 * shot.revolutions() * progress);
        double x = center.getX() + Math.cos(angle) * shot.radius();
        double z = center.getZ() + Math.sin(angle) * shot.radius();
        double y = center.getY() + shot.height();
        double deltaX = center.getX() - x;
        double deltaY = (center.getY() + 1.0) - y;
        double deltaZ = center.getZ() - z;
        double horizontal = Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);
        float yaw = (float) Math.toDegrees(Math.atan2(-deltaX, deltaZ));
        float pitch = (float) -Math.toDegrees(Math.atan2(deltaY, horizontal));
        return new Location(center.getWorld(), x, y, z, yaw, pitch);
    }

    private Location interpolatePath(List<Location> path, double progress) {
        double clamped = Math.min(Math.max(progress, 0.0), 0.999999);
        double scaled = clamped * (path.size() - 1);
        int index = (int) Math.floor(scaled);
        double local = smooth(scaled - index);
        Location from = path.get(index);
        Location to = path.get(index + 1);
        double x = from.getX() + (to.getX() - from.getX()) * local;
        double y = from.getY() + (to.getY() - from.getY()) * local;
        double z = from.getZ() + (to.getZ() - from.getZ()) * local;
        float yaw = lerpAngle(from.getYaw(), to.getYaw(), local);
        float pitch = from.getPitch() + (to.getPitch() - from.getPitch()) * (float) local;
        return new Location(from.getWorld(), x, y, z, yaw, pitch);
    }

    private static double smooth(double t) {
        return t * t * (3.0 - 2.0 * t);
    }

    private static float lerpAngle(float from, float to, double t) {
        float difference = ((to - from + 540f) % 360f) - 180f;
        return from + difference * (float) t;
    }

    private static double number(Map<?, ?> raw, String key, double fallback) {
        Object value = raw.get(key);
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value != null) {
            try {
                return Double.parseDouble(String.valueOf(value));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static String text(Map<?, ?> raw, String key, String fallback) {
        Object value = raw.get(key);
        return value != null ? String.valueOf(value) : fallback;
    }
}
