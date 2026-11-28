package io.github.itskorvael.geoeconomy.cash;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;
import io.github.itskorvael.geoeconomy.util.TimeFormat;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Paper cash: money turned into a banknote item that can be traded, stored or dropped, and turned back into money by whoever
 * holds it. The money sits in a system account while the note exists, so every unit stays accounted for. A note is real only
 * if its serial is on file and unspent, so a copied or renamed item is worth nothing. Handing cash over is private: nothing
 * about it reaches the public ledger (staff can look a player's notes up). A savings bond is a note that matures: the issuer's
 * bank sets the interest aside when it is bought, and pays it out only if the bond is cashed after its maturity date.
 */
public final class CashService {

    public enum Result { OK, DISABLED, UNKNOWN_CURRENCY, TOO_SMALL, TOO_BIG, INSUFFICIENT, NOT_A_NOTE, WORTHLESS, NO_BONDS, BANK_SHORT, TOO_LITTLE, WRONG_CURRENCY, IS_A_BOND }

    /** A note that was just made or cashed. {@code maturesAt} and {@code bonus} are set for a bond; {@code paid} is what a cashing paid out. */
    public record Note(String id, String currency, long amount, long maturesAt, long bonus, long paid) {
        public Note(String id, String currency, long amount) {
            this(id, currency, amount, 0, 0, amount);
        }

        public boolean isBond() {
            return maturesAt > 0;
        }
    }

    public record Withdrawal(Result result, @Nullable Note note) {
    }

    /** A note spent or made at a shop: the change note (or the payout note), and the issuer's shop tax that went to the bank. */
    public record ShopPayment(Result result, @Nullable Note note, long tax) {
    }

    /** What a note on file says. */
    public record Entry(String currency, long amount, long maturesAt, long bonus, String issuer) {
    }

    /** A line of a player's note history, for staff. */
    public record History(String id, String currency, long amount, boolean bond, long createdAt, String issuer, String redeemedBy, long redeemedAt) {
    }

    private final GeoEconomyPlugin plugin;
    private final Storage storage;
    private final Ledger ledger;
    private final UUID account = Ledger.escrowAccount("geoeconomy-notes");
    private final NamespacedKey key;

    public CashService(GeoEconomyPlugin plugin, Storage storage, Ledger ledger) {
        this.plugin = plugin;
        this.storage = storage;
        this.ledger = ledger;
        this.key = new NamespacedKey(plugin, "note");
    }

    public void load() {
        ledger.registerSystemAccount(account, "notes");
    }

    /** True when this player has to use an ATM (cash.require-atm) instead of the commands. */
    public boolean needsAtm(org.bukkit.entity.Player player) {
        Settings settings = plugin.settings();
        return settings.cash().requireAtm() && settings.cash().enabled() && settings.atms().enabled() && !player.hasPermission("geoeconomy.atm.bypass");
    }

    private Settings.Cash rules() {
        return plugin.settings().cash();
    }

    /** Turns money into a note: takes it from the player into the notes account and files the serial. */
    public Withdrawal withdraw(UUID player, String currency, long amount) {
        return make(player, currency, amount, false);
    }

    /** Turns money into a savings bond of the currency (the issuer set a rate): the interest is set aside from the bank now. */
    public Withdrawal withdrawBond(UUID player, String currency, long amount) {
        return make(player, currency, amount, true);
    }

    private Withdrawal make(UUID player, String currency, long amount, boolean bond) {
        synchronized (ledger) {
            Settings.Cash rules = rules();
            if (!rules.enabled()) {
                return new Withdrawal(Result.DISABLED, null);
            }
            Currency c = ledger.currency(currency).orElse(null);
            if (c == null) {
                return new Withdrawal(Result.UNKNOWN_CURRENCY, null);
            }
            if (amount < rules.minAmount()) {
                return new Withdrawal(Result.TOO_SMALL, null);
            }
            if (amount > rules.maxAmount()) {
                return new Withdrawal(Result.TOO_BIG, null);
            }
            long bonus = 0;
            long matures = 0;
            if (bond) {
                if (!plugin.settings().bonds().enabled() || c.bondBps() <= 0) {
                    return new Withdrawal(Result.NO_BONDS, null);
                }
                bonus = amount * c.bondBps() / 10_000;
                matures = System.currentTimeMillis() + plugin.settings().bonds().days() * 86_400_000L;
            }
            if (ledger.balance(player, currency) < amount) {
                return new Withdrawal(Result.INSUFFICIENT, null);
            }
            if (bonus > 0 && ledger.bankReserve(account, currency, bonus) != Ledger.BankResult.OK) {
                return new Withdrawal(Result.BANK_SHORT, null);
            }
            if (ledger.transferQuiet(player, account, currency, amount) != Ledger.TransferResult.OK) {
                if (bonus > 0) {
                    ledger.bankReturn(account, currency, bonus);
                }
                return new Withdrawal(Result.INSUFFICIENT, null);
            }
            String id = UUID.randomUUID().toString();
            storage.update("INSERT INTO notes(id, currency, amount, issuer, created_at, redeemed, kind, matures_at, bonus) VALUES(?, ?, ?, ?, ?, 0, ?, ?, ?)",
                    id, currency, amount, player.toString(), System.currentTimeMillis(), bond ? "BOND" : "NOTE", matures, bonus);
            storage.audit(bond ? "BOND_ISSUED" : "NOTE_ISSUED", player.toString(), id + " " + amount + " " + currency);
            return new Withdrawal(Result.OK, new Note(id, currency, amount, matures, bonus, amount));
        }
    }

    /** What a note says on file, if it is real and unspent. */
    public @Nullable Entry peek(String noteId) {
        storage.flush(); // a note made a moment ago may still be waiting to be written; it must be found
        return storage.query("SELECT currency, amount, matures_at, bonus, issuer FROM notes WHERE id = ? AND redeemed = 0",
                rs -> new Entry(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getString(5)), noteId).stream().findFirst().orElse(null);
    }

    /** Cashes a note: pays its value to the player and spends the serial. A bond pays its interest only once it has matured. */
    public Withdrawal redeem(UUID player, String noteId) {
        synchronized (ledger) {
            Entry row = peek(noteId);
            if (row == null || !ledger.knows(row.currency())) {
                return new Withdrawal(Result.WORTHLESS, null);
            }
            long now = System.currentTimeMillis();
            boolean matured = row.maturesAt() > 0 && now >= row.maturesAt();
            long pay = row.amount() + (matured ? row.bonus() : 0);
            if (ledger.transferQuiet(account, player, row.currency(), pay) != Ledger.TransferResult.OK) {
                return new Withdrawal(Result.WORTHLESS, null);
            }
            if (row.maturesAt() > 0 && !matured && row.bonus() > 0) {
                ledger.bankReturn(account, row.currency(), row.bonus());
            }
            storage.update("UPDATE notes SET redeemed = 1, redeemed_by = ?, redeemed_at = ? WHERE id = ?", player.toString(), now, noteId);
            storage.audit(row.maturesAt() > 0 ? "BOND_CASHED" : "NOTE_CASHED", player.toString(), noteId + " " + pay + " " + row.currency());
            return new Withdrawal(Result.OK, new Note(noteId, row.currency(), row.amount(), row.maturesAt(), matured ? row.bonus() : 0, pay));
        }
    }

    /**
     * Spends part of a plain note at a toll: {@code fare} goes to {@code owner}, the note is used up, and the rest comes back as a
     * new note (the {@code note} of the result; null when nothing is left).
     */
    public Withdrawal payToll(UUID owner, String noteId, String currency, long fare) {
        return spend("NOTE_TOLL", owner, noteId, currency, fare);
    }

    /** Spends part of a plain note on a fare (a train ride): same as a toll, recorded as a fare. */
    public Withdrawal payFare(UUID owner, String noteId, String currency, long fare) {
        return spend("NOTE_FARE", owner, noteId, currency, fare);
    }

    private Withdrawal spend(String audit, UUID owner, String noteId, String currency, long fare) {
        ShopPayment paid = spend(audit, owner, noteId, currency, fare, false);
        return new Withdrawal(paid.result(), paid.note());
    }

    /**
     * Spends part of a plain note in a shop: {@code price} is paid to {@code owner} less the issuer's shop tax (which goes to the
     * currency's bank), the note is used up, and the rest comes back as a new note. Nothing reaches the public ledger.
     */
    public ShopPayment payShop(UUID owner, String noteId, String currency, long price) {
        return spend("NOTE_SHOP", owner, noteId, currency, price, true);
    }

    private ShopPayment spend(String audit, UUID owner, String noteId, String currency, long fare, boolean taxed) {
        synchronized (ledger) {
            Entry row = peek(noteId);
            if (row == null || !ledger.knows(row.currency())) {
                return new ShopPayment(Result.WORTHLESS, null, 0);
            }
            if (row.maturesAt() > 0) {
                return new ShopPayment(Result.IS_A_BOND, null, 0);
            }
            if (!row.currency().equals(currency)) {
                return new ShopPayment(Result.WRONG_CURRENCY, null, 0);
            }
            if (row.amount() < fare) {
                return new ShopPayment(Result.TOO_LITTLE, null, 0);
            }
            long tax = 0;
            if (taxed) {
                Ledger.Sale sale = ledger.saleQuiet(account, owner, currency, fare);
                if (sale.result() != Ledger.TransferResult.OK) {
                    return new ShopPayment(Result.WORTHLESS, null, 0);
                }
                tax = sale.tax();
            } else if (ledger.transferQuiet(account, owner, currency, fare) != Ledger.TransferResult.OK) {
                return new ShopPayment(Result.WORTHLESS, null, 0);
            }
            long now = System.currentTimeMillis();
            storage.update("UPDATE notes SET redeemed = 1, redeemed_by = ?, redeemed_at = ? WHERE id = ?", owner.toString(), now, noteId);
            long change = row.amount() - fare;
            Note changeNote = null;
            if (change > 0) {
                String id = UUID.randomUUID().toString();
                storage.update("INSERT INTO notes(id, currency, amount, issuer, created_at, redeemed, kind, matures_at, bonus) VALUES(?, ?, ?, ?, ?, 0, 'NOTE', 0, 0)",
                        id, currency, change, row.issuer(), now);
                changeNote = new Note(id, currency, change);
            }
            storage.audit(audit, owner.toString(), noteId + " fare " + fare + " " + currency + (changeNote == null ? "" : " change " + changeNote.id()));
            return new ShopPayment(Result.OK, changeNote, tax);
        }
    }

    /**
     * A shop that buys pays its seller in a banknote: {@code price} leaves the shop owner's wallet, the issuer's shop tax goes to the
     * bank, and the rest is made into a note for the seller (the {@code note} of the result). Nothing reaches the public ledger.
     */
    public ShopPayment payoutNote(UUID shopOwner, String currency, long price) {
        synchronized (ledger) {
            if (!rules().enabled()) {
                return new ShopPayment(Result.DISABLED, null, 0);
            }
            if (ledger.balance(shopOwner, currency) < price) {
                return new ShopPayment(Result.INSUFFICIENT, null, 0);
            }
            Ledger.Sale sale = ledger.saleQuiet(shopOwner, account, currency, price);
            if (sale.result() != Ledger.TransferResult.OK) {
                return new ShopPayment(Result.INSUFFICIENT, null, 0);
            }
            long worth = price - sale.tax(); // an issuer's tax is capped well under 100%, so this is always positive
            String id = UUID.randomUUID().toString();
            storage.update("INSERT INTO notes(id, currency, amount, issuer, created_at, redeemed, kind, matures_at, bonus) VALUES(?, ?, ?, ?, ?, 0, 'NOTE', 0, 0)",
                    id, currency, worth, shopOwner.toString(), System.currentTimeMillis());
            storage.audit("NOTE_SHOP_PAYOUT", shopOwner.toString(), id + " " + worth + " " + currency);
            return new ShopPayment(Result.OK, new Note(id, currency, worth), sale.tax());
        }
    }

    /** A removed currency makes its notes worthless. */
    public void currencyRemoved(String currency) {
        storage.update("DELETE FROM notes WHERE currency = ? AND redeemed = 0", currency);
    }

    /** How much money is held in unspent notes, per the books. */
    public long outstanding(String currency) {
        return ledger.balance(account, currency);
    }

    /** Notes a player made or cashed, newest first (for staff; cash is private to everyone else). */
    public List<History> historyOf(UUID player, int limit) {
        storage.flush();
        return storage.query("SELECT id, currency, amount, kind, created_at, issuer, redeemed_by, redeemed_at FROM notes WHERE issuer = ? OR redeemed_by = ? "
                        + "ORDER BY created_at DESC LIMIT ?",
                rs -> new History(rs.getString(1), rs.getString(2), rs.getLong(3), "BOND".equals(rs.getString(4)), rs.getLong(5), rs.getString(6),
                        rs.getString(7) == null ? "" : rs.getString(7), rs.getLong(8)), player.toString(), player.toString(), limit);
    }

    // ── the item ───────────────────────────────────────────────────────────

    public ItemStack item(Note note, String issuerName) {
        Messages messages = plugin.messages();
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        String shown = plugin.format(note.currency(), note.amount());
        List<Component> lore;
        if (note.isBond()) {
            meta.displayName(messages.get("cash.bond-name", Messages.p("amount", shown)));
            lore = messages.getList("cash.bond-lore", Messages.p("amount", shown), Messages.p("issuer", issuerName),
                    Messages.p("serial", note.id().substring(0, 8)), Messages.p("full", plugin.format(note.currency(), note.amount() + note.bonus())),
                    Messages.p("date", java.time.LocalDate.ofInstant(java.time.Instant.ofEpochMilli(note.maturesAt()), java.time.ZoneId.systemDefault())));
        } else {
            meta.displayName(messages.get("cash.item-name", Messages.p("amount", shown)));
            lore = messages.getList("cash.item-lore", Messages.p("amount", shown), Messages.p("issuer", issuerName),
                    Messages.p("serial", note.id().substring(0, 8)), Messages.p("currency", plugin.nameOf(note.currency())));
        }
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, note.id());
        item.setItemMeta(meta);
        return item;
    }

    /** The serial of a banknote item, or null if the item isn't one. */
    public @Nullable String serial(@Nullable ItemStack item) {
        if (item == null || item.getType() != Material.PAPER || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    /** A short "in 3d 4h" for a bond's date, used by messages. */
    public static String until(long millis) {
        return TimeFormat.format(Math.max(0, millis - System.currentTimeMillis()));
    }
}
