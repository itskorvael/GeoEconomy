package io.github.itskorvael.geoeconomy.ledger;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.storage.Storage;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Every balance, bank and pool. There is no built-in currency: everything is a
 * player-created currency, identified by its lower-case name.
 *
 * <p>All state changes happen inside one lock, so shops, commands and other
 * plugins can call in from any thread and a transfer or exchange is always
 * all-or-nothing. State is held in memory and written behind to SQLite; writes
 * are queued while the lock is held, so they reach the database in the same
 * order they happened. Amounts are minor units (hundredths).
 *
 * <p>Most rules are set by the players involved: each issuer sets their own
 * trading fee and shop tax (within a cap), anyone can add liquidity to a pool
 * and earn a share of its fees, and every currency has a public ledger of
 * what its issuer has done.
 */
public final class Ledger {

    private static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9]{2,15}");
    private static final Set<String> RESERVED = Set.of("all", "none", "me", "self", "bank", "main");

    public enum TransferResult { OK, INVALID, SAME_ACCOUNT, INSUFFICIENT, UNKNOWN_CURRENCY }

    public enum CreateResult { OK, BAD_NAME, BAD_SYMBOL, NAME_TAKEN, SYMBOL_TAKEN, SUPPLY_RANGE, LIMIT_REACHED }

    public record Created(CreateResult result, Currency currency) {
    }

    public enum BankResult { OK, UNKNOWN_CURRENCY, NOT_ISSUER, INSUFFICIENT, INVALID, VESTING }

    public enum SettingResult { OK, UNKNOWN_CURRENCY, NOT_ISSUER, OUT_OF_RANGE }

    public enum PoolResult { OK, UNKNOWN_CURRENCY, SAME_CURRENCY, EXISTS, TOO_SMALL, INSUFFICIENT, VESTING }

    public record Opened(PoolResult result, MarketPool pool) {
    }

    public enum LiquidityResult { OK, UNKNOWN_CURRENCY, NO_POOL, TOO_SMALL, INSUFFICIENT, NOTHING_TO_REMOVE, LOCKED, VESTING }

    /** The outcome of adding or removing liquidity: how much of each currency moved and how many shares changed hands. */
    public record Liquidity(LiquidityResult result, long amountX, long amountY, long shares) {
        static Liquidity failed(LiquidityResult result) {
            return new Liquidity(result, 0, 0, 0);
        }
    }

    /** What a provider owns in one pool right now. */
    public record Position(MarketPool pool, long shares, long valueA, long valueB) {
    }

    public enum SwapResult { OK, UNKNOWN_CURRENCY, SAME_CURRENCY, NO_ROUTE, TOO_SMALL, TOO_BIG, HALTED, INSUFFICIENT, INVALID }

    /** One leg of an exchange: {@code in} of {@code from} goes into the pool, {@code out} of {@code to} comes out. */
    public record Hop(MarketPool pool, String from, String to, long in, long fee, long net, long out) {
    }

    /** A (possibly executed) conversion and the route it took. */
    public record Swap(SwapResult result, long in, long out, List<Hop> hops) {
        static Swap failed(SwapResult result) {
            return new Swap(result, 0, 0, List.of());
        }

        /** True if the trade went through an intermediate currency. */
        public boolean routed() {
            return hops.size() > 1;
        }
    }

    /** A payment that may carry the issuer's tax: the payer paid the full amount, the payee got it less {@code tax}. */
    public record Sale(TransferResult result, long tax) {
    }

    private final Storage storage;
    private final Supplier<Settings> settings;

    private final Map<UUID, Map<String, Long>> balances = new HashMap<>();
    private final Set<UUID> accounts = new HashSet<>();
    private final Map<String, Currency> currencies = new LinkedHashMap<>();
    private final Map<String, MarketPool> pools = new LinkedHashMap<>();
    private final Map<UUID, String> systemAccounts = new HashMap<>();
    private int eventsSincePrune;

    public Ledger(Storage storage, Supplier<Settings> settings) {
        this.storage = storage;
        this.settings = settings;
    }

    public synchronized void load() {
        balances.clear();
        accounts.clear();
        currencies.clear();
        pools.clear();
        for (UUID account : storage.query("SELECT player FROM accounts", rs -> UUID.fromString(rs.getString(1)))) {
            accounts.add(account);
        }
        for (Currency currency : storage.query("SELECT * FROM currencies", rs -> {
            Currency loaded = new Currency(
                    rs.getString("id"), rs.getString("name"), rs.getString("symbol"),
                    UUID.fromString(rs.getString("issuer")), rs.getLong("created_at"), rs.getLong("supply"),
                    rs.getLong("bank"), rs.getInt("fee_bps"), rs.getInt("tax_bps"));
            loaded.payout(rs.getLong("payout_allowance"), rs.getLong("payout_at"));
            loaded.upkeepAt(rs.getLong("upkeep_at"));
            loaded.unusedSince(rs.getLong("unused_since"));
            loaded.bondBps(rs.getInt("bond_bps"));
            loaded.icon(rs.getString("icon"));
            loaded.description(rs.getString("description"));
            return loaded;
        })) {
            currencies.put(currency.id(), currency);
        }
        for (MarketPool pool : storage.query("SELECT * FROM pools", rs -> {
            MarketPool loaded = new MarketPool(rs.getString("a"), rs.getString("b"), UUID.fromString(rs.getString("opener")),
                    rs.getLong("opened_at"), rs.getLong("reserve_a"), rs.getLong("reserve_b"));
            loaded.totalShares(rs.getLong("total_shares"));
            return loaded;
        })) {
            pools.put(pool.key(), pool);
        }
        storage.query("SELECT a, b, player, shares, locked_until FROM pool_shares", rs -> {
            MarketPool pool = pools.get(MarketPool.key(rs.getString(1), rs.getString(2)));
            if (pool != null) {
                pool.setShares(UUID.fromString(rs.getString(3)), rs.getLong(4));
                pool.lockUntil(UUID.fromString(rs.getString(3)), rs.getLong(5));
            }
            return null;
        });
        for (MarketPool pool : pools.values()) {
            if (pool.totalShares() == 0) { // a pool saved before shares existed belongs to whoever opened it
                long initial = initialShares(pool.reserve(pool.a()), pool.reserve(pool.b()));
                pool.totalShares(initial);
                pool.setShares(pool.opener(), initial);
                persistPool(pool);
                persistShares(pool, pool.opener());
            }
        }
        storage.query("SELECT player, currency, amount FROM balances", rs -> {
            balances.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new HashMap<>())
                    .put(rs.getString(2), rs.getLong(3));
            return null;
        });
    }

    // ── accounts & balances ────────────────────────────────────────────────

    public synchronized boolean hasAccount(UUID player) {
        return accounts.contains(player);
    }

    /** Opens the account. Returns false if it already existed. */
    public synchronized boolean createAccount(UUID player) {
        if (!accounts.add(player)) {
            return false;
        }
        storage.update("INSERT OR IGNORE INTO accounts(player, created_at) VALUES(?, ?)",
                player.toString(), System.currentTimeMillis());
        return true;
    }

    public synchronized long balance(UUID player, String currency) {
        Map<String, Long> owned = balances.get(player);
        return owned == null ? 0 : owned.getOrDefault(currency, 0L);
    }

    /** Every non-zero balance a player holds, by currency name. */
    public synchronized Map<String, Long> balances(UUID player) {
        Map<String, Long> out = new LinkedHashMap<>();
        balances.getOrDefault(player, Map.of()).entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> out.put(e.getKey(), e.getValue()));
        return out;
    }

    /**
     * Adds money out of thin air: the player gets {@code amount} <em>new</em> units and the currency's
     * supply grows by the same amount. Only plugins that know classic Vault (rewards, ExileBounty
     * payouts) do this; everything inside GeoEconomy moves existing units instead.
     */
    public synchronized boolean deposit(UUID player, String currency, long amount) {
        Currency c = currencies.get(currency);
        if (amount < 0 || c == null) {
            return false;
        }
        createAccount(player);
        long current = balance(player, currency);
        if (current > Long.MAX_VALUE - amount || c.supply() > Long.MAX_VALUE - amount) {
            return false;
        }
        setSupply(c, c.supply() + amount);
        setBalance(player, currency, current + amount);
        if (isBig(c, amount)) {
            record(c, "MINT", "vault", player.toString(), amount, "new units created for a plugin");
        }
        return true;
    }

    /**
     * Removes money for good: takes {@code amount} from the player and shrinks the currency's supply by
     * the same amount (fees, purchases from plugins that only know classic Vault).
     */
    public synchronized boolean withdraw(UUID player, String currency, long amount) {
        Currency c = currencies.get(currency);
        if (amount < 0 || c == null) {
            return false;
        }
        createAccount(player);
        long current = balance(player, currency);
        if (current < amount) {
            return false;
        }
        setBalance(player, currency, current - amount);
        setSupply(c, c.supply() - amount);
        if (isBig(c, amount)) {
            record(c, "BURN", player.toString(), "vault", amount, "units destroyed for a plugin");
        }
        return true;
    }

    private void setSupply(Currency c, long supply) {
        c.supply(supply);
        storage.update("UPDATE currencies SET supply = ? WHERE id = ?", supply, c.id());
    }

    public synchronized TransferResult transfer(UUID from, UUID to, String currency, long amount) {
        return move(from, to, currency, amount, true);
    }

    /** As {@link #transfer}, but nothing is written to the public ledger (cash changing hands is private). */
    public synchronized TransferResult transferQuiet(UUID from, UUID to, String currency, long amount) {
        return move(from, to, currency, amount, false);
    }

    private TransferResult move(UUID from, UUID to, String currency, long amount, boolean publicRecord) {
        Currency c = currencies.get(currency);
        if (amount <= 0) {
            return TransferResult.INVALID;
        }
        if (from.equals(to)) {
            return TransferResult.SAME_ACCOUNT;
        }
        if (c == null) {
            return TransferResult.UNKNOWN_CURRENCY;
        }
        createAccount(from);
        createAccount(to);
        if (balance(from, currency) < amount) {
            return TransferResult.INSUFFICIENT;
        }
        if (balance(to, currency) > Long.MAX_VALUE - amount) {
            return TransferResult.INVALID;
        }
        setBalance(from, currency, balance(from, currency) - amount);
        setBalance(to, currency, balance(to, currency) + amount);
        if (publicRecord && isBig(c, amount)) {
            record(c, "BIG_PAY", label(from), label(to), amount, "");
        }
        return TransferResult.OK;
    }

    /**
     * A payment for something sold in a shop. The payer pays the full {@code amount}; the issuer's tax on shop
     * sales (if the issuer set one) goes into the currency's bank and the payee gets the rest.
     */
    public synchronized Sale sale(UUID payer, UUID payee, String currency, long amount) {
        return sale(payer, payee, currency, amount, true);
    }

    /** As {@link #sale}, but nothing is written to the public ledger (a shop sale paid with a banknote is private). */
    public synchronized Sale saleQuiet(UUID payer, UUID payee, String currency, long amount) {
        return sale(payer, payee, currency, amount, false);
    }

    private Sale sale(UUID payer, UUID payee, String currency, long amount, boolean publicRecord) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return new Sale(TransferResult.UNKNOWN_CURRENCY, 0);
        }
        if (amount <= 0) {
            return new Sale(TransferResult.INVALID, 0);
        }
        if (payer.equals(payee)) {
            return new Sale(TransferResult.SAME_ACCOUNT, 0);
        }
        createAccount(payer);
        createAccount(payee);
        long tax = amount * c.taxBps() / Amm.BPS;
        if (balance(payer, currency) < amount) {
            return new Sale(TransferResult.INSUFFICIENT, 0);
        }
        if (balance(payee, currency) > Long.MAX_VALUE - (amount - tax)) {
            return new Sale(TransferResult.INVALID, 0);
        }
        setBalance(payer, currency, balance(payer, currency) - amount);
        setBalance(payee, currency, balance(payee, currency) + amount - tax);
        if (tax > 0) {
            setBank(c, c.bank() + tax);
        }
        if (publicRecord && isBig(c, amount)) {
            record(c, "BIG_SALE", payer.toString(), payee.toString(), amount, tax > 0 ? "tax " + tax : "");
        }
        return new Sale(TransferResult.OK, tax);
    }

    private void setBalance(UUID player, String currency, long amount) {
        balances.computeIfAbsent(player, k -> new HashMap<>()).put(currency, amount);
        storage.update("INSERT INTO balances(player, currency, amount) VALUES(?, ?, ?) "
                + "ON CONFLICT(player, currency) DO UPDATE SET amount = excluded.amount",
                player.toString(), currency, amount);
    }

    // ── currencies ─────────────────────────────────────────────────────────

    public synchronized Collection<Currency> currencies() {
        return List.copyOf(currencies.values());
    }

    public synchronized Optional<Currency> currency(String id) {
        return Optional.ofNullable(currencies.get(id));
    }

    public synchronized boolean knows(String id) {
        return currencies.containsKey(id);
    }

    /** Turns what a player typed (a currency name or its symbol) into a currency id. */
    public synchronized Optional<String> resolve(String input) {
        String key = input.toLowerCase(Locale.ROOT);
        if (currencies.containsKey(key)) {
            return Optional.of(key);
        }
        String typed = java.text.Normalizer.normalize(input, java.text.Normalizer.Form.NFKC);
        for (Currency currency : currencies.values()) {
            if (currency.symbol().equalsIgnoreCase(typed)) {
                return Optional.of(currency.id());
            }
        }
        return Optional.empty();
    }

    /** Players other than {@code except} holding any of this currency. */
    public synchronized int holdersExcept(String currency, UUID except) {
        return holders(currency) - (balance(except, currency) > 0 && !systemAccounts.containsKey(except) ? 1 : 0);
    }

    /** True if nobody but the issuer holds this currency and no market trades it. */
    public synchronized boolean isUnused(String currency) {
        Currency c = currencies.get(currency);
        return c != null && holdersExcept(currency, c.issuer()) == 0 && poolsOf(currency).isEmpty();
    }

    public synchronized void unusedSince(String currency, long since) {
        Currency c = currencies.get(currency);
        if (c != null) {
            c.unusedSince(since);
            storage.update("UPDATE currencies SET unused_since = ? WHERE id = ?", since, currency);
        }
    }

    /**
     * Charges upkeep: burns {@code percentPerMonth} of what the issuer controls (the bank first, then their wallet) in
     * proportion to the time since the last charge. Returns what was burned; the supply shrinks by the same amount.
     */
    public synchronized long upkeep(String currency, long now, double percentPerMonth) {
        Currency c = currencies.get(currency);
        if (c == null || percentPerMonth <= 0) {
            return 0;
        }
        if (c.upkeepAt() == 0) {
            setUpkeepAt(c, now);
            return 0;
        }
        double months = (now - c.upkeepAt()) / (30 * DAY_MILLIS);
        long held = c.bank() + balance(c.issuer(), currency);
        long due = (long) (held * percentPerMonth / 100.0 * months);
        if (due <= 0) {
            return 0; // too little time has passed to be worth a whole minor unit; keep counting from the old date
        }
        long fromBank = Math.min(c.bank(), due);
        long fromWallet = Math.min(balance(c.issuer(), currency), due - fromBank);
        long burned = fromBank + fromWallet;
        if (fromBank > 0) {
            setBank(c, c.bank() - fromBank);
        }
        if (fromWallet > 0) {
            setBalance(c.issuer(), currency, balance(c.issuer(), currency) - fromWallet);
        }
        setSupply(c, c.supply() - burned);
        setUpkeepAt(c, now);
        storage.audit("UPKEEP", "upkeep", c.id() + " " + burned);
        record(c, "UPKEEP", "upkeep", c.issuer().toString(), burned, "upkeep on what the issuer holds");
        return burned;
    }

    private void setUpkeepAt(Currency c, long now) {
        c.upkeepAt(now);
        storage.update("UPDATE currencies SET upkeep_at = ? WHERE id = ?", now, c.id());
    }

    /** Players holding any of this currency. */
    public synchronized int holders(String currency) {
        int count = 0;
        for (Map.Entry<UUID, Map<String, Long>> entry : balances.entrySet()) {
            if (!systemAccounts.containsKey(entry.getKey()) && entry.getValue().getOrDefault(currency, 0L) > 0) {
                count++;
            }
        }
        return count;
    }

    /** Units sitting in player wallets (and in the escrow accounts other plugins hold in trust). */
    public synchronized long inWallets(String currency) {
        long total = 0;
        for (Map<String, Long> owned : balances.values()) {
            total += owned.getOrDefault(currency, 0L);
        }
        return total;
    }

    /** Units sitting in pools. */
    public synchronized long inPools(String currency) {
        long total = 0;
        for (MarketPool pool : pools.values()) {
            if (pool.has(currency)) {
                total += pool.reserve(currency);
            }
        }
        return total;
    }

    public synchronized int issuedBy(UUID player) {
        int count = 0;
        for (Currency currency : currencies.values()) {
            if (currency.issuer().equals(player)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Creates a currency with a fixed {@code supply}. The issuer keeps a small
     * share in their wallet (creator-share-percent) and the rest goes into the
     * currency's bank, which they use to hand it out. It starts with the server's
     * default trading fee and no tax; the issuer can change both.
     */
    public synchronized Created create(UUID issuer, String name, String symbol, long supply) {
        Settings.Currencies rules = settings.get().currencies();
        if (!NAME.matcher(name).matches() || RESERVED.contains(name.toLowerCase(Locale.ROOT))) {
            return new Created(CreateResult.BAD_NAME, null);
        }
        String cleanSymbol = Symbols.clean(symbol, rules.symbols()).orElse(null);
        if (cleanSymbol == null) {
            return new Created(CreateResult.BAD_SYMBOL, null);
        }
        symbol = cleanSymbol;
        if (resolve(name).isPresent()) {
            return new Created(CreateResult.NAME_TAKEN, null);
        }
        if (resolve(symbol).isPresent()) {
            return new Created(CreateResult.SYMBOL_TAKEN, null);
        }
        if (supply < rules.minSupply() * 100 || supply > rules.maxSupply() * 100) {
            return new Created(CreateResult.SUPPLY_RANGE, null);
        }
        if (issuedBy(issuer) >= rules.maxPerPlayer()) {
            return new Created(CreateResult.LIMIT_REACHED, null);
        }
        long share = supply * rules.creatorSharePercent() / 100; // supply is capped well below the overflow point
        Currency currency = new Currency(name.toLowerCase(Locale.ROOT), name, symbol,
                issuer, System.currentTimeMillis(), supply, supply - share, settings.get().exchange().feeBps(), 0);
        currencies.put(currency.id(), currency);
        storage.update("INSERT INTO currencies(id, name, symbol, issuer, created_at, supply, bank, fee_bps, tax_bps) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)",
                currency.id(), currency.name(), currency.symbol(), issuer.toString(), currency.createdAt(),
                currency.supply(), currency.bank(), currency.feeBps(), currency.taxBps());
        createAccount(issuer);
        if (share > 0) {
            setBalance(issuer, currency.id(), share);
        }
        storage.audit("CREATE_CURRENCY", issuer.toString(), currency.name() + " supply " + supply + " issuer share " + share);
        record(currency, "CREATE", issuer.toString(), "", supply, "issuer kept " + Money.plain(share) + " " + currency.symbol());
        return new Created(CreateResult.OK, currency);
    }

    // ── removing a currency ────────────────────────────────────────────────

    /** What removing a currency destroys, for the confirmation and the report. */
    public record Removal(String id, String name, String symbol, long supply, long bank, long inWallets, int holders, int pools) {
    }

    /** What {@link #delete} would do, without doing it. */
    public synchronized Optional<Removal> removalPreview(String id) {
        Currency c = currencies.get(id);
        return c == null ? Optional.empty()
                : Optional.of(new Removal(c.id(), c.name(), c.symbol(), c.supply(), c.bank(), inWallets(id), holders(id), poolsOf(id).size()));
    }

    /**
     * Removes a currency for good: every balance, the bank, escrow held in it and its public ledger disappear, and so does
     * its supply. Pools with it are dissolved so that no OTHER currency loses a unit: the other side of each pool is paid out to
     * the pool's providers in proportion to their shares (any rounding left over goes to that currency's bank).
     */
    public synchronized Optional<Removal> delete(String actor, String id) {
        Currency gone = currencies.get(id);
        if (gone == null) {
            return Optional.empty();
        }
        Removal summary = removalPreview(id).orElseThrow();
        for (MarketPool pool : poolsOf(id)) {
            dissolve(pool, gone, actor);
        }
        for (Map<String, Long> owned : balances.values()) {
            owned.remove(id);
        }
        storage.update("DELETE FROM balances WHERE currency = ?", id);
        currencies.remove(id);
        storage.update("DELETE FROM currencies WHERE id = ?", id);
        storage.update("DELETE FROM ledger_events WHERE currency = ?", id);
        storage.audit("DELETE_CURRENCY", actor, gone.name() + " (" + gone.symbol() + ") supply " + summary.supply()
                + " wallets " + summary.inWallets() + " bank " + summary.bank() + " pools " + summary.pools());
        return Optional.of(summary);
    }

    private void dissolve(MarketPool pool, Currency gone, String actor) {
        Currency kept = currencies.get(pool.other(gone.id()));
        long reserve = pool.reserve(kept.id());
        long total = pool.totalShares();
        long paid = 0;
        if (total > 0) {
            for (Map.Entry<UUID, Long> provider : pool.providers().entrySet()) {
                long out = BigInteger.valueOf(reserve).multiply(BigInteger.valueOf(provider.getValue()))
                        .divide(BigInteger.valueOf(total)).longValueExact();
                if (out > 0) {
                    createAccount(provider.getKey());
                    setBalance(provider.getKey(), kept.id(), balance(provider.getKey(), kept.id()) + out);
                    paid += out;
                }
            }
        }
        if (reserve > paid) {
            setBank(kept, kept.bank() + (reserve - paid));
        }
        pools.remove(pool.key());
        storage.update("DELETE FROM pools WHERE a = ? AND b = ?", pool.a(), pool.b());
        storage.update("DELETE FROM pool_shares WHERE a = ? AND b = ?", pool.a(), pool.b());
        storage.update("DELETE FROM price_history WHERE pool = ?", pool.key());
        record(kept, "POOL_CLOSED", actor, "", reserve, "the pool with the removed currency " + gone.symbol() + " was closed and paid out to its providers");
    }

    // ── issuer-set terms ───────────────────────────────────────────────────

    /** The issuer sets the interest savings bonds of their currency pay (0 = no bonds), up to the server's cap. */
    public synchronized SettingResult setBond(UUID actor, String currency, int bps) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return SettingResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return SettingResult.NOT_ISSUER;
        }
        if (bps < 0 || bps > settings.get().bonds().maxBps()) {
            return SettingResult.OUT_OF_RANGE;
        }
        int old = c.bondBps();
        c.bondBps(bps);
        storage.update("UPDATE currencies SET bond_bps = ? WHERE id = ?", bps, c.id());
        record(c, "SETTING", actor.toString(), "", bps, "bond interest " + percent(old) + " -> " + percent(bps));
        return SettingResult.OK;
    }

    /** Moves units from a currency's bank to an account for good reasons of its own (bond interest); counts against the payout limit. */
    public synchronized BankResult bankReserve(UUID account, String currency, long amount) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return BankResult.UNKNOWN_CURRENCY;
        }
        if (amount <= 0) {
            return BankResult.INVALID;
        }
        if (c.bank() < amount) {
            return BankResult.INSUFFICIENT;
        }
        long now = System.currentTimeMillis();
        if (amount > available(c, now)) {
            return BankResult.VESTING;
        }
        createAccount(account);
        setBank(c, c.bank() - amount);
        setBalance(account, currency, balance(account, currency) + amount);
        spendPayout(c, amount, now);
        return BankResult.OK;
    }

    /** Puts units back into a currency's bank from an account that was holding them (an unearned bond bonus). */
    public synchronized boolean bankReturn(UUID account, String currency, long amount) {
        Currency c = currencies.get(currency);
        if (c == null || amount <= 0 || balance(account, currency) < amount) {
            return false;
        }
        setBalance(account, currency, balance(account, currency) - amount);
        setBank(c, c.bank() + amount);
        return true;
    }

    /** Longest description an issuer may write. */
    public static final int MAX_DESCRIPTION = 80;

    /** The issuer picks the item shown for the currency in menus ({@code material} is a Bukkit item name; the caller has checked it). */
    public synchronized SettingResult setIcon(UUID actor, String currency, String material) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return SettingResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return SettingResult.NOT_ISSUER;
        }
        c.icon(material);
        storage.update("UPDATE currencies SET icon = ? WHERE id = ?", c.icon(), c.id());
        record(c, "SETTING", actor.toString(), "", 0, "menu icon to " + material.toLowerCase(Locale.ROOT).replace('_', ' '));
        return SettingResult.OK;
    }

    /** The issuer writes a short description (empty clears it). Control and formatting characters are dropped. */
    public synchronized SettingResult setDescription(UUID actor, String currency, String text) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return SettingResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return SettingResult.NOT_ISSUER;
        }
        String clean = text == null ? "" : text.replaceAll("[\\p{Cntrl}\u00a7]", "").trim();
        if (clean.length() > MAX_DESCRIPTION) {
            return SettingResult.OUT_OF_RANGE;
        }
        c.description(clean);
        storage.update("UPDATE currencies SET description = ? WHERE id = ?", clean, c.id());
        record(c, "SETTING", actor.toString(), "", 0, clean.isEmpty() ? "removed its description" : "description");
        return SettingResult.OK;
    }

    /** The issuer sets the fee charged when their currency is paid into a pool. Capped by the server. */
    public synchronized SettingResult setFee(UUID actor, String currency, int bps) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return SettingResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return SettingResult.NOT_ISSUER;
        }
        if (bps < 0 || bps > settings.get().exchange().maxFeeBps()) {
            return SettingResult.OUT_OF_RANGE;
        }
        int old = c.feeBps();
        c.feeBps(bps);
        storage.update("UPDATE currencies SET fee_bps = ? WHERE id = ?", bps, c.id());
        record(c, "SETTING", actor.toString(), "", bps, "trading fee " + percent(old) + " -> " + percent(bps));
        return SettingResult.OK;
    }

    /** The issuer sets the tax taken from shop sales priced in their currency. Capped by the server. */
    public synchronized SettingResult setTax(UUID actor, String currency, int bps) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return SettingResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return SettingResult.NOT_ISSUER;
        }
        if (bps < 0 || bps > settings.get().shops().maxTaxBps()) {
            return SettingResult.OUT_OF_RANGE;
        }
        int old = c.taxBps();
        c.taxBps(bps);
        storage.update("UPDATE currencies SET tax_bps = ? WHERE id = ?", bps, c.id());
        record(c, "SETTING", actor.toString(), "", bps, "shop tax " + percent(old) + " -> " + percent(bps));
        return SettingResult.OK;
    }

    private static String percent(int bps) {
        return String.format(Locale.ROOT, "%.2f%%", bps / 100.0);
    }

    // ── for other plugins that hold money in trust ─────────────────────────

    /** A stable account for a plugin to hold money in trust (bounties, deposits...). Units in it still count toward the supply. */
    public static UUID escrowAccount(String plugin) {
        return UUID.nameUUIDFromBytes(("geoeconomy:escrow:" + plugin.toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Registers an account as belonging to a plugin rather than a player: it isn't counted as a holder, and the public
     * ledger shows {@code system:<label>} instead of an id.
     */
    public synchronized void registerSystemAccount(UUID account, String label) {
        systemAccounts.put(account, "system:" + label);
        createAccount(account);
    }

    private String label(UUID account) {
        String system = systemAccounts.get(account);
        return system != null ? system : account.toString();
    }

    /**
     * Takes {@code amount + fee} from the payer in one step: {@code amount} into the plugin's escrow account and
     * {@code fee} into the currency's bank (where it grows the issuer's treasury). Nothing happens unless the payer can
     * cover both.
     */
    public synchronized TransferResult escrow(UUID payer, UUID escrowAccount, String currency, long amount, long fee, String feeNote) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return TransferResult.UNKNOWN_CURRENCY;
        }
        if (amount <= 0 || fee < 0 || amount > Long.MAX_VALUE - fee) {
            return TransferResult.INVALID;
        }
        createAccount(payer);
        createAccount(escrowAccount);
        if (balance(payer, currency) < amount + fee) {
            return TransferResult.INSUFFICIENT;
        }
        if (balance(escrowAccount, currency) > Long.MAX_VALUE - amount) {
            return TransferResult.INVALID;
        }
        setBalance(payer, currency, balance(payer, currency) - amount - fee);
        setBalance(escrowAccount, currency, balance(escrowAccount, currency) + amount);
        if (fee > 0) {
            setBank(c, c.bank() + fee);
            record(c, "FEE", label(payer), "", fee, feeNote);
        }
        return TransferResult.OK;
    }

    /** Moves {@code amount} from an account into a currency's bank (a fee, a toll, a penalty). */
    public synchronized BankResult payIntoBank(String reason, UUID from, String currency, long amount) {
        Currency c = currencies.get(currency);
        return c == null ? BankResult.UNKNOWN_CURRENCY : moveToBank(c, from, amount, label(from), "FEE", reason);
    }

    // ── banks ──────────────────────────────────────────────────────────────

    /** The issuer pays {@code amount} out of their currency's bank to a player. */
    public synchronized BankResult bankPay(UUID actor, String currency, UUID to, long amount) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return BankResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return BankResult.NOT_ISSUER;
        }
        long now = System.currentTimeMillis();
        if (amount > 0 && amount <= c.bank() && amount > available(c, now)) {
            return BankResult.VESTING;
        }
        BankResult result = moveFromBank(c, to, amount, actor.toString(), "BANK_PAY");
        if (result == BankResult.OK) {
            spendPayout(c, amount, now);
        }
        return result;
    }

    // ── vesting: how fast the bank may pay out ─────────────────────────────

    private static final double DAY_MILLIS = 86_400_000.0;

    /** Whether the bank's payout limit is on at all. */
    public boolean vestingOn() {
        return settings.get().safety().vestPercentPerDay() > 0;
    }

    /** What a currency's bank may pay out in one day, in minor units ({@code Long.MAX_VALUE} when there is no limit). */
    public synchronized long payoutPerDay(String currency) {
        Currency c = currencies.get(currency);
        return c == null || !vestingOn() ? Long.MAX_VALUE : (long) (c.supply() * settings.get().safety().vestPercentPerDay() / 100.0);
    }

    /** What the bank could pay out right now (also counts what the issuer moves from the bank into a pool). */
    public synchronized long payoutAvailable(String currency) {
        Currency c = currencies.get(currency);
        return c == null ? 0 : available(c, System.currentTimeMillis());
    }

    /** The most the allowance can build up to, in minor units. */
    public synchronized long payoutCap(String currency) {
        Currency c = currencies.get(currency);
        return c == null || !vestingOn() ? Long.MAX_VALUE : cap(c);
    }

    private long cap(Currency c) {
        Settings.Safety safety = settings.get().safety();
        return (long) (c.supply() * safety.vestPercentPerDay() / 100.0 * safety.vestBurstDays());
    }

    private long available(Currency c, long now) {
        if (!vestingOn()) {
            return Long.MAX_VALUE;
        }
        long cap = cap(c);
        long allowance = c.payoutAllowance() < 0 ? cap : Math.min(cap, c.payoutAllowance());
        if (c.payoutAllowance() >= 0 && c.payoutAt() > 0 && now > c.payoutAt()) {
            double perMilli = c.supply() * settings.get().safety().vestPercentPerDay() / 100.0 / DAY_MILLIS;
            allowance = (long) Math.min((double) cap, allowance + (now - c.payoutAt()) * perMilli);
        }
        return allowance;
    }

    private void spendPayout(Currency c, long amount, long now) {
        if (!vestingOn() || amount <= 0) {
            return;
        }
        long left = Math.max(0, available(c, now) - amount);
        c.payout(left, now);
        storage.update("UPDATE currencies SET payout_allowance = ?, payout_at = ? WHERE id = ?", left, now, c.id());
    }

    /** The issuer moves {@code amount} from their wallet back into the bank. */
    public synchronized BankResult bankDeposit(UUID actor, String currency, long amount) {
        Currency c = currencies.get(currency);
        if (c == null) {
            return BankResult.UNKNOWN_CURRENCY;
        }
        if (!c.issuer().equals(actor)) {
            return BankResult.NOT_ISSUER;
        }
        return moveToBank(c, actor, amount, actor.toString(), "BANK_DEPOSIT", "into the bank");
    }

    /** Staff: moves units from a currency's bank to a player, whoever the issuer is. */
    public synchronized BankResult staffGive(String actor, String currency, UUID to, long amount) {
        Currency c = currencies.get(currency);
        return c == null ? BankResult.UNKNOWN_CURRENCY : moveFromBank(c, to, amount, "staff:" + actor, "STAFF_GIVE");
    }

    /** Staff: moves units from a player back into a currency's bank. */
    public synchronized BankResult staffTake(String actor, String currency, UUID from, long amount) {
        Currency c = currencies.get(currency);
        return c == null ? BankResult.UNKNOWN_CURRENCY : moveToBank(c, from, amount, "staff:" + actor, "STAFF_TAKE", "into the bank");
    }

    private BankResult moveFromBank(Currency c, UUID to, long amount, String actor, String type) {
        if (amount <= 0) {
            return BankResult.INVALID;
        }
        if (c.bank() < amount) {
            return BankResult.INSUFFICIENT;
        }
        if (balance(to, c.id()) > Long.MAX_VALUE - amount) {
            return BankResult.INVALID;
        }
        createAccount(to);
        setBank(c, c.bank() - amount);
        setBalance(to, c.id(), balance(to, c.id()) + amount);
        storage.audit(type, actor, c.id() + " " + amount + " -> " + to);
        record(c, type, actor, to.toString(), amount, "from the bank");
        return BankResult.OK;
    }

    private BankResult moveToBank(Currency c, UUID from, long amount, String actor, String type, String note) {
        if (amount <= 0) {
            return BankResult.INVALID;
        }
        if (balance(from, c.id()) < amount) {
            return BankResult.INSUFFICIENT;
        }
        setBalance(from, c.id(), balance(from, c.id()) - amount);
        setBank(c, c.bank() + amount);
        storage.audit(type, actor, c.id() + " " + amount + " <- " + from);
        record(c, type, actor, from.toString(), amount, note);
        return BankResult.OK;
    }

    private void setBank(Currency c, long bank) {
        c.bank(bank);
        storage.update("UPDATE currencies SET bank = ? WHERE id = ?", bank, c.id());
    }

    // ── the public ledger ──────────────────────────────────────────────────

    /** True if moving {@code amount} of this currency counts as a big move worth a public ledger line. */
    private boolean isBig(Currency c, long amount) {
        double percent = settings.get().publicLedger().bigMovePercent();
        return amount > 0 && amount >= Math.max(1, (long) (c.supply() * percent / 100.0));
    }

    private void record(Currency c, String type, String actor, String target, long amount, String note) {
        storage.update("INSERT INTO ledger_events(ts, currency, type, actor, target, amount, note) VALUES(?, ?, ?, ?, ?, ?, ?)",
                System.currentTimeMillis(), c.id(), type, actor, target, amount, note);
        if (++eventsSincePrune >= 200) {
            eventsSincePrune = 0;
            int keep = settings.get().publicLedger().keep();
            for (Currency each : currencies.values()) {
                storage.update("DELETE FROM ledger_events WHERE currency = ? AND id NOT IN "
                        + "(SELECT id FROM ledger_events WHERE currency = ? ORDER BY id DESC LIMIT ?)", each.id(), each.id(), keep);
            }
        }
    }

    /** Writes a line in a currency's public ledger on behalf of another part of the plugin (loan defaults, say). */
    public synchronized void note(String currency, String type, UUID actor, UUID target, long amount, String note) {
        Currency c = currencies.get(currency);
        if (c != null) {
            record(c, type, actor.toString(), target.toString(), amount, note);
        }
    }

    /** A currency's public ledger, newest first. */
    public List<LedgerEvent> events(String currency, int limit, int offset) {
        storage.flush(); // make sure what just happened is on disk before it is read back
        return storage.query("SELECT * FROM ledger_events WHERE currency = ? ORDER BY id DESC LIMIT ? OFFSET ?", rs -> new LedgerEvent(
                rs.getLong("id"), rs.getLong("ts"), rs.getString("currency"), rs.getString("type"),
                rs.getString("actor"), rs.getString("target"), rs.getLong("amount"), rs.getString("note")),
                currency, limit, offset);
    }

    public int eventCount(String currency) {
        storage.flush();
        return storage.query("SELECT COUNT(*) FROM ledger_events WHERE currency = ?", rs -> rs.getInt(1), currency)
                .stream().findFirst().orElse(0);
    }

    // ── pools ──────────────────────────────────────────────────────────────

    public synchronized Collection<MarketPool> pools() {
        return List.copyOf(pools.values());
    }

    public synchronized Optional<MarketPool> pool(String x, String y) {
        return Optional.ofNullable(pools.get(MarketPool.key(x, y)));
    }

    /** Pools that involve this currency, deepest first. */
    public synchronized List<MarketPool> poolsOf(String currency) {
        List<MarketPool> list = new ArrayList<>();
        for (MarketPool pool : pools.values()) {
            if (pool.has(currency)) {
                list.add(pool);
            }
        }
        list.sort(Comparator.comparingLong((MarketPool p) -> p.reserve(currency)).reversed());
        return list;
    }

    /** Shares a new pool starts with: the geometric mean of the two amounts, so the first provider's stake is independent of the rate. */
    static long initialShares(long a, long b) {
        return BigInteger.valueOf(a).multiply(BigInteger.valueOf(b)).sqrt().longValueExact();
    }

    /**
     * Opens the pool for a pair of currencies. The opener puts in both amounts,
     * which sets the opening rate (amountY / amountX units of Y per X) and earns them all the
     * pool's liquidity shares. Each side comes from the opener's wallet; the issuer of a currency
     * may top a side up from that currency's bank. A pair can only have one pool; everyone else
     * joins it with {@link #addLiquidity}.
     */
    public synchronized Opened openPool(UUID opener, String x, String y, long amountX, long amountY) {
        Currency cx = currencies.get(x);
        Currency cy = currencies.get(y);
        if (cx == null || cy == null) {
            return new Opened(PoolResult.UNKNOWN_CURRENCY, null);
        }
        if (x.equals(y)) {
            return new Opened(PoolResult.SAME_CURRENCY, null);
        }
        if (pools.containsKey(MarketPool.key(x, y))) {
            return new Opened(PoolResult.EXISTS, null);
        }
        long min = settings.get().exchange().minPoolAmount();
        if (amountX < min || amountY < min) {
            return new Opened(PoolResult.TOO_SMALL, null);
        }
        long fromBankX = shortfall(opener, cx, amountX);
        long fromBankY = shortfall(opener, cy, amountY);
        if (fromBankX < 0 || fromBankY < 0) {
            return new Opened(PoolResult.INSUFFICIENT, null);
        }
        long now = System.currentTimeMillis();
        if (fromBankX > available(cx, now) || fromBankY > available(cy, now)) {
            return new Opened(PoolResult.VESTING, null);
        }

        createAccount(opener);
        takeSide(opener, cx, amountX, fromBankX);
        takeSide(opener, cy, amountY, fromBankY);
        spendPayout(cx, fromBankX, now);
        spendPayout(cy, fromBankY, now);
        boolean xFirst = x.compareTo(y) <= 0;
        MarketPool pool = new MarketPool(xFirst ? x : y, xFirst ? y : x, opener, System.currentTimeMillis(),
                xFirst ? amountX : amountY, xFirst ? amountY : amountX);
        long shares = initialShares(amountX, amountY);
        pool.totalShares(shares);
        pool.setShares(opener, shares);
        lockIfIssuer(pool, opener);
        pools.put(pool.key(), pool);
        persistPool(pool);
        persistShares(pool, opener);
        storage.audit("OPEN_POOL", opener.toString(), x + " " + amountX + " / " + y + " " + amountY);
        record(cx, "POOL_OPEN", opener.toString(), "", amountX, "pool with " + cy.symbol() + ", opening rate set by " + Money.plain(amountX) + " / " + Money.plain(amountY));
        record(cy, "POOL_OPEN", opener.toString(), "", amountY, "pool with " + cx.symbol());
        return new Opened(PoolResult.OK, pool);
    }

    /**
     * Adds liquidity to an existing pool: {@code amountX} of {@code x} plus whatever amount of {@code y} keeps the
     * pool's rate unchanged (rounded up, in the pool's favour). The provider gets shares in proportion and earns a cut
     * of every fee from now on. Each side comes from the provider's wallet; an issuer may top their currency's side up
     * from its bank.
     */
    public synchronized Liquidity addLiquidity(UUID provider, String x, long amountX, String y) {
        Currency cx = currencies.get(x);
        Currency cy = currencies.get(y);
        if (cx == null || cy == null) {
            return Liquidity.failed(LiquidityResult.UNKNOWN_CURRENCY);
        }
        MarketPool pool = pools.get(MarketPool.key(x, y));
        if (pool == null) {
            return Liquidity.failed(LiquidityResult.NO_POOL);
        }
        long reserveX = pool.reserve(x);
        long reserveY = pool.reserve(y);
        if (amountX <= 0 || reserveX <= 0) {
            return Liquidity.failed(LiquidityResult.TOO_SMALL);
        }
        BigInteger bx = BigInteger.valueOf(amountX);
        long amountY = bx.multiply(BigInteger.valueOf(reserveY)).add(BigInteger.valueOf(reserveX - 1))
                .divide(BigInteger.valueOf(reserveX)).longValueExact();
        long shares = BigInteger.valueOf(pool.totalShares()).multiply(bx).divide(BigInteger.valueOf(reserveX)).longValueExact();
        if (amountY <= 0 || shares <= 0) {
            return Liquidity.failed(LiquidityResult.TOO_SMALL);
        }
        long fromBankX = shortfall(provider, cx, amountX);
        long fromBankY = shortfall(provider, cy, amountY);
        if (fromBankX < 0 || fromBankY < 0) {
            return Liquidity.failed(LiquidityResult.INSUFFICIENT);
        }
        long now = System.currentTimeMillis();
        if (fromBankX > available(cx, now) || fromBankY > available(cy, now)) {
            return Liquidity.failed(LiquidityResult.VESTING);
        }

        createAccount(provider);
        takeSide(provider, cx, amountX, fromBankX);
        takeSide(provider, cy, amountY, fromBankY);
        spendPayout(cx, fromBankX, now);
        spendPayout(cy, fromBankY, now);
        boolean xIsA = pool.a().equals(x);
        pool.set(xIsA ? reserveX + amountX : reserveY + amountY, xIsA ? reserveY + amountY : reserveX + amountX);
        pool.totalShares(pool.totalShares() + shares);
        pool.setShares(provider, pool.sharesOf(provider) + shares);
        lockIfIssuer(pool, provider);
        persistPool(pool);
        persistShares(pool, provider);
        storage.audit("ADD_LIQUIDITY", provider.toString(), x + " " + amountX + " + " + y + " " + amountY);
        record(cx, "LIQ_ADD", provider.toString(), "", amountX, "into the " + cx.symbol() + "/" + cy.symbol() + " pool");
        record(cy, "LIQ_ADD", provider.toString(), "", amountY, "into the " + cx.symbol() + "/" + cy.symbol() + " pool");
        return new Liquidity(LiquidityResult.OK, amountX, amountY, shares);
    }

    /**
     * Withdraws {@code percent} (1-100) of a provider's stake in a pool. They get that proportion of
     * whatever the pool now holds, fee earnings included. A pool whose last provider leaves is closed.
     */
    public synchronized Liquidity removeLiquidity(UUID provider, String x, String y, int percent) {
        Currency cx = currencies.get(x);
        Currency cy = currencies.get(y);
        if (cx == null || cy == null) {
            return Liquidity.failed(LiquidityResult.UNKNOWN_CURRENCY);
        }
        MarketPool pool = pools.get(MarketPool.key(x, y));
        if (pool == null) {
            return Liquidity.failed(LiquidityResult.NO_POOL);
        }
        long owned = pool.sharesOf(provider);
        long burn = percent >= 100 ? owned : owned * percent / 100;
        if (owned <= 0 || burn <= 0) {
            return Liquidity.failed(LiquidityResult.NOTHING_TO_REMOVE);
        }
        if (pool.lockedUntil(provider) > System.currentTimeMillis()) {
            return Liquidity.failed(LiquidityResult.LOCKED);
        }
        BigInteger total = BigInteger.valueOf(pool.totalShares());
        long outX = BigInteger.valueOf(pool.reserve(x)).multiply(BigInteger.valueOf(burn)).divide(total).longValueExact();
        long outY = BigInteger.valueOf(pool.reserve(y)).multiply(BigInteger.valueOf(burn)).divide(total).longValueExact();
        if (outX <= 0 || outY <= 0) {
            return Liquidity.failed(LiquidityResult.TOO_SMALL);
        }
        createAccount(provider);
        boolean xIsA = pool.a().equals(x);
        long newX = pool.reserve(x) - outX;
        long newY = pool.reserve(y) - outY;
        pool.set(xIsA ? newX : newY, xIsA ? newY : newX);
        pool.totalShares(pool.totalShares() - burn);
        pool.setShares(provider, owned - burn);
        setBalance(provider, x, balance(provider, x) + outX);
        setBalance(provider, y, balance(provider, y) + outY);
        if (pool.totalShares() <= 0) {
            // The last provider left, so nothing remains in the pool; close it.
            pools.remove(pool.key());
            storage.update("DELETE FROM pools WHERE a = ? AND b = ?", pool.a(), pool.b());
            storage.update("DELETE FROM pool_shares WHERE a = ? AND b = ?", pool.a(), pool.b());
        } else {
            persistPool(pool);
            persistShares(pool, provider);
        }
        storage.audit("REMOVE_LIQUIDITY", provider.toString(), x + " " + outX + " + " + y + " " + outY);
        record(cx, "LIQ_REMOVE", provider.toString(), "", outX, "out of the " + cx.symbol() + "/" + cy.symbol() + " pool");
        record(cy, "LIQ_REMOVE", provider.toString(), "", outY, "out of the " + cx.symbol() + "/" + cy.symbol() + " pool");
        return new Liquidity(LiquidityResult.OK, outX, outY, burn);
    }

    /**
     * An issuer who puts money into a pool with their own currency can't take it out for a while, so the pool can't be
     * drained by pulling the stake out the moment people have traded in. Each new deposit restarts the lock.
     */
    private void lockIfIssuer(MarketPool pool, UUID provider) {
        int days = settings.get().safety().poolLockDays();
        if (days <= 0) {
            return;
        }
        Currency a = currencies.get(pool.a());
        Currency b = currencies.get(pool.b());
        if ((a != null && a.issuer().equals(provider)) || (b != null && b.issuer().equals(provider))) {
            pool.lockUntil(provider, System.currentTimeMillis() + (long) (days * DAY_MILLIS));
        }
    }

    /** When this provider's stake unlocks (millis), or 0 if it isn't locked. */
    public synchronized long lockedUntil(MarketPool pool, UUID provider) {
        long until = pool.lockedUntil(provider);
        return until > System.currentTimeMillis() ? until : 0;
    }

    // ── how much a currency's issuer controls ──────────────────────────────

    /** The part of a currency's supply its issuer controls: the bank, their wallet and their share of any pool, in percent. */
    public synchronized double issuerControlPercent(String currency) {
        Currency c = currencies.get(currency);
        if (c == null || c.supply() <= 0) {
            return 0;
        }
        double held = c.bank() + balance(c.issuer(), currency);
        for (MarketPool pool : pools.values()) {
            if (pool.has(currency) && pool.totalShares() > 0) {
                held += (double) pool.reserve(currency) * pool.sharesOf(c.issuer()) / pool.totalShares();
            }
        }
        return Math.min(100.0, held * 100.0 / c.supply());
    }

    /** True if this player should be warned off a currency: its issuer controls a lot of it and the player isn't the issuer. */
    public synchronized boolean riskyFor(UUID viewer, String currency) {
        int threshold = settings.get().safety().issuerControlPercent();
        Currency c = currencies.get(currency);
        return threshold > 0 && c != null && !c.issuer().equals(viewer) && issuerControlPercent(currency) >= threshold;
    }

    /** Everything a player has in pools, with what each stake is worth right now. */
    public synchronized List<Position> positions(UUID provider) {
        List<Position> list = new ArrayList<>();
        for (MarketPool pool : pools.values()) {
            long shares = pool.sharesOf(provider);
            if (shares > 0) {
                BigInteger total = BigInteger.valueOf(pool.totalShares());
                list.add(new Position(pool, shares,
                        BigInteger.valueOf(pool.reserve(pool.a())).multiply(BigInteger.valueOf(shares)).divide(total).longValueExact(),
                        BigInteger.valueOf(pool.reserve(pool.b())).multiply(BigInteger.valueOf(shares)).divide(total).longValueExact()));
            }
        }
        return list;
    }

    public synchronized long sharesOf(MarketPool pool, UUID provider) {
        return pool.sharesOf(provider);
    }

    /** How much of this side must come from the bank: 0 if the wallet covers it, -1 if it can't be covered. */
    private long shortfall(UUID provider, Currency c, long amount) {
        long wallet = balance(provider, c.id());
        if (wallet >= amount) {
            return 0;
        }
        long missing = amount - wallet;
        return c.issuer().equals(provider) && c.bank() >= missing ? missing : -1;
    }

    private void takeSide(UUID provider, Currency c, long amount, long fromBank) {
        if (fromBank > 0) {
            setBank(c, c.bank() - fromBank);
        }
        setBalance(provider, c.id(), balance(provider, c.id()) - (amount - fromBank));
    }

    private void persistPool(MarketPool pool) {
        storage.update("INSERT OR REPLACE INTO pools(a, b, opener, opened_at, reserve_a, reserve_b, total_shares) VALUES(?, ?, ?, ?, ?, ?, ?)",
                pool.a(), pool.b(), pool.opener().toString(), pool.openedAt(), pool.reserve(pool.a()),
                pool.reserve(pool.b()), pool.totalShares());
    }

    private void persistShares(MarketPool pool, UUID provider) {
        long shares = pool.sharesOf(provider);
        if (shares > 0) {
            storage.update("INSERT INTO pool_shares(a, b, player, shares, locked_until) VALUES(?, ?, ?, ?, ?) "
                    + "ON CONFLICT(a, b, player) DO UPDATE SET shares = excluded.shares, locked_until = excluded.locked_until",
                    pool.a(), pool.b(), provider.toString(), shares, pool.lockedUntil(provider));
        } else {
            storage.update("DELETE FROM pool_shares WHERE a = ? AND b = ? AND player = ?", pool.a(), pool.b(), provider.toString());
        }
    }

    // ── rates ──────────────────────────────────────────────────────────────

    /**
     * What one unit of {@code of} is worth in {@code in} at the current pool
     * prices (no fee, no slippage): through their direct pool, or the better of
     * the routes via one other currency. Empty if the two aren't connected.
     */
    public synchronized OptionalDouble rate(String of, String in) {
        if (of.equals(in)) {
            return OptionalDouble.of(1.0);
        }
        double best = -1;
        MarketPool direct = pools.get(MarketPool.key(of, in));
        if (direct != null) {
            best = direct.price(of, in);
        }
        for (String via : currencies.keySet()) {
            if (via.equals(of) || via.equals(in)) {
                continue;
            }
            MarketPool first = pools.get(MarketPool.key(of, via));
            MarketPool second = pools.get(MarketPool.key(via, in));
            if (first != null && second != null) {
                best = Math.max(best, first.price(of, via) * second.price(via, in));
            }
        }
        return best < 0 ? OptionalDouble.empty() : OptionalDouble.of(best);
    }

    /** What {@code units} of a currency are worth in another, as minor units, if the two are connected. */
    public synchronized Optional<Long> worth(String currency, long units, String reference) {
        OptionalDouble rate = rate(currency, reference);
        return rate.isEmpty() ? Optional.empty() : Optional.of((long) (units * rate.getAsDouble()));
    }

    // ── exchange ───────────────────────────────────────────────────────────

    /** What converting {@code amount} of {@code from} into {@code to} would give, without doing it. */
    public synchronized Swap quote(String from, String to, long amount) {
        return plan(from, to, amount);
    }

    /**
     * Converts for real: takes {@code amount} of {@code from}, moves the pools, pays out {@code to}. The fee on
     * each leg (set by the issuer of the currency paid in) is split: part stays in the pool for its liquidity
     * providers, the rest goes to the bank of the currency paid in.
     */
    public synchronized Swap exchange(UUID player, String from, String to, long amount) {
        Swap swap = plan(from, to, amount);
        if (swap.result() != SwapResult.OK) {
            return swap;
        }
        createAccount(player);
        if (balance(player, from) < amount) {
            return Swap.failed(SwapResult.INSUFFICIENT);
        }
        if (balance(player, to) > Long.MAX_VALUE - swap.out()) {
            return Swap.failed(SwapResult.INVALID);
        }
        setBalance(player, from, balance(player, from) - amount);
        setBalance(player, to, balance(player, to) + swap.out());
        int lpPercent = settings.get().exchange().liquidityFeePercent();
        for (Hop hop : swap.hops()) {
            MarketPool pool = hop.pool();
            double priceBefore = pool.price(pool.a(), pool.b());
            long toPool = hop.fee() * lpPercent / 100;
            long toBank = hop.fee() - toPool;
            long reserveFrom = pool.reserve(hop.from()) + hop.net() + toPool;
            long reserveTo = pool.reserve(hop.to()) - hop.out();
            boolean fromIsA = pool.a().equals(hop.from());
            pool.set(fromIsA ? reserveFrom : reserveTo, fromIsA ? reserveTo : reserveFrom);
            persistPool(pool);
            watchPrice(pool, priceBefore);
            if (toBank > 0) {
                Currency paidIn = currencies.get(hop.from());
                setBank(paidIn, paidIn.bank() + toBank);
            }
        }
        storage.audit("EXCHANGE", player.toString(), amount + " " + from + " -> " + swap.out() + " " + to
                + (swap.routed() ? " (routed)" : ""));
        Currency source = currencies.get(from);
        Currency target = currencies.get(to);
        if (isBig(source, amount)) {
            record(source, "BIG_TRADE", player.toString(), "", amount, "sold for " + swap.out() + " " + target.symbol());
        }
        if (isBig(target, swap.out())) {
            record(target, "BIG_TRADE", player.toString(), "", swap.out(), "bought with " + amount + " " + source.symbol());
        }
        return swap;
    }

    // ── the circuit breaker ────────────────────────────────────────────────

    private final Map<String, java.util.ArrayDeque<double[]>> priceTrail = new HashMap<>();
    private final Map<String, Long> haltedUntil = new HashMap<>();
    /** The clock the breaker uses; tests replace it. */
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    /**
     * Called after a trade moved a pool's price from {@code before}: remembers it, and if the price has moved by more than the
     * configured share within the window, pauses trading in that pool for a while.
     */
    private void watchPrice(MarketPool pool, double before) {
        Settings.Safety safety = settings.get().safety();
        if (safety.breakerMovePercent() <= 0) {
            return;
        }
        long now = clock.getAsLong();
        var trail = priceTrail.computeIfAbsent(pool.key(), k -> new java.util.ArrayDeque<>());
        if (trail.isEmpty()) {
            trail.add(new double[]{now, before});
        }
        trail.add(new double[]{now, pool.price(pool.a(), pool.b())});
        long cutoff = now - safety.breakerWindowMinutes() * 60_000L;
        while (!trail.isEmpty() && trail.peekFirst()[0] < cutoff) {
            trail.pollFirst();
        }
        double low = Double.MAX_VALUE;
        double high = 0;
        for (double[] point : trail) {
            low = Math.min(low, point[1]);
            high = Math.max(high, point[1]);
        }
        if (low > 0 && high / low - 1.0 > safety.breakerMovePercent() / 100.0) {
            haltedUntil.put(pool.key(), now + safety.breakerHaltMinutes() * 60_000L);
            trail.clear();
            long moved = Math.round((high / low - 1.0) * 100);
            for (String id : new String[]{pool.a(), pool.b()}) {
                Currency c = currencies.get(id);
                if (c != null) {
                    record(c, "CIRCUIT_BREAKER", "system", "", 0, "trading in the " + currencies.get(pool.a()).symbol() + "/"
                            + currencies.get(pool.b()).symbol() + " pool paused for " + safety.breakerHaltMinutes() + " min after the price moved " + moved + "%");
                }
            }
        }
    }

    /** When trading in this pool resumes (millis), or 0 if it isn't paused. */
    public synchronized long haltedUntil(MarketPool pool) {
        Long until = haltedUntil.get(pool.key());
        if (until == null) {
            return 0;
        }
        if (until <= clock.getAsLong()) {
            haltedUntil.remove(pool.key());
            return 0;
        }
        return until;
    }

    /** How long trading between these two currencies stays paused (millis), 0 if it isn't (looks at the direct pool). */
    public synchronized long haltLeft(String from, String to) {
        MarketPool direct = pools.get(MarketPool.key(from, to));
        long until = direct == null ? 0 : haltedUntil(direct);
        return until == 0 ? 0 : until - clock.getAsLong();
    }

    /** The most of {@code from} that can be converted into {@code to} in one trade without breaking the price-impact limit. */
    public synchronized long maxTrade(String from, String to) {
        SwapResult probe = plan(from, to, 1).result();
        if (probe == SwapResult.NO_ROUTE || probe == SwapResult.UNKNOWN_CURRENCY || probe == SwapResult.SAME_CURRENCY || probe == SwapResult.INVALID
                || probe == SwapResult.HALTED) {
            return 0;
        }
        long low = 0;
        long high = 1;
        for (MarketPool pool : pools.values()) {
            if (pool.has(from)) {
                high = Math.max(high, pool.reserve(from));
            }
        }
        high = Math.min(high * 4, 1_000_000_000_000_000L);
        if (plan(from, to, high).result() != SwapResult.TOO_BIG) {
            return high;
        }
        while (high - low > 1) {
            long mid = low + (high - low) / 2;
            if (plan(from, to, mid).result() == SwapResult.TOO_BIG) {
                high = mid;
            } else {
                low = mid;
            }
        }
        return low;
    }

    /** Finds the best route (direct, or through one other currency) and simulates it. Mutates nothing. */
    private Swap plan(String from, String to, long amount) {
        if (amount <= 0) {
            return Swap.failed(SwapResult.INVALID);
        }
        if (!knows(from) || !knows(to)) {
            return Swap.failed(SwapResult.UNKNOWN_CURRENCY);
        }
        if (from.equals(to)) {
            return Swap.failed(SwapResult.SAME_CURRENCY);
        }
        Swap best = null;
        boolean anyRoute = false;
        MarketPool direct = pools.get(MarketPool.key(from, to));
        if (direct != null) {
            anyRoute = true;
            best = better(best, simulate(List.of(direct), from, amount));
        }
        for (String via : currencies.keySet()) {
            if (via.equals(from) || via.equals(to)) {
                continue;
            }
            MarketPool first = pools.get(MarketPool.key(from, via));
            MarketPool second = pools.get(MarketPool.key(via, to));
            if (first != null && second != null) {
                anyRoute = true;
                best = better(best, simulate(List.of(first, second), from, amount));
            }
        }
        if (!anyRoute) {
            return Swap.failed(SwapResult.NO_ROUTE);
        }
        return best;
    }

    private static Swap better(Swap current, Swap candidate) {
        if (current == null) {
            return candidate;
        }
        if (candidate.result() == SwapResult.OK && (current.result() != SwapResult.OK || candidate.out() > current.out())) {
            return candidate;
        }
        return current;
    }

    private Swap simulate(List<MarketPool> route, String from, long amount) {
        List<Hop> hops = new ArrayList<>();
        String current = from;
        long carried = amount;
        for (MarketPool pool : route) {
            String next = pool.other(current);
            if (haltedUntil(pool) > 0) {
                return Swap.failed(SwapResult.HALTED);
            }
            // The fee on a leg is set by the issuer of the currency being paid in.
            Amm.Trade trade = Amm.trade(pool.reserve(current), pool.reserve(next), carried, currencies.get(current).feeBps());
            if (trade.out() <= 0) {
                return Swap.failed(SwapResult.TOO_SMALL);
            }
            double limit = settings.get().safety().maxImpactPercent();
            if (limit > 0) {
                long reserveFrom = pool.reserve(current);
                long reserveTo = pool.reserve(next);
                long toPool = trade.fee() * settings.get().exchange().liquidityFeePercent() / 100;
                double after = (double) (reserveFrom + trade.net() + toPool) / (reserveTo - trade.out());
                double before = (double) reserveFrom / reserveTo;
                if (after / before - 1.0 > limit / 100.0 + 1e-9) {
                    return Swap.failed(SwapResult.TOO_BIG);
                }
            }
            hops.add(new Hop(pool, current, next, carried, trade.fee(), trade.net(), trade.out()));
            current = next;
            carried = trade.out();
        }
        return new Swap(SwapResult.OK, amount, carried, List.copyOf(hops));
    }
}
