package io.github.itskorvael.geoeconomy.atm;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** The ATMs on the server, kept in memory and saved to the database, and what happens at one. */
public final class AtmService {

    private final GeoEconomyPlugin plugin;
    private final Storage storage;
    private final Logger logger;
    private final Map<String, Atm> bySign = new HashMap<>();
    private final Map<String, Atm> byBarrel = new HashMap<>();

    public AtmService(GeoEconomyPlugin plugin, Storage storage, Logger logger) {
        this.plugin = plugin;
        this.storage = storage;
        this.logger = logger;
    }

    public void load() {
        bySign.clear();
        byBarrel.clear();
        for (Atm atm : storage.query("SELECT world, sx, sy, sz, bx, by, bz, owner, fee_bps, uses FROM atms",
                rs -> new Atm(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7),
                        UUID.fromString(rs.getString(8)), rs.getInt(9), rs.getInt(10)))) {
            index(atm);
        }
        logger.info(() -> "Loaded " + bySign.size() + " ATM(s).");
    }

    private void index(Atm atm) {
        bySign.put(atm.signKey(), atm);
        byBarrel.put(atm.barrelKey(), atm);
    }

    public @Nullable Atm atSign(Block block) {
        return bySign.get(Atm.key(block));
    }

    public @Nullable Atm atBarrel(Block block) {
        return byBarrel.get(Atm.key(block));
    }

    /** The ATM as it is now (fee and use count), or null if it has been taken down. */
    public @Nullable Atm current(Atm atm) {
        return bySign.get(atm.signKey());
    }

    public int countOf(UUID owner) {
        return (int) bySign.values().stream().filter(a -> a.owner().equals(owner)).count();
    }

    public Collection<Atm> all() {
        return List.copyOf(bySign.values());
    }

    public Atm add(Atm atm) {
        index(atm);
        storage.update("INSERT OR REPLACE INTO atms(world, sx, sy, sz, bx, by, bz, owner, fee_bps, uses) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                atm.world(), atm.sx(), atm.sy(), atm.sz(), atm.bx(), atm.by(), atm.bz(), atm.owner().toString(), atm.feeBps(), atm.uses());
        return atm;
    }

    public void remove(Atm atm) {
        bySign.remove(atm.signKey());
        byBarrel.remove(atm.barrelKey());
        storage.update("DELETE FROM atms WHERE world = ? AND sx = ? AND sy = ? AND sz = ?", atm.world(), atm.sx(), atm.sy(), atm.sz());
    }

    /** Counts a use of this ATM. */
    public void used(Atm atm) {
        Atm now = bySign.get(atm.signKey());
        if (now == null) {
            return;
        }
        Atm next = now.withUses(now.uses() + 1);
        index(next);
        storage.update("UPDATE atms SET uses = ? WHERE world = ? AND sx = ? AND sy = ? AND sz = ?", next.uses(), next.world(), next.sx(), next.sy(), next.sz());
    }

    // ── what an ATM does ───────────────────────────────────────────────────

    /**
     * Withdraws cash (or buys a savings bond) at this ATM. The fee goes on top to the owner, so the note is worth exactly
     * {@code amount}. Everything else is the same as the command, which the money goes through.
     */
    public CashService.Withdrawal withdraw(Atm atm, UUID player, String currency, long amount, boolean bond) {
        Ledger ledger = plugin.ledger();
        synchronized (ledger) {
            Atm now = current(atm);
            if (now == null) {
                return new CashService.Withdrawal(CashService.Result.DISABLED, null);
            }
            long fee = now.feeFor(player, amount);
            if (ledger.balance(player, currency) < amount + fee) {
                return new CashService.Withdrawal(CashService.Result.INSUFFICIENT, null);
            }
            CashService.Withdrawal result = bond ? plugin.cash().withdrawBond(player, currency, amount) : plugin.cash().withdraw(player, currency, amount);
            if (result.result() == CashService.Result.OK) {
                if (fee > 0) {
                    ledger.transferQuiet(player, now.owner(), currency, fee);
                }
                used(now);
            }
            return result;
        }
    }

    public enum ExchangeResult { OK, DISABLED, WORTHLESS, IS_A_BOND, SAME, NO_ROUTE, TOO_SMALL, TOO_BIG, HALTED, NOTE_TOO_SMALL, NOTE_TOO_BIG, REST_TOO_SMALL, UNDONE, KEPT_IN_WALLET }

    /**
     * What came of exchanging a banknote: {@code in} of the note's currency became {@code out} of the other (before the ATM's {@code fee}), and
     * {@code note} is the new banknote (or, for UNDONE, the note that was put back).
     */
    public record NoteExchange(ExchangeResult result, long in, long out, long fee, boolean routed, String via, CashService.Note note,
                               CashService.Note rest) {
        NoteExchange(ExchangeResult result, long in, long out, long fee, boolean routed, String via, CashService.Note note) {
            this(result, in, out, fee, routed, via, note, null);
        }

        static NoteExchange failed(ExchangeResult result) {
            return new NoteExchange(result, 0, 0, 0, false, "", null);
        }
    }

    /** What exchanging this note into another currency here would give, without doing it. {@code note} is always null. */
    public NoteExchange quoteNote(Atm atm, UUID player, String serial, String to) {
        return exchangeNote(atm, player, serial, to, 0, false);
    }

    /** As {@link #quoteNote(Atm, UUID, String, String)} for only {@code part} of the note (0 or the whole amount means all of it). */
    public NoteExchange quoteNote(Atm atm, UUID player, String serial, String to, long part) {
        return exchangeNote(atm, player, serial, to, part, false);
    }

    /**
     * Exchanges a plain banknote for a banknote in another currency, at the market rate. The note is cashed into the player's wallet, converted
     * through the pools, and the result made into a new note, all under the ledger's lock, so it either happens whole or not at all. The ATM
     * owner's fee comes out of what the new note would be worth (the owner uses their own ATM free). Savings bonds can't be exchanged.
     */
    public NoteExchange exchangeNote(Atm atm, UUID player, String serial, String to) {
        return exchangeNote(atm, player, serial, to, 0, true);
    }

    /**
     * Exchanges only {@code part} of a note (0 or the whole amount means all of it). What is left of the note comes back as a new note in the
     * note's own currency, which is why a part smaller than the smallest note, or leaving less than that, is refused.
     */
    public NoteExchange exchangeNote(Atm atm, UUID player, String serial, String to, long part) {
        return exchangeNote(atm, player, serial, to, part, true);
    }

    private NoteExchange exchangeNote(Atm atm, UUID player, String serial, String to, long part, boolean really) {
        Ledger ledger = plugin.ledger();
        synchronized (ledger) {
            Atm now = current(atm);
            var rules = plugin.settings().cash();
            if (now == null || !rules.enabled() || !plugin.settings().atms().enabled()) {
                return NoteExchange.failed(ExchangeResult.DISABLED);
            }
            CashService.Entry entry = plugin.cash().peek(serial);
            if (entry == null || !ledger.knows(entry.currency()) || !ledger.knows(to)) {
                return NoteExchange.failed(ExchangeResult.WORTHLESS);
            }
            if (entry.maturesAt() > 0) {
                return NoteExchange.failed(ExchangeResult.IS_A_BOND);
            }
            if (entry.currency().equals(to)) {
                return NoteExchange.failed(ExchangeResult.SAME);
            }
            long amountIn = part > 0 && part < entry.amount() ? part : entry.amount();
            long rest = entry.amount() - amountIn;
            if (rest > 0 && rest < rules.minAmount()) {
                return NoteExchange.failed(ExchangeResult.REST_TOO_SMALL);
            }
            Ledger.Swap quote = ledger.quote(entry.currency(), to, amountIn);
            if (quote.result() != Ledger.SwapResult.OK) {
                return NoteExchange.failed(switch (quote.result()) {
                    case NO_ROUTE -> ExchangeResult.NO_ROUTE;
                    case TOO_SMALL -> ExchangeResult.TOO_SMALL;
                    case TOO_BIG -> ExchangeResult.TOO_BIG;
                    case HALTED -> ExchangeResult.HALTED;
                    case SAME_CURRENCY -> ExchangeResult.SAME;
                    default -> ExchangeResult.WORTHLESS;
                });
            }
            long fee = now.feeFor(player, quote.out());
            long worth = quote.out() - fee;
            String via = quote.routed() ? plugin.nameOf(quote.hops().get(0).to()) : "";
            if (worth < rules.minAmount()) {
                return NoteExchange.failed(ExchangeResult.NOTE_TOO_SMALL);
            }
            if (worth > rules.maxAmount()) {
                return NoteExchange.failed(ExchangeResult.NOTE_TOO_BIG);
            }
            if (!really) {
                return new NoteExchange(ExchangeResult.OK, amountIn, quote.out(), fee, quote.routed(), via, null);
            }
            if (plugin.cash().redeem(player, serial).result() != CashService.Result.OK) {
                return NoteExchange.failed(ExchangeResult.WORTHLESS);
            }
            Ledger.Swap swap = ledger.exchange(player, entry.currency(), to, amountIn);
            if (swap.result() != Ledger.SwapResult.OK) { // the quote just said yes under the same lock, so this should not happen: put the note back
                CashService.Withdrawal back = plugin.cash().withdraw(player, entry.currency(), entry.amount());
                return new NoteExchange(ExchangeResult.UNDONE, entry.amount(), 0, 0, false, "", back.note());
            }
            if (fee > 0) {
                ledger.transferQuiet(player, now.owner(), to, fee);
            }
            CashService.Withdrawal made = plugin.cash().withdraw(player, to, swap.out() - fee);
            if (made.result() != CashService.Result.OK) { // cannot happen after the checks above; the money simply stays in the wallet
                return new NoteExchange(ExchangeResult.KEPT_IN_WALLET, amountIn, swap.out() - fee, fee, swap.routed(), via, null);
            }
            CashService.Note restNote = null;
            if (rest > 0) { // the money left over goes straight back into a note; if that cannot be made it simply stays in the wallet
                restNote = plugin.cash().withdraw(player, entry.currency(), rest).note();
            }
            used(now);
            return new NoteExchange(ExchangeResult.OK, amountIn, swap.out(), fee, swap.routed(), via, made.note(), restNote);
        }
    }

    public enum CombineResult { OK, DISABLED, NOT_ENOUGH, KEPT_IN_WALLET }

    /**
     * What came of combining notes: {@code used} are the serials that were spent, {@code note} is the one note that replaced them, and
     * {@code left} is how many of the offered notes were not used because the combined note would have passed the largest allowed note.
     */
    public record Combined(CombineResult result, java.util.List<String> used, CashService.Note note, long total, int left) {
        static Combined failed(CombineResult result) {
            return new Combined(result, java.util.List.of(), null, 0, 0);
        }
    }

    /**
     * Turns several plain banknotes of one currency into a single note, free of charge. The notes are cashed into the wallet and the total made
     * into one note, under the ledger's lock, so it happens whole or not at all. Smallest notes go first, and any that would push the total
     * past the largest allowed note are left alone. Savings bonds and notes of another currency in {@code serials} are ignored.
     */
    public Combined combine(Atm atm, UUID player, String currency, java.util.List<String> serials) {
        Ledger ledger = plugin.ledger();
        synchronized (ledger) {
            Atm now = current(atm);
            var rules = plugin.settings().cash();
            if (now == null || !rules.enabled() || !plugin.settings().atms().enabled() || !ledger.knows(currency)) {
                return Combined.failed(CombineResult.DISABLED);
            }
            record Carried(String id, long amount) {
            }
            java.util.List<Carried> plain = new java.util.ArrayList<>();
            for (String serial : new java.util.LinkedHashSet<>(serials)) {
                CashService.Entry entry = plugin.cash().peek(serial);
                if (entry != null && entry.maturesAt() == 0 && entry.currency().equals(currency)) {
                    plain.add(new Carried(serial, entry.amount()));
                }
            }
            plain.sort(java.util.Comparator.comparingLong(Carried::amount));
            java.util.List<Carried> chosen = new java.util.ArrayList<>();
            long total = 0;
            for (Carried note : plain) {
                if (total + note.amount() > rules.maxAmount()) {
                    break;
                }
                chosen.add(note);
                total += note.amount();
            }
            if (chosen.size() < 2 || total < rules.minAmount()) {
                return Combined.failed(CombineResult.NOT_ENOUGH);
            }
            java.util.List<String> used = new java.util.ArrayList<>();
            long cashed = 0;
            for (Carried note : chosen) {
                CashService.Withdrawal paid = plugin.cash().redeem(player, note.id());
                if (paid.result() == CashService.Result.OK) {
                    used.add(note.id());
                    cashed += paid.note().paid();
                }
            }
            if (used.isEmpty()) {
                return Combined.failed(CombineResult.NOT_ENOUGH);
            }
            CashService.Withdrawal made = plugin.cash().withdraw(player, currency, cashed);
            if (made.result() != CashService.Result.OK) { // cannot happen after the checks above; the money simply stays in the wallet
                return new Combined(CombineResult.KEPT_IN_WALLET, used, null, cashed, 0);
            }
            used(now);
            return new Combined(CombineResult.OK, used, made.note(), cashed, plain.size() - chosen.size());
        }
    }

    /** The most that can be taken out when the fee comes on top: {@code held} covers the amount and its fee. */
    public long affordable(Atm atm, UUID player, long held) {
        if (atm.feeBps() <= 0 || atm.owner().equals(player)) {
            return held;
        }
        return held * 10_000 / (10_000 + atm.feeBps());
    }
}
