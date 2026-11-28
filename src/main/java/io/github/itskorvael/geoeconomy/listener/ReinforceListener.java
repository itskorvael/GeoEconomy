package io.github.itskorvael.geoeconomy.listener;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.inventory.Inventory;

import java.util.List;

/**
 * Keeps shops, toll signs and gates, tip jars and ATMs standing. Each feature already stops players breaking its blocks and
 * stops explosions; this covers everything else that can take one away without a player breaking it: pistons shoving a toll
 * door or the block under a sign, fire eating a fence gate, a wither or a zombie breaking blocks or doors, redstone or a villager
 * opening a toll gate for free, and hoppers moving items in or out of a tip jar or an ATM barrel.
 */
public final class ReinforceListener implements Listener {

    private final GeoEconomyPlugin plugin;

    public ReinforceListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    /** True if the block is part of a shop, a toll, a tip jar or an ATM (its sign, its chest or barrel, its gate, what holds them up). */
    public boolean covers(Block block) {
        return plugin.shops().atSign(block) != null || plugin.shops().atChest(block) != null
                || plugin.tolls().covering(block) != null
                || plugin.tips().atSign(block) != null || plugin.tips().atChest(block) != null
                || plugin.atms().atSign(block) != null || plugin.atms().atBarrel(block) != null;
    }

    // ── editing the signs ──────────────────────────────────────────────────

    /** True for the sign of a shop, toll, tip jar or ATM. */
    private boolean isOurSign(Block block) {
        return plugin.shops().atSign(block) != null || plugin.tolls().atSign(block) != null
                || plugin.tips().atSign(block) != null || plugin.atms().atSign(block) != null;
    }

    /** Nobody gets the sign editor on one of these signs, whichever way it is opened. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignOpen(io.papermc.paper.event.player.PlayerOpenSignEvent event) {
        if (isOurSign(event.getSign().getBlock())) {
            event.setCancelled(true);
        }
    }

    /**
     * A change to a sign that is already a shop, toll, tip jar or ATM is refused (the editor may have been open before it became one).
     * New signs must be written on the front: these signs only work, and only fill themselves in, on the front side.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSignChange(org.bukkit.event.block.SignChangeEvent event) {
        if (isOurSign(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        if (event.getSide() != org.bukkit.block.sign.Side.FRONT && event.line(0) != null) {
            String first = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(event.line(0)).trim().toLowerCase(java.util.Locale.ROOT);
            if (java.util.Set.of("[shop]", "[buy]", "[barter]", "[toll]", "[tip]", "[atm]").contains(first)) {
                event.setCancelled(true);
                plugin.messages().send(event.getPlayer(), "sign.front-only");
            }
        }
    }

    /**
     * The off hand is a second way to use a sign or a toll gate (dye, glow ink, honeycomb, a banknote). The features cancel the main-hand
     * click; this cancels the off-hand one too, so nothing slips through.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onOffHand(org.bukkit.event.player.PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || event.getHand() != org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
            return;
        }
        if (isOurSign(block) || plugin.tolls().gateAt(block) != null || plugin.tips().atChest(block) != null || plugin.atms().atBarrel(block) != null) {
            event.setCancelled(true);
        }
    }

    // ── pistons ────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent event) {
        if (touches(event.getBlock(), event.getDirection(), event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent event) {
        if (touches(event.getBlock(), event.getDirection(), event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    /**
     * A piston is stopped if anything it moves is protected, if it would crush something protected (a door in the way is destroyed, not
     * moved), or if it would shove away the block under a toll sign or door.
     */
    private boolean touches(Block piston, BlockFace direction, List<Block> moved) {
        if (covers(piston.getRelative(direction))) {
            return true;
        }
        for (Block block : moved) {
            if (covers(block) || covers(block.getRelative(direction)) || covers(block.getRelative(direction.getOppositeFace()))) {
                return true;
            }
        }
        return false;
    }

    // ── fire and mobs ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        if (covers(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    /** Withers, zombies breaking doors, ravagers and the like. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent event) {
        if (covers(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    /** A mob may not push a toll gate open. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityInteract(EntityInteractEvent event) {
        if (plugin.tolls().gateAt(event.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    // ── redstone ───────────────────────────────────────────────────────────

    /** A toll gate opens only when someone pays (or the owner opens it), never because a button, plate or lever powered it. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRedstone(BlockRedstoneEvent event) {
        if (event.getNewCurrent() != event.getOldCurrent() && plugin.tolls().gateAt(event.getBlock()) != null) {
            event.setNewCurrent(event.getOldCurrent());
        }
    }

    // ── hoppers ────────────────────────────────────────────────────────────

    /** A tip jar's chest and an ATM's barrel are decoration: nothing goes in or out of them. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(InventoryMoveItemEvent event) {
        if (decoration(event.getSource()) || decoration(event.getDestination())) {
            event.setCancelled(true);
        }
    }

    private boolean decoration(Inventory inventory) {
        var holder = inventory.getHolder(false);
        if (holder instanceof org.bukkit.block.Barrel barrel) {
            return plugin.atms().atBarrel(barrel.getBlock()) != null;
        }
        if (holder instanceof org.bukkit.block.Chest chest) {
            return plugin.tips().atChest(chest.getBlock()) != null;
        }
        if (holder instanceof org.bukkit.block.DoubleChest both) {
            for (var half : new org.bukkit.inventory.InventoryHolder[]{both.getLeftSide(false), both.getRightSide(false)}) {
                if (half instanceof org.bukkit.block.Chest chest && plugin.tips().atChest(chest.getBlock()) != null) {
                    return true;
                }
            }
        }
        return false;
    }
}
