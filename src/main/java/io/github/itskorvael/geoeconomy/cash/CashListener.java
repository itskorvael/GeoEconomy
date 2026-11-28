package io.github.itskorvael.geoeconomy.cash;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Right-click a banknote to cash it; a banknote can't be used as paper in a recipe. */
public final class CashListener implements Listener {

    private final GeoEconomyPlugin plugin;

    public CashListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND
                || (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK)) {
            return;
        }
        if (plugin.cash().serial(event.getItem()) == null) {
            return;
        }
        org.bukkit.block.Block clicked = event.getClickedBlock();
        if (clicked != null && (plugin.tolls().atSign(clicked) != null || plugin.tips().atSign(clicked) != null || plugin.atms().atSign(clicked) != null)) {
            return; // paying a toll or a tip, or using an ATM, not cashing the note
        }
        event.setCancelled(true);
        if (plugin.cash().needsAtm(event.getPlayer())) {
            plugin.messages().send(event.getPlayer(), "atm.required");
            return;
        }
        redeemHeld(plugin, event.getPlayer());
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack stack : event.getInventory().getMatrix()) {
            if (plugin.cash().serial(stack) != null) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    /** Cashes the banknote in the player's main hand; false (with a message) if there isn't a good one. */
    public static boolean redeemHeld(GeoEconomyPlugin plugin, Player player) {
        Messages messages = plugin.messages();
        ItemStack held = player.getInventory().getItemInMainHand();
        String serial = plugin.cash().serial(held);
        if (serial == null) {
            messages.send(player, "cash.not-a-note");
            return false;
        }
        var result = plugin.cash().redeem(player.getUniqueId(), serial);
        if (result.result() != CashService.Result.OK) {
            messages.send(player, "cash.worthless");
            return false;
        }
        held.setAmount(held.getAmount() - 1);
        player.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
        var note = result.note();
        if (note.isBond()) {
            messages.send(player, note.bonus() > 0 ? "cash.bond-cashed" : "cash.bond-early",
                    Messages.p("amount", plugin.format(note.currency(), note.paid())), Messages.p("bonus", plugin.format(note.currency(), note.bonus())));
        } else {
            messages.send(player, "cash.cashed", Messages.p("amount", plugin.format(note.currency(), note.amount())));
        }
        return true;
    }
}
