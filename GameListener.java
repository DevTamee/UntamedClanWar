package com.untamed.clanwar;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import org.bukkit.block.Block;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.PlayerInventory;

// game handlers
final class GameListener implements Listener {

    private final UntamedClanWar plugin;
    private final Set<String> ownCommandLabels = new HashSet<>();

    GameListener(UntamedClanWar plugin) {
        this.plugin = plugin;
        ownCommandLabels.add("clanwar");
        ownCommandLabels.add("cw");
        PluginCommand command = plugin.getCommand("clanwar");
        if (command != null) {
            for (String alias : command.getAliases()) {
                ownCommandLabels.add(alias.toLowerCase(Locale.ROOT));
            }
        }
    }

    // players

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.game().handleJoin(event.getPlayer());
        plugin.ez().discover(event.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlaceBeacon(BlockPlaceEvent event) {
        plugin.beacons().handlePlace(event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBeaconExplode(EntityExplodeEvent event) {
        plugin.beacons().protect(event.blockList());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBeaconBlockExplode(BlockExplodeEvent event) {
        plugin.beacons().protect(event.blockList());
    }

    @EventHandler
    public void onArmorChange(PlayerArmorChangeEvent event) {
        if (event.getSlotType() == PlayerArmorChangeEvent.SlotType.HEAD) {
            plugin.game().syncKingHealth(event.getPlayer());
        }
    }

    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        plugin.ez().onPrepare(event);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.hud().forget(event.getPlayer().getUniqueId());
        plugin.invites().forget(event.getPlayer().getUniqueId());
        plugin.cutscenes().handleQuit(event.getPlayer());
        plugin.game().handleQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent event) {
        plugin.game().handleDeath(event);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        plugin.game().handleRespawn(event);
    }

    // damage

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPvp(EntityDamageByEntityEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        Player attacker = GameManager.attackerOf(event.getDamager());
        if (attacker != null && game.isDowned(attacker)) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getEntity() instanceof Player victim) || attacker == null || attacker.equals(victim)) {
            return;
        }
        Clan attackerClan = plugin.clans().getClanOf(attacker.getUniqueId());
        Clan victimClan = plugin.clans().getClanOf(victim.getUniqueId());
        if (attackerClan == null && victimClan == null) {
            return;
        }
        if (!game.isPvpOpen()) {
            event.setCancelled(true);
            return;
        }
        if (attackerClan != null && attackerClan == victimClan && !plugin.settings().friendlyFire) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning() || !(event.getEntity() instanceof Player)) {
            return;
        }
        game.handleDamage(event);
    }

    // cores and loot

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.LEFT_CLICK_BLOCK && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        if (game.isDowned(player)) {
            event.setCancelled(true);
            return;
        }
        if (plugin.loot().isDropBlock(block)) {
            if (plugin.loot().isLocked(block)) {
                event.setCancelled(true);
                if (action == Action.RIGHT_CLICK_BLOCK) {
                    plugin.loot().sendLocked(player, block);
                }
            }
            return;
        }
        if (plugin.beacons().isBeaconBlock(block)) {
            event.setCancelled(true);
            return;
        }
        Clan owner = plugin.cores().clanAt(block);
        if (owner == null) {
            return;
        }
        event.setCancelled(true);
        if (action == Action.LEFT_CLICK_BLOCK) {
            game.hitCore(player, owner);
        } else {
            plugin.heads().tryRepair(player, owner);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        if (plugin.beacons().handleBreak(event)) {
            return;
        }
        Block block = event.getBlock();
        Player player = event.getPlayer();
        if (plugin.cores().isCoreBlock(block) || plugin.loot().isDropBlock(block) || game.isDowned(player)) {
            event.setCancelled(true);
            return;
        }
        if (game.isBuildBlocked(player, block)) {
            event.setCancelled(true);
            plugin.messages().actionBar(player, "build.blocked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        Player player = event.getPlayer();
        if (game.isDowned(player)) {
            event.setCancelled(true);
            return;
        }
        if (game.isBuildBlocked(player, event.getBlock())) {
            event.setCancelled(true);
            plugin.messages().actionBar(player, "build.blocked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        Player player = event.getPlayer();
        if (game.isDowned(player) || game.isBuildBlocked(player, event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        if (!plugin.game().isRunning()) {
            return;
        }
        event.blockList().removeIf(block -> plugin.cores().isCoreBlock(block) || plugin.loot().isDropBlock(block));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        if (!plugin.game().isRunning()) {
            return;
        }
        event.blockList().removeIf(block -> plugin.cores().isCoreBlock(block) || plugin.loot().isDropBlock(block));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (plugin.game().isRunning() && touchesProtected(event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (plugin.game().isRunning() && touchesProtected(event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    private boolean touchesProtected(List<Block> blocks) {
        for (Block block : blocks) {
            if (plugin.cores().isCoreBlock(block) || plugin.loot().isDropBlock(block)) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!plugin.game().isRunning()) {
            return;
        }
        Block block = event.getBlock();
        if (plugin.cores().isCoreBlock(block) || plugin.loot().isDropBlock(block)) {
            event.setCancelled(true);
        }
    }


    @EventHandler(ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        cancelIfDowned(event.getPlayer(), event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onShootBow(EntityShootBowEvent event) {
        if (event.getEntity() instanceof Player player) {
            cancelIfDowned(player, event);
        }
    }

    private void cancelIfDowned(Player player, Cancellable event) {
        if (plugin.game().isRunning() && plugin.game().isDowned(player)) {
            event.setCancelled(true);
        }
    }

    // crown

    private static final Set<InventoryType> CROWN_OK_TOPS = EnumSet.of(
            InventoryType.ANVIL, InventoryType.ENCHANTING, InventoryType.GRINDSTONE, InventoryType.SMITHING);

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning()) {
            return;
        }
        ClickType click = event.getClick();
        boolean crownCurrent = game.isCrown(event.getCurrentItem());
        boolean crownCursor = game.isCrown(event.getCursor());
        if (!crownCurrent && !crownCursor && click != ClickType.NUMBER_KEY && click != ClickType.SWAP_OFFHAND) {
            return;
        }
        Inventory clicked = event.getClickedInventory();
        if (clicked == null) {
            if (crownCursor) {
                event.setCancelled(true);
            }
            return;
        }
        if (crownCurrent && (click == ClickType.DROP || click == ClickType.CONTROL_DROP)) {
            event.setCancelled(true);
            return;
        }
        Inventory top = event.getView().getTopInventory();
        InventoryType topType = top.getType();
        boolean topOk = CROWN_OK_TOPS.contains(topType);
        if (clicked.equals(top)) {
            if (topOk) {
                return;
            }
            PlayerInventory own = event.getWhoClicked().getInventory();
            boolean swapsCrown = switch (click) {
                case NUMBER_KEY -> event.getHotbarButton() >= 0 && game.isCrown(own.getItem(event.getHotbarButton()));
                case SWAP_OFFHAND -> game.isCrown(own.getItemInOffHand());
                default -> false;
            };
            if (crownCursor || swapsCrown) {
                event.setCancelled(true);
            }
            return;
        }
        if (crownCurrent && event.isShiftClick() && !topOk && topType != InventoryType.CRAFTING) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        GameManager game = plugin.game();
        if (!game.isRunning() || !game.isCrown(event.getOldCursor())) {
            return;
        }
        Inventory top = event.getView().getTopInventory();
        if (CROWN_OK_TOPS.contains(top.getType())) {
            return;
        }
        int topSize = top.getSize();
        for (int raw : event.getRawSlots()) {
            if (raw < topSize) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDropItem(PlayerDropItemEvent event) {
        if (plugin.game().isRunning() && plugin.game().isCrown(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCrownOnStand(PlayerInteractEntityEvent event) {
        Entity target = event.getRightClicked();
        if (!plugin.game().isRunning() || !(target instanceof ItemFrame || target instanceof ArmorStand)) {
            return;
        }
        if (plugin.game().isCrown(event.getPlayer().getInventory().getItem(event.getHand()))) {
            event.setCancelled(true);
        }
    }

    // blocked commands

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        GameManager game = plugin.game();
        Settings settings = plugin.settings();
        if (!game.isRunning() || !settings.blockCommandsEnabled) {
            return;
        }
        Player player = event.getPlayer();
        if (player.hasPermission("clanwar.bypass.commands")) {
            return;
        }
        if (settings.blockCommandsParticipantsOnly && !game.isParticipant(player)) {
            return;
        }
        String message = event.getMessage();
        int end = message.indexOf(' ');
        String label = (end == -1 ? message.substring(1) : message.substring(1, end)).toLowerCase(Locale.ROOT);
        if (label.isEmpty()) {
            return;
        }
        String bare = label.contains(":") ? label.substring(label.indexOf(':') + 1) : label;
        if (ownCommandLabels.contains(bare)) {
            return;
        }
        boolean listed = settings.blockedCommands.contains(label) || settings.blockedCommands.contains(bare);
        boolean blocked = settings.blockCommandsWhitelist ? !listed : listed;
        if (blocked) {
            event.setCancelled(true);
            plugin.messages().send(player, "commands.blocked");
        }
    }
}
