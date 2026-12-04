package com.untamed.clanwar;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;

final class HudManager {

    private static final int MAX_SIDEBAR_LINES = 15;

    private static final class PlayerBoard {
        final Scoreboard board;
        final Objective objective;
        List<String> lastKeys;
        int lastLineCount;

        PlayerBoard(Scoreboard board, Objective objective) {
            this.board = board;
            this.objective = objective;
        }
    }

    private final UntamedClanWar plugin;
    private final Map<UUID, PlayerBoard> boards = new HashMap<>();
    private boolean running;
    private BossBar bossBar;
    private boolean queued;
    private Component lastHeader;
    private Component lastFooter;
    private final Map<UUID, String> lastName = new HashMap<>();
    private long lastRefreshMillis;
    // opti
    private final Map<String, Component> parsed = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Component> eldest) {
            return size() > 4096;
        }
    };
    private final Set<UUID> tabSent = new HashSet<>();
    private DateTimeFormatter dateFormat = DateTimeFormatter.ofPattern("MM/dd/yy");

    HudManager(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    void start() {
        stop();
        Settings settings = plugin.settings();
        clearTabCache();
        loadDateFormat();
        if (settings.bossBarEnabled) {
            bossBar = BossBar.bossBar(Component.empty(), 1.0f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
        }
        running = true;
        for (Player player : Bukkit.getOnlinePlayers()) {
            attach(player);
        }
        update();
    }

    void stop() {
        if (!running) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            detach(player);
        }
        running = false;
        boards.clear();
        clearTabCache();
        bossBar = null;
    }

    void attach(Player player) {
        if (!running) {
            return;
        }
        Settings settings = plugin.settings();
        ScoreboardManager bukkitManager = Bukkit.getScoreboardManager();
        if (bukkitManager != null && settings.scoreboardEnabled) {
            Scoreboard board = bukkitManager.getNewScoreboard();
            Objective objective = board.registerNewObjective("clanwar", Criteria.DUMMY, Text.MINI.deserialize(settings.scoreboardTitle));
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            objective.numberFormat(NumberFormat.blank());
            boards.put(player.getUniqueId(), new PlayerBoard(board, objective));
            player.setScoreboard(board);
        }
        if (bossBar != null) {
            player.showBossBar(bossBar);
        }
    }

    private void detach(Player player) {
        ScoreboardManager bukkitManager = Bukkit.getScoreboardManager();
        if (bukkitManager != null) {
            player.setScoreboard(bukkitManager.getMainScoreboard());
        }
        if (bossBar != null) {
            player.hideBossBar(bossBar);
        }
        player.playerListName(null);
        player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
    }

    private void loadDateFormat() {
        try {
            dateFormat = DateTimeFormatter.ofPattern(plugin.settings().scoreboardDateFormat);
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("scoreboard.date-format is not valid, using MM/dd/yy");
            dateFormat = DateTimeFormatter.ofPattern("MM/dd/yy");
        }
    }

    private void clearTabCache() {
        lastHeader = null;
        lastFooter = null;
        lastName.clear();
        tabSent.clear();
    }

    // leave
    void forget(UUID id) {
        lastName.remove(id);
        tabSent.remove(id);
        boards.remove(id);
    }

    void restyle() {
        if (!running) {
            return;
        }
        loadDateFormat();
        Component title = Text.MINI.deserialize(plugin.settings().scoreboardTitle);
        for (PlayerBoard pb : boards.values()) {
            pb.objective.displayName(title);
            pb.lastKeys = null;
        }
        parsed.clear();
        clearTabCache();
        refresh();
    }

    void update() {
        if (!running || queued || !plugin.isEnabled()) {
            return;
        }
        queued = true;
        long wait = Math.max(0L, lastRefreshMillis + 250L - System.currentTimeMillis());
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            queued = false;
            refresh();
        }, Math.max(1L, (wait + 49L) / 50L));
    }

    private void refresh() {
        if (!running) {
            return;
        }
        lastRefreshMillis = System.currentTimeMillis();
        GameManager game = plugin.game();
        Messages messages = plugin.messages();
        String phaseKey = game.phase().name().toLowerCase(Locale.ROOT);
        int clansTotal = 0;
        int clansAlive = 0;
        int playersAlive = 0;
        for (Clan clan : plugin.clans().all()) {
            clansTotal++;
            if (!clan.eliminated()) {
                clansAlive++;
                playersAlive += clan.membersInGame();
            }
        }
        TagResolver common = TagResolver.resolver(
                Placeholder.parsed("phase", messages.raw("phase-name." + phaseKey)),
                Placeholder.unparsed("time", Text.time(game.secondsRemaining())),
                Placeholder.unparsed("clans_alive", String.valueOf(clansAlive)),
                Placeholder.unparsed("clans_total", String.valueOf(clansTotal)),
                Placeholder.unparsed("players_alive", String.valueOf(playersAlive)));
        String[] shared = {
                "phase", messages.raw("phase-name." + phaseKey),
                "time", Text.time(game.secondsRemaining()),
                "date", LocalDate.now().format(dateFormat),
                "clans_alive", String.valueOf(clansAlive),
                "clans_total", String.valueOf(clansTotal),
                "players_alive", String.valueOf(playersAlive)};
        List<String> standings = null;
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerBoard pb = boards.get(player.getUniqueId());
            if (pb == null) {
                continue;
            }
            if (standings == null) {
                standings = clanLines();
            }
            updateSidebar(player, pb, shared, standings);
        }
        updateBossBar(game, phaseKey, common);
        updateTab(common);
    }

    private static String fill(String template, String... pairs) {
        String result = template;
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            result = result.replace("<" + pairs[index] + ">", pairs[index + 1]);
        }
        return result;
    }

    private static String[] clanPairs(Clan clan) {
        String hex = clan == null ? "#aaaaaa" : Text.color(clan.color()).asHexString();
        String name = clan == null ? "none" : Text.MINI.escapeTags(clan.displayName());
        return new String[] {"clan_color", "<color:" + hex + ">", "clan", "<color:" + hex + ">" + name + "</color>"};
    }

    private static String[] join(String[] first, String[] second) {
        String[] all = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    private Component parseCached(String text) {
        Component component = parsed.get(text);
        if (component == null) {
            component = Text.MINI.deserialize(text);
            parsed.put(text, component);
        }
        return component;
    }

    // everything (info)
    private String[] personal(Player player) {
        Messages messages = plugin.messages();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        MemberRuntime runtime = clan != null ? clan.runtime(player.getUniqueId()) : null;
        String role;
        if (clan == null) {
            role = "spectator";
        } else if (runtime == null || runtime.state == MemberState.ELIMINATED) {
            role = "out";
        } else if (runtime.state == MemberState.DOWNED) {
            role = "down";
        } else if (player.getUniqueId().equals(clan.king())) {
            role = "king";
        } else if (player.getUniqueId().equals(clan.leader())) {
            role = "leader";
        } else {
            role = "member";
        }
        String[] own = {
                "player", player.getName(),
                "ping", String.valueOf(Math.round(player.getPing() / 10f) * 10),
                "role", messages.raw("role." + role),
                "kills", String.valueOf(runtime != null ? runtime.kills : 0),
                "deaths", String.valueOf(runtime != null ? runtime.deaths : 0),
                "team_alive", String.valueOf(clan != null ? clan.membersInGame() : 0),
                "hp", String.valueOf(clan != null ? (int) Math.ceil(clan.coreHealth()) : 0),
                "max", String.valueOf(clan != null ? (int) Math.ceil(clan.coreMaxHealth()) : 0)};
        return join(own, clanPairs(clan));
    }

    private void updateSidebar(Player player, PlayerBoard pb, String[] shared, List<String> standings) {
        Settings settings = plugin.settings();
        String[] pairs = join(shared, personal(player));
        List<String> keys = new ArrayList<>(MAX_SIDEBAR_LINES);
        for (String template : settings.scoreboardLines) {
            if (template.trim().equals("<clans>")) {
                keys.addAll(standings);
            } else {
                keys.add(fill(template, pairs));
            }
            if (keys.size() >= MAX_SIDEBAR_LINES) {
                break;
            }
        }
        if (keys.size() > MAX_SIDEBAR_LINES) {
            keys = new ArrayList<>(keys.subList(0, MAX_SIDEBAR_LINES));
        }
        if (keys.equals(pb.lastKeys)) {
            return;
        }
        List<String> previous = pb.lastKeys;
        pb.lastKeys = keys;
        int count = keys.size();
        for (int index = 0; index < count; index++) {
            if (previous != null && index < previous.size() && keys.get(index).equals(previous.get(index))
                    && previous.size() == count) {
                continue;
            }
            Score score = pb.objective.getScore("line" + index);
            score.customName(parseCached(keys.get(index)));
            score.setScore(count - index);
        }
        for (int index = count; index < pb.lastLineCount; index++) {
            pb.board.resetScores("line" + index);
        }
        pb.lastLineCount = count;
    }

    private List<String> clanLines() {
        Settings settings = plugin.settings();
        List<Clan> sorted = new ArrayList<>(plugin.clans().all());
        sorted.sort(HudManager::compareClans);
        List<String> lines = new ArrayList<>();
        for (Clan clan : sorted) {
            if (lines.size() >= settings.scoreboardMaxClanLines) {
                break;
            }
            String template = clan.eliminated() ? settings.clanLineEliminated : settings.clanLine;
            String[] own = {
                    "hp", String.valueOf((int) Math.ceil(clan.coreHealth())),
                    "max", String.valueOf((int) Math.ceil(clan.coreMaxHealth())),
                    "players", String.valueOf(clan.membersInGame()),
                    "kills", String.valueOf(clan.kills())};
            lines.add(fill(template, join(own, clanPairs(clan))));
        }
        return lines;
    }

    private static int compareClans(Clan first, Clan second) {
        if (first.eliminated() != second.eliminated()) {
            return first.eliminated() ? 1 : -1;
        }
        int byMembers = Integer.compare(second.membersInGame(), first.membersInGame());
        if (byMembers != 0) {
            return byMembers;
        }
        return Double.compare(second.coreHealth(), first.coreHealth());
    }

    private void updateBossBar(GameManager game, String phaseKey, TagResolver common) {
        if (bossBar == null) {
            return;
        }
        bossBar.name(plugin.messages().parse("bossbar." + phaseKey, common));
        int remaining = game.secondsRemaining();
        float progress = remaining < 0 ? 1.0f : Math.max(0.0f, Math.min(1.0f, remaining / (float) game.phaseTotalSeconds()));
        bossBar.progress(progress);
        bossBar.color(switch (game.phase()) {
            case GRIND -> BossBar.Color.GREEN;
            case VOTING -> BossBar.Color.YELLOW;
            case PVP -> BossBar.Color.RED;
            case ENDING -> BossBar.Color.PURPLE;
            case IDLE -> BossBar.Color.WHITE;
        });
    }

    private void updateTab(TagResolver common) {
        Settings settings = plugin.settings();
        if (!settings.tabEnabled) {
            return;
        }
        Component header = Text.MINI.deserialize(settings.tabHeader, common);
        Component footer = Text.MINI.deserialize(settings.tabFooter, common);
        boolean headerChanged = !header.equals(lastHeader) || !footer.equals(lastFooter);
        lastHeader = header;
        lastFooter = footer;
        for (Player player : Bukkit.getOnlinePlayers()) {
            Clan clan = plugin.clans().getClanOf(player.getUniqueId());
            String text;
            if (clan == null) {
                text = fill(settings.tabSpectatorFormat, "player", player.getName());
            } else {
                MemberRuntime runtime = clan.runtime(player.getUniqueId());
                boolean out = runtime == null || runtime.state == MemberState.ELIMINATED;
                boolean king = player.getUniqueId().equals(clan.king());
                boolean downed = runtime != null && runtime.state == MemberState.DOWNED;
                String format = out ? settings.tabEliminatedFormat : settings.tabFormat;
                text = fill(format, join(new String[] {
                        "player", player.getName(),
                        "king", king ? settings.tabKingSuffix : "",
                        "down", downed ? settings.tabDownedSuffix : ""}, clanPairs(clan)));
            }
            if (!text.equals(lastName.get(player.getUniqueId()))) {
                lastName.put(player.getUniqueId(), text);
                player.playerListName(parseCached(text));
            }
            if (headerChanged || tabSent.add(player.getUniqueId())) {
                player.sendPlayerListHeaderAndFooter(header, footer);
            }
        }
    }
}
