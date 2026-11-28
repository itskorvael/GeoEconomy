package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.cash.CashListener;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Pay banknotes into your wallet: the one in your hand, or every note you carry. Savings bonds that haven't matured are left alone. */
public final class AtmDepositMenu extends Menu {

    private final Atm atm;
    private final Runnable back;

    public AtmDepositMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, Runnable back) {
        super(plugin, viewer, 3, plugin.messages().get("menu.atm-deposit-title"));
        this.atm = atm;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        int notes = 0;
        for (ItemStack stack : viewer.getInventory().getStorageContents()) {
            if (stack != null && plugin.cash().serial(stack) != null) {
                notes++;
            }
        }
        set(4, Icons.item(Material.PAPER, messages.get("menu.atm-deposit-info-name"), messages.getList("menu.atm-deposit-info-lore", Messages.p("count", notes))));
        set(11, Icons.item(Material.PAPER, messages.get("menu.atm-deposit-hand-name"), messages.getList("menu.atm-deposit-hand-lore")), click -> depositHeld());
        set(15, Icons.item(Material.CHEST, messages.get("menu.atm-deposit-all-name"), messages.getList("menu.atm-deposit-all-lore")), click -> depositAll());
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    /** True (with a message) when this is a savings bond that hasn't matured: the ATM won't cash it early. */
    private boolean tooEarly(String serial) {
        CashService.Entry entry = plugin.cash().peek(serial);
        return entry != null && entry.maturesAt() > System.currentTimeMillis();
    }

    private void depositHeld() {
        Messages messages = plugin.messages();
        String serial = plugin.cash().serial(viewer.getInventory().getItemInMainHand());
        if (serial != null) {
            CashService.Entry entry = plugin.cash().peek(serial);
            if (entry != null && tooEarly(serial)) {
                messages.send(viewer, "atm.bond-early", Messages.p("date", LocalDate.ofInstant(Instant.ofEpochMilli(entry.maturesAt()), ZoneId.systemDefault())));
                return;
            }
        }
        if (CashListener.redeemHeld(plugin, viewer)) {
            plugin.atms().used(atm);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
        }
        refresh();
    }

    private void depositAll() {
        Messages messages = plugin.messages();
        Map<String, Long> totals = new LinkedHashMap<>();
        int cashed = 0;
        int waiting = 0;
        ItemStack[] contents = viewer.getInventory().getStorageContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack stack = contents[slot];
            String serial = plugin.cash().serial(stack);
            if (serial == null) {
                continue;
            }
            if (tooEarly(serial)) {
                waiting++;
                continue;
            }
            var result = plugin.cash().redeem(viewer.getUniqueId(), serial);
            if (result.result() == CashService.Result.OK) {
                cashed++;
                totals.merge(result.note().currency(), result.note().paid(), Long::sum);
                stack.setAmount(stack.getAmount() - 1);
                viewer.getInventory().setItem(slot, stack.getAmount() <= 0 ? null : stack);
            }
        }
        if (cashed == 0) {
            messages.send(viewer, waiting > 0 ? "atm.only-early-bonds" : "atm.no-notes");
            return;
        }
        List<String> parts = new ArrayList<>();
        totals.forEach((currency, sum) -> parts.add(plugin.format(currency, sum)));
        messages.send(viewer, "atm.deposited", Messages.p("count", cashed), Messages.p("amounts", String.join(", ", parts)));
        if (waiting > 0) {
            messages.send(viewer, "atm.bonds-kept", Messages.p("count", waiting));
        }
        plugin.atms().used(atm);
        viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.2f);
        refresh();
    }
}
