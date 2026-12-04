package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

final class VoteManager {

    private final UntamedClanWar plugin;
    private final Map<String, Map<UUID, UUID>> votes = new HashMap<>();
    private boolean open;

    VoteManager(UntamedClanWar plugin) {
        this.plugin = plugin;
    }

    boolean isOpen() {
        return open;
    }

    void open() {
        votes.clear();
        open = true;
    }

    // Stops voting
    void close() {
        open = false;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof VoteGui) {
                player.closeInventory();
            }
        }
    }

    void clear() {
        votes.clear();
    }

    void openGuiForAll() {
        for (Clan clan : plugin.clans().all()) {
            for (UUID uuid : clan.members().keySet()) {
                Player player = Bukkit.getPlayer(uuid);
                if (player != null) {
                    openGui(player);
                }
            }
        }
    }

    void openGui(Player player) {
        Messages messages = plugin.messages();
        if (!open) {
            messages.send(player, "vote.closed");
            return;
        }
        Clan clan = plugin.clans().getClanOf(player.getUniqueId());
        if (clan == null) {
            messages.send(player, "vote.not-participant");
            return;
        }
        MemberRuntime runtime = clan.runtime(player.getUniqueId());
        if (runtime == null || runtime.state != MemberState.ALIVE) {
            messages.send(player, "vote.not-participant");
            return;
        }
        VoteGui gui = new VoteGui(plugin, clan, player.getUniqueId());
        player.openInventory(gui.getInventory());
    }

    UUID votedFor(Clan clan, UUID voter) {
        Map<UUID, UUID> clanVotes = votes.get(clan.id());
        return clanVotes != null ? clanVotes.get(voter) : null;
    }

    int countFor(Clan clan, UUID candidate) {
        Map<UUID, UUID> clanVotes = votes.get(clan.id());
        if (clanVotes == null) {
            return 0;
        }
        int count = 0;
        for (UUID chosen : clanVotes.values()) {
            if (chosen.equals(candidate)) {
                count++;
            }
        }
        return count;
    }

    // Members who can be voted
    List<UUID> candidates(Clan clan) {
        List<UUID> result = new ArrayList<>();
        for (UUID uuid : clan.members().keySet()) {
            if (isEligible(clan, uuid)) {
                result.add(uuid);
            }
        }
        return result;
    }

    private boolean isEligible(Clan clan, UUID uuid) {
        if (!clan.members().containsKey(uuid) || Bukkit.getPlayer(uuid) == null) {
            return false;
        }
        MemberRuntime runtime = clan.runtime(uuid);
        return runtime != null && runtime.state == MemberState.ALIVE;
    }

    void castVote(Player voter, UUID candidate) {
        Messages messages = plugin.messages();
        Settings settings = plugin.settings();
        if (!open) {
            messages.send(voter, "vote.closed");
            return;
        }
        Clan clan = plugin.clans().getClanOf(voter.getUniqueId());
        if (clan == null || !isEligible(clan, voter.getUniqueId())) {
            messages.send(voter, "vote.not-participant");
            return;
        }
        if (!isEligible(clan, candidate)) {
            messages.send(voter, "vote.invalid-candidate");
            return;
        }
        Map<UUID, UUID> clanVotes = votes.computeIfAbsent(clan.id(), key -> new HashMap<>());
        if (clanVotes.containsKey(voter.getUniqueId()) && !settings.voteChangeAllowed) {
            messages.send(voter, "vote.already-voted");
            return;
        }
        clanVotes.put(voter.getUniqueId(), candidate);
        messages.send(voter, "vote.cast", Placeholder.unparsed("player", clan.memberName(candidate)));
        refreshGuis(clan);
    }

    private void refreshGuis(Clan clan) {
        for (UUID uuid : clan.members().keySet()) {
            Player member = Bukkit.getPlayer(uuid);
            if (member == null) {
                continue;
            }
            if (member.getOpenInventory().getTopInventory().getHolder() instanceof VoteGui gui) {
                gui.render();
            }
        }
    }

    // Picks the king
    UUID resolve(Clan clan) {
        Map<UUID, UUID> clanVotes = votes.get(clan.id());
        Map<UUID, Integer> tally = new HashMap<>();
        if (clanVotes != null) {
            for (UUID chosen : clanVotes.values()) {
                if (isEligible(clan, chosen)) {
                    tally.merge(chosen, 1, Integer::sum);
                }
            }
        }
        if (tally.isEmpty()) {
            if (clan.leader() != null && isEligible(clan, clan.leader())) {
                return clan.leader();
            }
            List<UUID> eligible = candidates(clan);
            return eligible.isEmpty() ? null : eligible.get(ThreadLocalRandom.current().nextInt(eligible.size()));
        }
        int best = 0;
        for (int count : tally.values()) {
            best = Math.max(best, count);
        }
        List<UUID> top = new ArrayList<>();
        for (Map.Entry<UUID, Integer> entry : tally.entrySet()) {
            if (entry.getValue() == best) {
                top.add(entry.getKey());
            }
        }
        if (top.size() == 1) {
            return top.get(0);
        }
        if (clanVotes != null && clan.leader() != null) {
            UUID leaderChoice = clanVotes.get(clan.leader());
            if (leaderChoice != null && top.contains(leaderChoice)) {
                return leaderChoice;
            }
        }
        return top.get(ThreadLocalRandom.current().nextInt(top.size()));
    }
}
