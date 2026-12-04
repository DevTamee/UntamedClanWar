package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;

final class ClanWarCommand implements TabExecutor {

    private static final List<String> PLAYER_COMMANDS = List.of("help", "status", "vote", "invite", "accept", "deny", "kick", "promote", "leave", "team", "tc", "top", "ping", "beacon");
    private static final List<String> ADMIN_COMMANDS = List.of(
            "reload", "start", "stop", "skip", "pause", "resume", "phase", "time", "clan", "setspawn", "setcore",
            "setcenter", "setlobby", "setspectator", "droppoint", "drop", "king", "revive", "eliminate", "core",
            "tp", "cutscene", "check", "debug", "heal", "autofill");

    private final UntamedClanWar plugin;

    ClanWarCommand(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages messages = plugin.messages();
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "help" -> sendHelp(sender);
            case "status" -> {
                for (Component line : plugin.game().statusLines()) {
                    sender.sendMessage(line);
                }
            }
            case "vote" -> {
                Player player = requirePlayer(sender);
                if (player != null) {
                    plugin.votes().openGui(player);
                }
            }
            case "invite" -> inviteCommand(sender, args);
            case "accept" -> acceptCommand(sender);
            case "deny" -> denyCommand(sender);
            case "kick" -> kickCommand(sender, args);
            case "promote" -> promoteCommand(sender, args);
            case "leave" -> leaveCommand(sender);
            case "team" -> teamCommand(sender);
            case "tc" -> teamChatCommand(sender, args);
            case "top" -> topCommand(sender);
            case "ping" -> pingCommand(sender);
            case "beacon" -> {
                Player player = requirePlayer(sender);
                if (player != null) {
                    plugin.beacons().give(player);
                }
            }
            default -> {
                if (!sender.hasPermission("clanwar.admin")) {
                    messages.send(sender, "error.no-permission");
                    return true;
                }
                admin(sender, sub, args);
            }
        }
        return true;
    }

    private void sendHelp(CommandSender sender) {
        for (Component line : plugin.messages().parseList(sender.hasPermission("clanwar.admin") ? "help.admin" : "help.player")) {
            sender.sendMessage(line);
        }
    }

    private void admin(CommandSender sender, String sub, String[] args) {
        GameManager game = plugin.game();
        switch (sub) {
            case "reload" -> plugin.reloadAll(sender);
            case "debug" -> debugCommand(sender);
            case "heal" -> healCommand(sender, args);
            case "autofill" -> autofillCommand(sender);
            case "start" -> game.start(sender);
            case "stop" -> game.stop(sender);
            case "skip" -> game.skip(sender);
            case "pause" -> game.setPaused(sender, true);
            case "resume" -> game.setPaused(sender, false);
            case "phase" -> {
                if (args.length < 2) {
                    usage(sender, "/clanwar phase <grind|voting|pvp>");
                } else {
                    game.jump(sender, args[1]);
                }
            }
            case "time" -> timeCommand(sender, args);
            case "clan" -> clanCommand(sender, args);
            case "setspawn", "setcore" -> clanPointCommand(sender, sub, args);
            case "setcenter", "setlobby", "setspectator" -> arenaPointCommand(sender, sub);
            case "droppoint" -> dropPointCommand(sender, args);
            case "drop" -> dropCommand(sender, args);
            case "king" -> kingCommand(sender, args);
            case "revive" -> {
                Player target = args.length >= 2 ? findOnline(sender, args[1]) : null;
                if (args.length < 2) {
                    usage(sender, "/clanwar revive <player>");
                } else if (target != null) {
                    game.reviveAdmin(sender, target);
                }
            }
            case "eliminate" -> eliminateCommand(sender, args);
            case "core" -> coreCommand(sender, args);
            case "tp" -> tpCommand(sender, args);
            case "cutscene" -> cutsceneCommand(sender, args);
            case "check" -> checkCommand(sender);
            default -> plugin.messages().send(sender, "error.unknown-subcommand");
        }
    }

    // helpers

    private void usage(CommandSender sender, String usage) {
        plugin.messages().send(sender, "error.usage", Placeholder.unparsed("usage", usage));
    }

    private Player requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return player;
        }
        plugin.messages().send(sender, "error.players-only");
        return null;
    }

    private Clan findClan(CommandSender sender, String id) {
        Clan clan = plugin.clans().getClan(id);
        if (clan == null) {
            plugin.messages().send(sender, "error.unknown-clan", Placeholder.unparsed("clan", id));
        }
        return clan;
    }

    private Player findOnline(CommandSender sender, String name) {
        Player player = Bukkit.getPlayerExact(name);
        if (player == null) {
            plugin.messages().send(sender, "error.player-offline", Placeholder.unparsed("player", name));
        }
        return player;
    }

    private boolean refuseWhileRunning(CommandSender sender) {
        if (plugin.game().isRunning()) {
            plugin.messages().send(sender, "error.event-running");
            return true;
        }
        return false;
    }

    private static String join(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    // time

    private void timeCommand(CommandSender sender, String[] args) {
        if (args.length < 3 || (!args[1].equalsIgnoreCase("set") && !args[1].equalsIgnoreCase("add"))) {
            usage(sender, "/clanwar time <set|add> <seconds>");
            return;
        }
        try {
            int seconds = Integer.parseInt(args[2]);
            plugin.game().adjustTime(sender, args[1].equalsIgnoreCase("set"), seconds);
        } catch (NumberFormatException exception) {
            plugin.messages().send(sender, "error.not-a-number", Placeholder.unparsed("value", args[2]));
        }
    }

    // leader tools

    private Clan leaderClan(Player player) {
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            plugin.messages().send(player, "invite.no-clan");
            return null;
        }
        if (!player.getUniqueId().equals(clan.leader())) {
            plugin.messages().send(player, "invite.not-leader");
            return null;
        }
        return clan;
    }

    private boolean isFull(Clan clan) {
        int max = plugin.settings().clanMaxMembers;
        return max > 0 && clan.members().size() >= max;
    }

    private void notifyClan(Clan clan, String key, TagResolver... resolvers) {
        for (UUID id : new ArrayList<>(clan.members().keySet())) {
            Player member = Bukkit.getPlayer(id);
            if (member != null) {
                plugin.messages().send(member, key, resolvers);
            }
        }
    }

    private void inviteCommand(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        if (!settings.leaderInvites) {
            messages.send(player, "error.no-permission");
            return;
        }
        if (args.length < 2) {
            usage(sender, "/cw invite <player>");
            return;
        }
        Clan clan = leaderClan(player);
        if (clan == null) {
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            messages.send(player, "error.player-offline", Placeholder.unparsed("player", args[1]));
            return;
        }
        if (plugin.clans().getClanOf(target.getUniqueId()) != null) {
            messages.send(player, "clan.already-in-clan", Placeholder.unparsed("player", target.getName()));
            return;
        }
        if (isFull(clan)) {
            messages.send(player, "invite.full", Text.clan(clan), Placeholder.unparsed("max", String.valueOf(settings.clanMaxMembers)));
            return;
        }
        plugin.invites().add(target.getUniqueId(), clan.id(), player.getName());
        messages.send(player, "invite.sent", Text.clan(clan), Placeholder.unparsed("player", target.getName()));
        messages.send(target, "invite.received", Text.clan(clan), Placeholder.unparsed("inviter", player.getName()),
                Placeholder.unparsed("seconds", String.valueOf(settings.inviteExpireSeconds)));
    }

    private void acceptCommand(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        Invites.Invite invite = plugin.invites().take(player.getUniqueId());
        Clan clan = invite != null ? plugin.clans().getClan(invite.clanId()) : null;
        if (clan == null) {
            messages.send(player, "invite.none");
            return;
        }
        if (plugin.clans().getClanOf(player.getUniqueId()) != null) {
            messages.send(player, "invite.in-clan");
            return;
        }
        if (isFull(clan)) {
            messages.send(player, "invite.full", Text.clan(clan), Placeholder.unparsed("max", String.valueOf(plugin.settings().clanMaxMembers)));
            return;
        }
        if (!plugin.clans().addMember(clan, player.getUniqueId(), player.getName())) {
            messages.send(player, "invite.in-clan");
            return;
        }
        plugin.clans().save();
        notifyClan(clan, "invite.joined", Text.clan(clan), Placeholder.unparsed("player", player.getName()));
    }

    private void denyCommand(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        Messages messages = plugin.messages();
        Invites.Invite invite = plugin.invites().take(player.getUniqueId());
        if (invite == null) {
            messages.send(player, "invite.none");
            return;
        }
        messages.send(player, "invite.declined");
        Player inviter = Bukkit.getPlayerExact(invite.inviterName());
        if (inviter != null) {
            messages.send(inviter, "invite.declined-leader", Placeholder.unparsed("player", player.getName()));
        }
    }

    private void kickCommand(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        if (args.length < 2) {
            usage(sender, "/cw kick <player>");
            return;
        }
        Clan clan = leaderClan(player);
        if (clan == null) {
            return;
        }
        OfflinePlayer target = resolvePlayer(args[1]);
        if (target == null) {
            messages.send(player, "error.player-unknown", Placeholder.unparsed("player", args[1]));
            return;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            messages.send(player, "invite.kick-self");
            return;
        }
        if (!clan.members().containsKey(target.getUniqueId())) {
            messages.send(player, "error.not-in-clan", Text.clan(clan), Placeholder.unparsed("player", args[1]));
            return;
        }
        String name = clan.memberName(target.getUniqueId());
        plugin.clans().removeMember(target.getUniqueId());
        plugin.clans().save();
        messages.send(player, "invite.kicked", Text.clan(clan), Placeholder.unparsed("player", name));
        Player online = target.getPlayer();
        if (online != null) {
            messages.send(online, "invite.kicked-you", Text.clan(clan));
        }
    }

    private void promoteCommand(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        if (args.length < 2) {
            usage(sender, "/cw promote <player>");
            return;
        }
        Clan clan = leaderClan(player);
        if (clan == null) {
            return;
        }
        OfflinePlayer target = resolvePlayer(args[1]);
        if (target == null || !clan.members().containsKey(target.getUniqueId())) {
            messages.send(player, "error.not-in-clan", Text.clan(clan), Placeholder.unparsed("player", args[1]));
            return;
        }
        if (target.getUniqueId().equals(player.getUniqueId())) {
            return;
        }
        clan.leader(target.getUniqueId());
        plugin.clans().save();
        notifyClan(clan, "invite.promoted", Text.clan(clan), Placeholder.unparsed("player", clan.memberName(target.getUniqueId())));
    }

    private void leaveCommand(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            messages.send(player, "invite.no-clan");
            return;
        }
        boolean wasLeader = player.getUniqueId().equals(clan.leader());
        plugin.clans().removeMember(player.getUniqueId());
        plugin.clans().save();
        messages.send(player, "invite.left", Text.clan(clan));
        notifyClan(clan, "invite.left-clan", Text.clan(clan), Placeholder.unparsed("player", player.getName()));
        if (wasLeader && clan.leader() != null) {
            notifyClan(clan, "invite.promoted", Text.clan(clan), Placeholder.unparsed("player", clan.memberName(clan.leader())));
        }
    }

    // in-game helpers

    private void teamCommand(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        Messages messages = plugin.messages();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            messages.send(player, "invite.no-clan");
            return;
        }
        boolean running = plugin.game().isRunning();
        messages.send(player, "team.header", Text.clan(clan), Placeholder.unparsed("count", String.valueOf(clan.members().size())));
        for (Map.Entry<UUID, String> entry : clan.members().entrySet()) {
            MemberRuntime runtime = clan.runtime(entry.getKey());
            String stateKey = !running ? "alive" : runtime == null ? "eliminated" : runtime.state.name().toLowerCase(Locale.ROOT);
            var state = Placeholder.parsed("state", messages.raw("member-state." + stateKey));
            var name = Placeholder.unparsed("player", entry.getValue());
            Player other = Bukkit.getPlayer(entry.getKey());
            if (other != null && other.getWorld().equals(player.getWorld())) {
                Location at = other.getLocation();
                messages.send(player, "team.entry", name, state,
                        Placeholder.unparsed("x", String.valueOf(at.getBlockX())),
                        Placeholder.unparsed("y", String.valueOf(at.getBlockY())),
                        Placeholder.unparsed("z", String.valueOf(at.getBlockZ())),
                        Placeholder.unparsed("dist", String.valueOf((int) player.getLocation().distance(at))));
            } else {
                messages.send(player, "team.entry-far", name, state);
            }
        }
    }

    private void teamChatCommand(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            usage(sender, "/cw tc <message>");
            return;
        }
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            plugin.messages().send(player, "invite.no-clan");
            return;
        }
        String text = join(args, 1);
        notifyClan(clan, "team.chat", Text.clan(clan), Placeholder.unparsed("player", player.getName()), Placeholder.unparsed("message", text));
    }

    private void topCommand(CommandSender sender) {
        Messages messages = plugin.messages();
        record Row(Clan clan, String name, int kills) {
        }
        List<Row> rows = new ArrayList<>();
        for (Clan clan : plugin.clans().all()) {
            for (Map.Entry<UUID, String> entry : clan.members().entrySet()) {
                MemberRuntime runtime = clan.runtime(entry.getKey());
                if (runtime != null && runtime.kills > 0) {
                    rows.add(new Row(clan, entry.getValue(), runtime.kills));
                }
            }
        }
        if (rows.isEmpty()) {
            messages.send(sender, "top.none");
            return;
        }
        rows.sort((first, second) -> Integer.compare(second.kills(), first.kills()));
        messages.send(sender, "top.header");
        for (int index = 0; index < Math.min(5, rows.size()); index++) {
            Row row = rows.get(index);
            messages.send(sender, "top.entry", Text.clan(row.clan()),
                    Placeholder.unparsed("rank", String.valueOf(index + 1)),
                    Placeholder.unparsed("player", row.name()),
                    Placeholder.unparsed("kills", String.valueOf(row.kills())));
        }
    }

    private final Map<UUID, Long> lastPing = new HashMap<>();

    private void pingCommand(CommandSender sender) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        Messages messages = plugin.messages();
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            messages.send(player, "invite.no-clan");
            return;
        }
        long now = System.currentTimeMillis();
        long wait = lastPing.getOrDefault(player.getUniqueId(), 0L) + plugin.settings().pingCooldownSeconds * 1000L - now;
        if (wait > 0) {
            messages.send(player, "ping.cooldown", Placeholder.unparsed("seconds", String.valueOf((wait + 999L) / 1000L)));
            return;
        }
        lastPing.put(player.getUniqueId(), now);
        RayTraceResult hit = player.rayTraceBlocks(120.0);
        Location target = hit != null && hit.getHitPosition() != null
                ? hit.getHitPosition().toLocation(player.getWorld())
                : player.getLocation();
        List<Player> team = new ArrayList<>();
        for (UUID id : clan.members().keySet()) {
            Player member = Bukkit.getPlayer(id);
            if (member != null) {
                team.add(member);
            }
        }
        for (Player member : team) {
            String dist = member.getWorld().equals(target.getWorld()) ? String.valueOf((int) member.getLocation().distance(target)) : "?";
            messages.send(member, "ping.alert", Placeholder.unparsed("player", player.getName()),
                    Placeholder.unparsed("x", String.valueOf(target.getBlockX())),
                    Placeholder.unparsed("y", String.valueOf(target.getBlockY())),
                    Placeholder.unparsed("z", String.valueOf(target.getBlockZ())),
                    Placeholder.unparsed("dist", dist));
            member.playSound(member.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 1.5f);
        }
        final int total = plugin.settings().pingSeconds * 4;
        new BukkitRunnable() {
            int runs;

            @Override
            public void run() {
                if (++runs > total) {
                    cancel();
                    return;
                }
                for (Player member : team) {
                    if (!member.isOnline() || !member.getWorld().equals(target.getWorld())) {
                        continue;
                    }
                    for (double height = 0.0; height <= 4.0; height += 0.5) {
                        member.spawnParticle(Particle.END_ROD, target.getX(), target.getY() + height, target.getZ(), 1, 0.0, 0.0, 0.0, 0.0);
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 5L);
    }

    // testing helpers (admin)

    private void debugCommand(CommandSender sender) {
        GameManager game = plugin.game();
        plugin.messages().send(sender, "tools.debug-header");
        sender.sendMessage(Component.text("phase " + game.phase() + ", " + Text.time(game.secondsRemaining())
                + " left, paused " + game.isPaused() + ", running " + game.isRunning(), NamedTextColor.GRAY));
        for (Clan clan : plugin.clans().all()) {
            sender.sendMessage(Component.text(clan.id() + ": core " + Math.round(clan.coreHealth()) + "/" + Math.round(clan.coreMaxHealth())
                    + ", " + clan.membersInGame() + "/" + clan.members().size() + " in game, " + clan.kills() + " kills"
                    + (clan.eliminated() ? ", eliminated" : ""), NamedTextColor.WHITE));
            for (Map.Entry<UUID, String> entry : clan.members().entrySet()) {
                MemberRuntime runtime = clan.runtime(entry.getKey());
                String line = "  " + entry.getValue()
                        + (entry.getKey().equals(clan.leader()) ? " (leader)" : "")
                        + (entry.getKey().equals(clan.king()) ? " (king)" : "")
                        + (runtime != null ? " " + runtime.state + " " + runtime.kills + "/" + runtime.deaths : " no runtime")
                        + (Bukkit.getPlayer(entry.getKey()) == null ? " offline" : "");
                sender.sendMessage(Component.text(line, NamedTextColor.DARK_GRAY));
            }
        }
    }

    private void healCommand(CommandSender sender, String[] args) {
        Player target;
        if (args.length > 1) {
            target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                plugin.messages().send(sender, "error.player-offline", Placeholder.unparsed("player", args[1]));
                return;
            }
        } else {
            target = requirePlayer(sender);
            if (target == null) {
                return;
            }
        }
        AttributeInstance max = target.getAttribute(Attribute.MAX_HEALTH);
        target.setHealth(max != null ? max.getValue() : 20.0);
        target.setFoodLevel(20);
        target.setSaturation(20.0f);
        target.setFireTicks(0);
        plugin.messages().send(sender, "tools.healed", Placeholder.unparsed("player", target.getName()));
    }

    // autofill
    private void autofillCommand(CommandSender sender) {
        if (refuseWhileRunning(sender)) {
            return;
        }
        Messages messages = plugin.messages();
        int placed = 0;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (plugin.clans().getClanOf(player.getUniqueId()) != null) {
                continue;
            }
            Clan smallest = null;
            for (Clan clan : plugin.clans().all()) {
                if (!isFull(clan) && (smallest == null || clan.members().size() < smallest.members().size())) {
                    smallest = clan;
                }
            }
            if (smallest == null) {
                break;
            }
            if (plugin.clans().addMember(smallest, player.getUniqueId(), player.getName())) {
                placed++;
            }
        }
        if (placed == 0) {
            messages.send(sender, "tools.autofill-none");
            return;
        }
        plugin.clans().save();
        messages.send(sender, "tools.autofill", Placeholder.unparsed("count", String.valueOf(placed)));
    }

    // clans

    private void clanCommand(CommandSender sender, String[] args) {
        Messages messages = plugin.messages();
        ClanManager clans = plugin.clans();
        if (args.length < 2) {
            usage(sender, "/clanwar clan <create|delete|list|info|add|remove|leader|color|rename>");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                messages.send(sender, "clan.list-header");
                for (Clan clan : clans.all()) {
                    messages.send(sender, "clan.list-entry", Text.clan(clan),
                            Placeholder.unparsed("id", clan.id()),
                            Placeholder.unparsed("members", String.valueOf(clan.members().size())));
                }
            }
            case "info" -> {
                Clan clan = args.length >= 3 ? findClan(sender, args[2]) : null;
                if (args.length < 3) {
                    usage(sender, "/clanwar clan info <id>");
                } else if (clan != null) {
                    UUID leaderId = clan.leader();
                    messages.send(sender, "clan.info", Text.clan(clan),
                            Placeholder.unparsed("id", clan.id()),
                            Placeholder.unparsed("leader", leaderId != null ? clan.memberName(leaderId) : "-"),
                            Placeholder.unparsed("members", String.join(", ", clan.members().values())),
                            Placeholder.unparsed("spawn", clan.spawn() != null ? "set" : "missing"),
                            Placeholder.unparsed("core", clan.core() != null ? "set" : "missing"));
                }
            }
            case "create" -> {
                if (refuseWhileRunning(sender)) {
                    return;
                }
                if (args.length < 3) {
                    usage(sender, "/clanwar clan create <id> <display name>");
                    return;
                }
                String displayName = args.length >= 4 ? join(args, 3) : args[2];
                Clan created = clans.create(args[2], displayName);
                if (created == null) {
                    messages.send(sender, "clan.create-failed", Placeholder.unparsed("id", args[2]));
                    return;
                }
                clans.save();
                messages.send(sender, "clan.created", Text.clan(created));
            }
            case "delete" -> {
                if (refuseWhileRunning(sender)) {
                    return;
                }
                Clan clan = args.length >= 3 ? findClan(sender, args[2]) : null;
                if (args.length < 3) {
                    usage(sender, "/clanwar clan delete <id>");
                } else if (clan != null) {
                    clans.delete(clan.id());
                    clans.save();
                    messages.send(sender, "clan.deleted", Text.clan(clan));
                }
            }
            case "add" -> clanAddCommand(sender, args);
            case "remove" -> {
                if (refuseWhileRunning(sender)) {
                    return;
                }
                if (args.length < 3) {
                    usage(sender, "/clanwar clan remove <player>");
                    return;
                }
                OfflinePlayer target = resolvePlayer(args[2]);
                Clan from = target != null ? clans.removeMember(target.getUniqueId()) : null;
                if (from == null) {
                    messages.send(sender, "clan.not-in-clan", Placeholder.unparsed("player", args[2]));
                    return;
                }
                clans.save();
                messages.send(sender, "clan.removed", Text.clan(from), Placeholder.unparsed("player", args[2]));
            }
            case "leader" -> {
                if (args.length < 4) {
                    usage(sender, "/clanwar clan leader <id> <player>");
                    return;
                }
                Clan clan = findClan(sender, args[2]);
                OfflinePlayer target = resolvePlayer(args[3]);
                if (clan == null) {
                    return;
                }
                if (target == null || !clan.members().containsKey(target.getUniqueId())) {
                    messages.send(sender, "error.not-in-clan", Text.clan(clan), Placeholder.unparsed("player", args[3]));
                    return;
                }
                clan.leader(target.getUniqueId());
                clans.save();
                messages.send(sender, "clan.leader-set", Text.clan(clan), Placeholder.unparsed("player", clan.memberName(target.getUniqueId())));
            }
            case "color" -> {
                if (refuseWhileRunning(sender)) {
                    return;
                }
                if (args.length < 4) {
                    usage(sender, "/clanwar clan color <id> <color|#hex>");
                    return;
                }
                Clan clan = findClan(sender, args[2]);
                if (clan == null) {
                    return;
                }
                if (!isValidColor(args[3])) {
                    messages.send(sender, "clan.bad-color", Placeholder.unparsed("value", args[3]));
                    return;
                }
                clan.color(args[3].toLowerCase(Locale.ROOT));
                clans.save();
                messages.send(sender, "clan.color-set", Text.clan(clan));
            }
            case "rename" -> {
                if (refuseWhileRunning(sender)) {
                    return;
                }
                if (args.length < 4) {
                    usage(sender, "/clanwar clan rename <id> <display name>");
                    return;
                }
                Clan clan = findClan(sender, args[2]);
                if (clan != null) {
                    clan.displayName(join(args, 3));
                    clans.save();
                    messages.send(sender, "clan.renamed", Text.clan(clan));
                }
            }
            default -> usage(sender, "/clanwar clan <create|delete|list|info|add|remove|leader|color|rename>");
        }
    }

    private void clanAddCommand(CommandSender sender, String[] args) {
        Messages messages = plugin.messages();
        if (refuseWhileRunning(sender)) {
            return;
        }
        if (args.length < 4) {
            usage(sender, "/clanwar clan add <id> <player>");
            return;
        }
        Clan clan = findClan(sender, args[2]);
        if (clan == null) {
            return;
        }
        OfflinePlayer target = resolvePlayer(args[3]);
        if (target == null) {
            messages.send(sender, "error.player-unknown", Placeholder.unparsed("player", args[3]));
            return;
        }
        String name = target.getName() != null ? target.getName() : args[3];
        if (!plugin.clans().addMember(clan, target.getUniqueId(), name)) {
            messages.send(sender, "clan.already-in-clan", Placeholder.unparsed("player", name));
            return;
        }
        plugin.clans().save();
        messages.send(sender, "clan.added", Text.clan(clan), Placeholder.unparsed("player", name));
    }

    private OfflinePlayer resolvePlayer(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    private static boolean isValidColor(String value) {
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.startsWith("#")) {
            return TextColor.fromHexString(trimmed) != null;
        }
        return NamedTextColor.NAMES.value(trimmed) != null;
    }

    // arena setup

    private void clanPointCommand(CommandSender sender, String sub, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null || refuseWhileRunning(sender)) {
            return;
        }
        if (args.length < 2) {
            usage(sender, "/clanwar " + sub + " <clan id>");
            return;
        }
        Clan clan = findClan(sender, args[1]);
        if (clan == null) {
            return;
        }
        Location location = player.getLocation();
        if (sub.equals("setspawn")) {
            clan.spawn(Point.of(location));
        } else {
            clan.core(Point.of(location.getBlock().getLocation()));
        }
        plugin.clans().save();
        plugin.messages().send(sender, sub.equals("setspawn") ? "setup.spawn-set" : "setup.core-set", Text.clan(clan),
                Placeholder.unparsed("x", String.valueOf(location.getBlockX())),
                Placeholder.unparsed("y", String.valueOf(location.getBlockY())),
                Placeholder.unparsed("z", String.valueOf(location.getBlockZ())));
    }

    private void arenaPointCommand(CommandSender sender, String sub) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        Point point = Point.of(player.getLocation());
        switch (sub) {
            case "setcenter" -> plugin.clans().center(point);
            case "setlobby" -> plugin.clans().lobby(point);
            default -> plugin.clans().spectator(point);
        }
        plugin.clans().save();
        plugin.messages().send(sender, "setup.point-set", Placeholder.unparsed("point", sub.substring(3)));
    }

    private void dropPointCommand(CommandSender sender, String[] args) {
        Messages messages = plugin.messages();
        if (args.length < 2) {
            usage(sender, "/clanwar droppoint <add|remove|list> [name]");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        switch (action) {
            case "list" -> {
                messages.send(sender, "droppoint.list-header");
                for (Map.Entry<String, Point> entry : plugin.clans().dropPoints().entrySet()) {
                    Point point = entry.getValue();
                    messages.send(sender, "droppoint.list-entry", Placeholder.unparsed("name", entry.getKey()),
                            Placeholder.unparsed("x", String.valueOf(point.blockX())),
                            Placeholder.unparsed("y", String.valueOf(point.blockY())),
                            Placeholder.unparsed("z", String.valueOf(point.blockZ())));
                }
            }
            case "add" -> {
                Player player = requirePlayer(sender);
                if (player == null) {
                    return;
                }
                if (args.length < 3) {
                    usage(sender, "/clanwar droppoint add <name>");
                    return;
                }
                plugin.clans().dropPoints().put(args[2], Point.of(player.getLocation()));
                plugin.clans().save();
                messages.send(sender, "droppoint.added", Placeholder.unparsed("name", args[2]));
            }
            case "remove" -> {
                if (args.length < 3) {
                    usage(sender, "/clanwar droppoint remove <name>");
                    return;
                }
                if (plugin.clans().dropPoints().remove(args[2]) == null) {
                    messages.send(sender, "loot.unknown-point", Placeholder.unparsed("point", args[2]));
                    return;
                }
                plugin.clans().save();
                messages.send(sender, "droppoint.removed", Placeholder.unparsed("name", args[2]));
            }
            default -> usage(sender, "/clanwar droppoint <add|remove|list> [name]");
        }
    }

    private void dropCommand(CommandSender sender, String[] args) {
        if (args.length < 2) {
            usage(sender, "/clanwar drop <tier|clear> [point|here]");
            return;
        }
        if (args[1].equalsIgnoreCase("clear")) {
            plugin.loot().clearAll();
            plugin.messages().send(sender, "loot.cleared");
            return;
        }
        plugin.loot().spawnDrop(sender, args[1], args.length >= 3 ? args[2] : null);
    }

    // event control

    private void kingCommand(CommandSender sender, String[] args) {
        if (args.length < 3) {
            usage(sender, "/clanwar king <clan> <player>");
            return;
        }
        Clan clan = findClan(sender, args[1]);
        Player target = findOnline(sender, args[2]);
        if (clan != null && target != null) {
            plugin.game().setKing(sender, clan, target);
        }
    }

    private void eliminateCommand(CommandSender sender, String[] args) {
        if (args.length < 3) {
            usage(sender, "/clanwar eliminate <player|clan> <name>");
            return;
        }
        if (args[1].equalsIgnoreCase("clan")) {
            Clan clan = findClan(sender, args[2]);
            if (clan != null) {
                plugin.game().eliminateClanAdmin(sender, clan);
            }
        } else if (args[1].equalsIgnoreCase("player")) {
            Player target = findOnline(sender, args[2]);
            if (target != null) {
                plugin.game().eliminatePlayerAdmin(sender, target);
            }
        } else {
            usage(sender, "/clanwar eliminate <player|clan> <name>");
        }
    }

    private void coreCommand(CommandSender sender, String[] args) {
        if (args.length < 3) {
            usage(sender, "/clanwar core <clan> <sethp|damage|heal|destroy> [amount]");
            return;
        }
        Clan clan = findClan(sender, args[1]);
        if (clan == null) {
            return;
        }
        String action = args[2].toLowerCase(Locale.ROOT);
        double amount = 0.0;
        if (!action.equals("destroy")) {
            if (args.length < 4) {
                usage(sender, "/clanwar core <clan> <sethp|damage|heal> <amount>");
                return;
            }
            try {
                amount = Double.parseDouble(args[3]);
            } catch (NumberFormatException exception) {
                plugin.messages().send(sender, "error.not-a-number", Placeholder.unparsed("value", args[3]));
                return;
            }
        }
        plugin.game().coreAdmin(sender, clan, action, amount);
    }

    private void tpCommand(CommandSender sender, String[] args) {
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        if (args.length < 2) {
            usage(sender, "/clanwar tp <clan> [spawn|core]");
            return;
        }
        Clan clan = findClan(sender, args[1]);
        if (clan == null) {
            return;
        }
        boolean toCore = args.length >= 3 && args[2].equalsIgnoreCase("core");
        Point point = toCore ? clan.core() : clan.spawn();
        Location location = point != null ? point.toLocation() : null;
        if (location == null) {
            plugin.messages().send(sender, "error.point-missing", Text.clan(clan));
            return;
        }
        if (toCore) {
            location.add(0.5, 1.0, 0.5);
        }
        player.teleport(location);
    }

    private void cutsceneCommand(CommandSender sender, String[] args) {
        Messages messages = plugin.messages();
        if (args.length < 2) {
            usage(sender, "/clanwar cutscene <name|stop|list> [clan]");
            return;
        }
        if (args[1].equalsIgnoreCase("stop")) {
            plugin.cutscenes().skipCurrent();
            return;
        }
        if (args[1].equalsIgnoreCase("list")) {
            messages.send(sender, "cutscene.list", Placeholder.unparsed("names", String.join(", ", cutsceneKeys())));
            return;
        }
        Player player = requirePlayer(sender);
        if (player == null) {
            return;
        }
        if (!cutsceneKeys().contains(args[1])) {
            messages.send(sender, "cutscene.unknown", Placeholder.unparsed("name", args[1]));
            return;
        }
        Clan clan = null;
        if (args.length >= 3) {
            clan = findClan(sender, args[2]);
            if (clan == null) {
                return;
            }
        }
        CutsceneContext context = new CutsceneContext(clan, Point.of(player.getLocation()), player.getUniqueId());
        plugin.cutscenes().play(args[1], context, null, List.of(player));
    }

    private List<String> cutsceneKeys() {
        List<String> keys = new ArrayList<>();
        ConfigurationSection section = Resources.section(plugin.config(), "cutscenes");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                if (section.isConfigurationSection(key)) {
                    keys.add(key);
                }
            }
        }
        return keys;
    }

    private void checkCommand(CommandSender sender) {
        Messages messages = plugin.messages();
        ClanManager clans = plugin.clans();
        List<Component> problems = plugin.game().validate();
        if (problems.isEmpty()) {
            messages.send(sender, "check.ok");
        } else {
            messages.send(sender, "check.problems");
            for (Component problem : problems) {
                sender.sendMessage(problem);
            }
        }
        if (clans.center() == null) {
            messages.send(sender, "check.no-center");
        }
        if (clans.spectator() == null) {
            messages.send(sender, "check.no-spectator");
        }
        if (clans.lobby() == null) {
            messages.send(sender, "check.no-lobby");
        }
        if (clans.dropPoints().isEmpty()) {
            messages.send(sender, "check.no-drop-points");
        }
    }

    // tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        boolean admin = sender.hasPermission("clanwar.admin");
        if (args.length == 1) {
            List<String> options = new ArrayList<>(PLAYER_COMMANDS);
            if (admin) {
                options.addAll(ADMIN_COMMANDS);
            }
            return filter(options, args[0]);
        }
        String first = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            switch (first) {
                case "invite" -> {
                    return filter(onlineNames(), args[1]);
                }
                case "kick", "promote" -> {
                    if (sender instanceof Player self) {
                        Clan own = plugin.clans().getClanOf(self.getUniqueId());
                        if (own != null) {
                            return filter(new ArrayList<>(own.members().values()), args[1]);
                        }
                    }
                    return List.of();
                }
                default -> {
                }
            }
        }
        if (!admin) {
            return List.of();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        ClanManager clans = plugin.clans();
        if (args.length == 2) {
            return switch (sub) {
                case "phase" -> filter(List.of("grind", "voting", "pvp"), args[1]);
                case "time" -> filter(List.of("set", "add"), args[1]);
                case "clan" -> filter(List.of("create", "delete", "list", "info", "add", "remove", "leader", "color", "rename"), args[1]);
                case "setspawn", "setcore", "king", "core", "tp" -> filter(clans.ids(), args[1]);
                case "droppoint" -> filter(List.of("add", "remove", "list"), args[1]);
                case "drop" -> {
                    List<String> options = plugin.loot().tierIds();
                    options.add("clear");
                    yield filter(options, args[1]);
                }
                case "eliminate" -> filter(List.of("player", "clan"), args[1]);
                case "revive", "heal" -> filter(onlineNames(), args[1]);
                case "cutscene" -> {
                    List<String> options = cutsceneKeys();
                    options.add("stop");
                    options.add("list");
                    yield filter(options, args[1]);
                }
                default -> List.of();
            };
        }
        if (args.length == 3) {
            return switch (sub) {
                case "clan" -> {
                    String action = args[1].toLowerCase(Locale.ROOT);
                    if (action.equals("remove")) {
                        yield filter(onlineNames(), args[2]);
                    }
                    yield action.equals("create") ? List.of() : filter(clans.ids(), args[2]);
                }
                case "king" -> filter(onlineNames(), args[2]);
                case "core" -> filter(List.of("sethp", "damage", "heal", "destroy"), args[2]);
                case "tp" -> filter(List.of("spawn", "core"), args[2]);
                case "drop" -> {
                    List<String> options = new ArrayList<>(clans.dropPoints().keySet());
                    options.add("here");
                    yield filter(options, args[2]);
                }
                case "droppoint" -> args[1].equalsIgnoreCase("remove") ? filter(new ArrayList<>(clans.dropPoints().keySet()), args[2]) : List.of();
                case "eliminate" -> args[1].equalsIgnoreCase("clan") ? filter(clans.ids(), args[2]) : filter(onlineNames(), args[2]);
                case "cutscene" -> filter(clans.ids(), args[2]);
                default -> List.of();
            };
        }
        if (args.length == 4 && sub.equals("clan")) {
            String action = args[1].toLowerCase(Locale.ROOT);
            if (action.equals("add") || action.equals("leader")) {
                return filter(onlineNames(), args[3]);
            }
            if (action.equals("color")) {
                return filter(new ArrayList<>(NamedTextColor.NAMES.keys()), args[3]);
            }
        }
        return List.of();
    }

    private List<String> onlineNames() {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return names;
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lowered = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lowered)) {
                result.add(option);
            }
        }
        return result;
    }
}
