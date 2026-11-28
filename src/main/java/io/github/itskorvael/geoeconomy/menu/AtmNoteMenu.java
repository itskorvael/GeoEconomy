package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashSet;
import java.util.Set;

/** Pick which banknote you carry to exchange for a note in another currency. Savings bonds are left out: they can't be exchanged. */
public final class AtmNoteMenu extends Menu {

    private final Atm atm;
    private final Runnable back;

    public AtmNoteMenu(GeoEconomyPlugin plugin, Player viewer, Atm atm, Runnable back) {
        super(plugin, viewer, 5, plugin.messages().get("menu.atm-note-title"));
        this.atm = atm;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Set<String> seen = new LinkedHashSet<>();
        int slot = 0;
        for (ItemStack stack : viewer.getInventory().getStorageContents()) {
            String serial = plugin.cash().serial(stack);
            if (serial == null || !seen.add(serial) || slot >= 36) {
                continue;
            }
            CashService.Entry entry = plugin.cash().peek(serial);
            if (entry == null || entry.maturesAt() > 0 || plugin.ledger().currency(entry.currency()).isEmpty()) {
                continue;
            }
            String shown = plugin.format(entry.currency(), entry.amount());
            set(slot++, Icons.item(Material.PAPER, messages.get("menu.atm-note-item-name", Messages.p("amount", shown)),
                    messages.getList("menu.atm-note-item-lore", Messages.p("currency", plugin.nameOf(entry.currency())), Messages.p("serial", serial.substring(0, 8)))),
                    click -> new AtmNoteTargetMenu(plugin, viewer, atm, serial, () -> new AtmNoteMenu(plugin, viewer, atm, back).open()).open());
        }
        if (slot == 0) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.atm-note-none-name"), messages.getList("menu.atm-note-none-lore")));
        }
        set(40, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }
}
