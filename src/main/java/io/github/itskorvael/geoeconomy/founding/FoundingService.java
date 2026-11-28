package io.github.itskorvael.geoeconomy.founding;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.Symbols;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * What it costs to found a currency and what keeps one alive: an item price that depends on the symbol (short and
 * special symbols cost more), a deposit that is given back once the currency is really used, a slow upkeep burn on what
 * the issuer holds, and the removal of currencies nobody uses. Prices are items taken from the founder's inventory; a
 * refund for a player who is offline waits for them and is handed over when they next join.
 */
public final class FoundingService {

    private static final long DAY = 86_400_000L;

    /** The two prices of a new currency: {@code fee} is gone for good, {@code deposit} may come back. */
    public record Cost(int fee, int deposit) {
        public int total() {
            return fee + deposit;
        }
    }

    private final GeoEconomyPlugin plugin;
    private final Storage storage;
    private final Ledger ledger;
    private final Set<String> warned = new HashSet<>();

    public FoundingService(GeoEconomyPlugin plugin, Storage storage, Ledger ledger) {
        this.plugin = plugin;
        this.storage = storage;
        this.ledger = ledger;
    }

    private Settings.Founding rules() {
        return plugin.settings().founding();
    }

    // ── the price ──────────────────────────────────────────────────────────

    /** What founding a currency with this symbol costs (a symbol that isn't allowed is priced as the deposit alone). */
    public Cost cost(String symbol) {
        Settings.Founding rules = rules();
        int fee = 0;
        String clean = Symbols.clean(symbol, plugin.settings().currencies().symbols()).orElse(null);
        if (clean != null) {
            fee += rules.symbolPrice().getOrDefault(clean.codePointCount(0, clean.length()), 0);
            if (clean.codePoints().anyMatch(cp -> !((cp >= 'A' && cp <= 'Z') || (cp >= '0' && cp <= '9')))) {
                fee += rules.specialExtra();
            }
        }
        return new Cost(fee, rules.deposit());
    }

    public Material material() {
        Material found = Material.matchMaterial(rules().item());
        return found != null && found.isItem() ? found : Material.DIAMOND;
    }

    /** The price item as words, e.g. {@code diamond}. */
    public String itemName() {
        return material().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** How many plain (unnamed, unenchanted) price items the inventory holds. */
    public int count(Inventory inventory) {
        Material material = material();
        int total = 0;
        for (ItemStack stack : inventory.getStorageContents()) {
            if (stack != null && stack.getType() == material && !stack.hasItemMeta()) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    /** Takes {@code amount} price items; false (and nothing taken) if the inventory doesn't hold that many. */
    public boolean take(Inventory inventory, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (count(inventory) < amount) {
            return false;
        }
        Material material = material();
        int left = amount;
        for (int slot = 0; slot < inventory.getSize() && left > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack == null || stack.getType() != material || stack.hasItemMeta()) {
                continue;
            }
            int taken = Math.min(left, stack.getAmount());
            left -= taken;
            if (taken == stack.getAmount()) {
                inventory.setItem(slot, null);
            } else {
                stack.setAmount(stack.getAmount() - taken);
                inventory.setItem(slot, stack);
            }
        }
        return left == 0;
    }

    /** Takes the price from a founder whose currency was just created, and keeps the deposit on file. */
    public void charge(Player founder, Currency currency, Cost cost) {
        take(founder.getInventory(), cost.total());
        if (cost.deposit() > 0) {
            storage.update("INSERT OR REPLACE INTO deposits(currency, player, item, amount, created_at) VALUES(?, ?, ?, ?, ?)",
                    currency.id(), founder.getUniqueId().toString(), material().name(), cost.deposit(), System.currentTimeMillis());
        }
        storage.audit("FOUNDING_COST", founder.getUniqueId().toString(), currency.name() + " fee " + cost.fee() + " deposit " + cost.deposit() + " " + material());
    }

    /** The deposit held for a currency, 0 if none. */
    public int depositOf(String currency) {
        storage.flush(); // see our own writes
        return storage.query("SELECT amount FROM deposits WHERE currency = ?", rs -> rs.getInt(1), currency)
                .stream().findFirst().orElse(0);
    }

    /** A removed currency's deposit is not returned. */
    public void forfeit(String currency) {
        if (depositOf(currency) > 0) {
            storage.audit("DEPOSIT_FORFEITED", "founding", currency);
        }
        storage.update("DELETE FROM deposits WHERE currency = ?", currency);
        warned.remove(currency);
    }

    // ── the periodic check ─────────────────────────────────────────────────

    /** Refunds deposits that are due, charges upkeep and removes currencies nobody uses. Runs on the main thread. */
    public void process(long now) {
        refunds(now);
        Settings.Upkeep upkeep = plugin.settings().upkeep();
        List<Currency> all = new ArrayList<>(ledger.currencies());
        for (Currency currency : all) {
            if (upkeep.percentPerMonth() > 0) {
                ledger.upkeep(currency.id(), now, upkeep.percentPerMonth());
            }
        }
        if (upkeep.unusedDays() > 0) {
            for (Currency currency : all) {
                checkUnused(currency.id(), now);
            }
        }
    }

    private void refunds(long now) {
        Settings.Founding rules = rules();
        record Row(String currency, UUID player, String item, int amount) {
        }
        List<Row> rows = storage.query("SELECT currency, player, item, amount FROM deposits",
                rs -> new Row(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getInt(4)));
        for (Row row : rows) {
            Currency currency = ledger.currency(row.currency()).orElse(null);
            if (currency == null) {
                storage.update("DELETE FROM deposits WHERE currency = ?", row.currency());
                continue;
            }
            boolean old = now - currency.createdAt() >= rules.refundDays() * DAY;
            boolean used = ledger.holdersExcept(currency.id(), currency.issuer()) >= rules.refundHolders()
                    && (!rules.refundNeedsMarket() || !ledger.poolsOf(currency.id()).isEmpty());
            if (old && used) {
                storage.update("DELETE FROM deposits WHERE currency = ?", row.currency());
                give(row.player(), row.item(), row.amount());
                storage.audit("DEPOSIT_REFUNDED", row.player().toString(), currency.name() + " " + row.amount() + " " + row.item());
                Player online = Bukkit.getPlayer(row.player());
                if (online != null) {
                    plugin.messages().send(online, "founding.refunded", Messages.p("amount", row.amount()),
                            Messages.p("item", row.item().toLowerCase(Locale.ROOT).replace('_', ' ')), Messages.p("name", currency.name()));
                }
            }
        }
    }

    /** Marks a currency nobody uses (or clears the mark), warns its issuer, and removes it once the time is up. */
    public void checkUnused(String currencyId, long now) {
        Settings.Upkeep upkeep = plugin.settings().upkeep();
        Currency currency = ledger.currency(currencyId).orElse(null);
        if (currency == null || upkeep.unusedDays() <= 0) {
            return;
        }
        if (!ledger.isUnused(currency.id())) {
            if (currency.unusedSince() != 0) {
                ledger.unusedSince(currency.id(), 0);
                warned.remove(currency.id());
            }
            return;
        }
        if (currency.unusedSince() == 0) {
            ledger.unusedSince(currency.id(), now);
            return;
        }
        long left = upkeep.unusedDays() * DAY - (now - currency.unusedSince());
        if (left <= 0) {
            forfeit(currency.id());
            plugin.deleteCurrency("upkeep", currency.id());
            Bukkit.broadcast(plugin.messages().prefixed("founding.unused-removed", Messages.p("name", currency.name()),
                    Messages.p("symbol", currency.symbol())));
        } else if (left <= upkeep.warnDays() * DAY && warned.add(currency.id())) {
            Player issuer = Bukkit.getPlayer(currency.issuer());
            if (issuer != null) {
                plugin.messages().send(issuer, "founding.unused-warning", Messages.p("name", currency.name()),
                        Messages.p("left", io.github.itskorvael.geoeconomy.util.TimeFormat.format(left)),
                        Messages.p("holders", rules().refundHolders()));
            }
        }
    }

    // ── handing items over ─────────────────────────────────────────────────

    private void give(UUID player, String item, int amount) {
        Player online = Bukkit.getPlayer(player);
        if (online != null) {
            deliver(online, item, amount);
        } else {
            storage.update("INSERT INTO pending_items(player, item, amount) VALUES(?, ?, ?)", player.toString(), item, amount);
        }
    }

    private static void deliver(Player player, String item, int amount) {
        Material material = Material.matchMaterial(item);
        if (material == null || !material.isItem()) {
            material = Material.DIAMOND;
        }
        int left = amount;
        while (left > 0) {
            int chunk = Math.min(left, material.getMaxStackSize());
            for (ItemStack overflow : player.getInventory().addItem(new ItemStack(material, chunk)).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), overflow);
            }
            left -= chunk;
        }
    }

    /** On join: hands over refunds that were waiting for the player. */
    public void deliverPending(Player player) {
        record Row(long id, String item, int amount) {
        }
        storage.flush(); // a delete from the last call may still be queued, and must not be delivered twice
        List<Row> rows = storage.query("SELECT id, item, amount FROM pending_items WHERE player = ?",
                rs -> new Row(rs.getLong(1), rs.getString(2), rs.getInt(3)), player.getUniqueId().toString());
        for (Row row : rows) {
            storage.update("DELETE FROM pending_items WHERE id = ?", row.id());
            deliver(player, row.item(), row.amount());
            plugin.messages().send(player, "founding.refunded-waiting", Messages.p("amount", row.amount()),
                    Messages.p("item", row.item().toLowerCase(Locale.ROOT).replace('_', ' ')));
        }
    }
}
