package com.untamed.clanwar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

final class VoteGui implements InventoryHolder {

    private final UntamedClanWar plugin;
    private final Clan clan;
    private final UUID viewerId;
    private final Inventory inventory;
    private final Map<Integer, UUID> slotToCandidate = new HashMap<>();

    VoteGui(UntamedClanWar plugin, Clan clan, UUID viewerId) {
        this.plugin = plugin;
        this.clan = clan;
        this.viewerId = viewerId;
        int candidateCount = plugin.votes().candidates(clan).size();
        int size = Math.min(54, Math.max(9, ((candidateCount + 8) / 9) * 9));
        this.inventory = Bukkit.createInventory(this, size, plugin.messages().parse("vote.gui-title", Text.clan(clan)));
        render();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    UUID candidateAt(int slot) {
        return slotToCandidate.get(slot);
    }

    void render() {
        inventory.clear();
        slotToCandidate.clear();
        Messages messages = plugin.messages();
        VoteManager votes = plugin.votes();
        UUID selected = votes.votedFor(clan, viewerId);
        boolean showCounts = plugin.settings().voteShowCounts;
        int slot = 0;
        for (UUID candidate : votes.candidates(clan)) {
            if (slot >= inventory.getSize()) {
                break;
            }
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta meta) {
                meta.setOwningPlayer(Bukkit.getOfflinePlayer(candidate));
                meta.displayName(messages.parse("vote.item-name",
                        Placeholder.unparsed("player", clan.memberName(candidate)), Text.clan(clan))
                        .decoration(TextDecoration.ITALIC, false));
                boolean isSelected = candidate.equals(selected);
                List<Component> lore = new ArrayList<>();
                lore.add(messages.parse(isSelected ? "vote.item-lore-selected" : "vote.item-lore-click")
                        .decoration(TextDecoration.ITALIC, false));
                if (showCounts) {
                    lore.add(messages.parse("vote.item-lore-count",
                            Placeholder.unparsed("count", String.valueOf(votes.countFor(clan, candidate))))
                            .decoration(TextDecoration.ITALIC, false));
                }
                meta.lore(lore);
                if (isSelected) {
                    meta.setEnchantmentGlintOverride(true);
                }
                head.setItemMeta(meta);
            }
            inventory.setItem(slot, head);
            slotToCandidate.put(slot, candidate);
            slot++;
        }
    }
}
