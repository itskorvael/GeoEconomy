package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.command.PoolCommand;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Open a market for a pair of currencies from a menu instead of {@code /pool open}. Pick both currencies and how much of each you
 * put in; the amounts set the opening rate. If you or the pair's issuers still hold most of a currency, the first click on Open only
 * warns and a second click opens it anyway (the same warning the command gives).
 */
public final class OpenPoolMenu extends Menu {

    private @Nullable String a;
    private @Nullable String b;
    private long amountA;
    private long amountB;
    private boolean armed;

    public OpenPoolMenu(GeoEconomyPlugin plugin, Player viewer) {
        super(plugin, viewer, 4, plugin.messages().get("menu.op-title"));
    }

    /** The most of a currency this player can put in: their wallet, plus the bank if they issued it. */
    private long capacity(String currencyId) {
        long held = plugin.ledger().balance(viewer.getUniqueId(), currencyId);
        Currency c = plugin.ledger().currency(currencyId).orElse(null);
        return c != null && c.issuer().equals(viewer.getUniqueId()) ? held + c.bank() : held;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        long min = plugin.settings().exchange().minPoolAmount();

        set(10, side(a, "menu.op-a-name"), click -> pick(true));
        set(11, amountButton(a, amountA, true, min), click -> amount(true, min));
        set(15, side(b, "menu.op-b-name"), click -> pick(false));
        set(16, amountButton(b, amountB, false, min), click -> amount(false, min));

        boolean both = a != null && b != null && amountA >= min && amountB >= min;
        List<net.kyori.adventure.text.Component> info = new ArrayList<>();
        if (both) {
            info.addAll(messages.getList("menu.op-info-lore", Messages.p("a", plugin.nameOf(a)), Messages.p("b", plugin.nameOf(b)),
                    Messages.p("rate", String.format(Locale.ROOT, "%.4f", (double) amountB / amountA)),
                    Messages.p("inv", String.format(Locale.ROOT, "%.4f", (double) amountA / amountB))));
        } else {
            info.addAll(messages.getList("menu.op-info-need"));
        }
        set(13, Icons.item(Material.EMERALD, messages.get("menu.op-info-name"), info));

        boolean exists = a != null && b != null && plugin.ledger().pool(a, b).isPresent();
        String risk = a != null && b != null ? plugin.riskNote(viewer.getUniqueId(), a, b) : "";
        if (!risk.isEmpty()) {
            set(4, Icons.item(Material.REDSTONE_TORCH, messages.get("menu.warn-name"), List.of(messages.get("menu.warn-line", Messages.p("list", risk)))));
        }
        if (exists) {
            set(22, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.op-exists-name"), messages.getList("menu.op-exists-lore")));
        } else if (!both) {
            set(22, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.op-open-bad"), messages.getList("menu.op-open-bad-lore", Messages.p("min", Messages.minorText(min)))));
        } else if (!risk.isEmpty() && !armed) {
            set(22, Icons.item(Material.ORANGE_CONCRETE, messages.get("menu.op-open-warn"), messages.getList("menu.op-open-warn-lore")), click -> {
                armed = true;
                refresh();
            });
        } else {
            set(22, Icons.item(Material.LIME_CONCRETE, messages.get("menu.op-open-name"), messages.getList("menu.op-open-lore")), click -> openPool());
        }
        set(31, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new MyPoolsMenu(plugin, viewer, 0).open());
    }

    private net.kyori.adventure.text.Component name(String key, @Nullable String id) {
        return plugin.messages().get(key, Messages.p("name", id == null ? "?" : plugin.nameOf(id)));
    }

    private org.bukkit.inventory.ItemStack side(@Nullable String id, String nameKey) {
        Messages messages = plugin.messages();
        if (id == null) {
            return Icons.item(Material.GOLD_NUGGET, messages.get(nameKey), messages.getList("menu.op-side-none-lore"));
        }
        return Icons.item(Icons.forCurrency(plugin, id), name("menu.op-side-set", id),
                messages.getList("menu.op-side-lore", Messages.p("held", plugin.format(id, plugin.ledger().balance(viewer.getUniqueId(), id)))));
    }

    private org.bukkit.inventory.ItemStack amountButton(@Nullable String id, long value, boolean first, long min) {
        Messages messages = plugin.messages();
        if (id == null) {
            return Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.op-amount-name"), messages.getList("menu.op-amount-need-currency"));
        }
        return Icons.item(Material.EMERALD, messages.get("menu.op-amount-set", Messages.p("amount", plugin.format(id, value))),
                messages.getList("menu.op-amount-lore", Messages.p("max", plugin.format(id, capacity(id)))));
    }

    private void pick(boolean first) {
        Runnable self = this::open;
        String other = first ? b : a;
        new CurrencyPickerMenu(plugin, viewer, plugin.messages().get("menu.op-pick-title"),
                c -> !c.id().equals(other) && capacity(c.id()) > 0, chosen -> {
            if (first) {
                if (!chosen.equals(a)) {
                    a = chosen;
                    amountA = 0;
                }
            } else if (!chosen.equals(b)) {
                b = chosen;
                amountB = 0;
            }
            armed = false;
            self.run();
        }, self).open();
    }

    private void amount(boolean first, long min) {
        String id = first ? a : b;
        if (id == null) {
            return;
        }
        Runnable self = this::open;
        long max = capacity(id);
        new StepperMenu(plugin, viewer, plugin.messages().get("menu.op-amount-title", Messages.p("name", plugin.nameOf(id))), id,
                first ? amountA : amountB, min, max, v -> List.of(plugin.messages().get("menu.op-amount-detail", Messages.p("max", plugin.format(id, max)))),
                value -> {
                    if (first) {
                        amountA = value;
                    } else {
                        amountB = value;
                    }
                    armed = false;
                    self.run();
                }, self).open();
    }

    private void openPool() {
        Messages messages = plugin.messages();
        if (a == null || b == null) {
            return;
        }
        Ledger.Opened opened = plugin.ledger().openPool(viewer.getUniqueId(), a, b, amountA, amountB);
        switch (opened.result()) {
            case OK -> {
                messages.send(viewer, "pool.opened", Messages.p("a", plugin.format(a, amountA)), Messages.p("b", plugin.format(b, amountB)));
                Bukkit.broadcast(messages.prefixed("pool.announce", Messages.p("player", viewer.getName()),
                        Messages.p("rate", MarketMenu.rate(plugin, opened.pool(), a))));
                new MyPoolsMenu(plugin, viewer, 0).open();
                return;
            }
            case SAME_CURRENCY -> messages.send(viewer, "pool.same");
            case EXISTS -> messages.send(viewer, "pool.exists");
            case TOO_SMALL -> messages.send(viewer, "pool.too-small", Messages.p("min", Messages.minorText(plugin.settings().exchange().minPoolAmount())));
            case INSUFFICIENT -> messages.send(viewer, "pool.insufficient");
            case VESTING -> PoolCommand.vesting(plugin, viewer, a, b);
            default -> messages.send(viewer, "generic.bad-amount");
        }
        armed = false;
        refresh();
    }
}
