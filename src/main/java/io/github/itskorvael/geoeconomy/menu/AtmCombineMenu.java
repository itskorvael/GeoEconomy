package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.atm.AtmService;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Put the plain banknotes you carry in one currency into a single note. It costs nothing. Savings bonds are left alone. */
public final class AtmCombineMenu extends Menu {

    private static final int MAX_CURRENCIES = 18;

    private final Atm atm;
    private final Runnable back;

    public AtmCombineMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, Runnable back) {
        super(plugin, viewer, 3, plugin.messages().get("menu.atm-combine-title"));
        this.atm = atm;
        this.back = back;
    }

    /** The serials of the plain notes carried, grouped by currency. */
    private Map<String, List<String>> carried() {
        Map<String, List<String>> byCurrency = new LinkedHashMap<>();
        for (ItemStack stack : viewer.getInventory().getStorageContents()) {
            String serial = plugin.cash().serial(stack);
            if (serial == null) {
                continue;
            }
            CashService.Entry entry = plugin.cash().peek(serial);
            if (entry == null || entry.maturesAt() > 0 || plugin.ledger().currency(entry.currency()).isEmpty()) {
                continue;
            }
            List<String> serials = byCurrency.computeIfAbsent(entry.currency(), key -> new ArrayList<>());
            if (!serials.contains(serial)) {
                serials.add(serial);
            }
        }
        return byCurrency;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        int slot = 0;
        for (Map.Entry<String, List<String>> group : carried().entrySet()) {
            if (group.getValue().size() < 2 || slot >= MAX_CURRENCIES) {
                continue;
            }
            String currency = group.getKey();
            long total = 0;
            for (String serial : group.getValue()) {
                total += plugin.cash().peek(serial).amount();
            }
            List<String> serials = group.getValue();
            set(slot++, Icons.item(Icons.forCurrency(plugin, currency),
                    messages.get("menu.atm-combine-item-name", Messages.p("currency", plugin.nameOf(currency)), Messages.p("count", serials.size())),
                    messages.getList("menu.atm-combine-item-lore", Messages.p("total", plugin.format(currency, total)))), click -> combine(currency, serials));
        }
        if (slot == 0) {
            set(13, Icons.item(Material.BARRIER, messages.get("menu.atm-combine-none-name"), messages.getList("menu.atm-combine-none-lore")));
        }
        set(22, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    private void combine(String currency, List<String> serials) {
        Messages messages = plugin.messages();
        AtmService.Combined result = plugin.atms().combine(atm, viewer.getUniqueId(), currency, serials);
        switch (result.result()) {
            case OK, KEPT_IN_WALLET -> {
                // take the spent notes out of the inventory, then hand over the new one
                ItemStack[] contents = viewer.getInventory().getStorageContents();
                for (int i = 0; i < contents.length; i++) {
                    String serial = plugin.cash().serial(contents[i]);
                    if (serial != null && result.used().contains(serial)) {
                        ItemStack stack = contents[i];
                        stack.setAmount(stack.getAmount() - 1);
                        viewer.getInventory().setItem(i, stack.getAmount() <= 0 ? null : stack);
                    }
                }
                if (result.result() == AtmService.CombineResult.KEPT_IN_WALLET) {
                    messages.send(viewer, "atm.combine-kept", Messages.p("total", plugin.format(currency, result.total())));
                } else {
                    for (ItemStack left : viewer.getInventory().addItem(plugin.cash().item(result.note(), viewer.getName())).values()) {
                        viewer.getWorld().dropItemNaturally(viewer.getLocation(), left);
                    }
                    messages.send(viewer, "atm.combined", Messages.p("count", result.used().size()), Messages.p("total", plugin.format(currency, result.total())));
                    if (result.left() > 0) {
                        messages.send(viewer, "atm.combined-left", Messages.p("count", result.left()),
                                Messages.p("max", plugin.format(currency, plugin.settings().cash().maxAmount())));
                    }
                    viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.0f);
                }
            }
            case NOT_ENOUGH -> messages.send(viewer, "atm.combine-not-enough");
            case DISABLED -> messages.send(viewer, "atm.disabled");
        }
        refresh();
    }
}
