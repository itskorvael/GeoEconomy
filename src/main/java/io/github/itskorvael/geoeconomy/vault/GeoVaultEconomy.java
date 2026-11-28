package io.github.itskorvael.geoeconomy.vault;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.Money;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Lets plugins that only know the classic Vault API (one currency) use
 * GeoEconomy. There is no built-in currency, so the server owner picks the one
 * they see with {@code vault.currency} in the config; every other currency is
 * invisible to them. Until a currency is chosen (and exists) every call fails
 * cleanly. Banks are not supported.
 *
 * <p>Classic Vault can only add and remove money, so a deposit mints new units and a
 * withdrawal burns them (the currency's supply follows). A shop plugin that takes money from a buyer
 * and pays a seller nets out to nothing; a fee or a reward really does shrink or grow the supply.
 */
@SuppressWarnings("deprecation") // Vault still requires the old name-based overloads
public final class GeoVaultEconomy implements Economy {

    private static final String NO_BANKS = "GeoEconomy does not support banks";

    private final Ledger ledger;
    private final Supplier<Settings> settings;

    public GeoVaultEconomy(Ledger ledger, Supplier<Settings> settings) {
        this.ledger = ledger;
        this.settings = settings;
    }

    /** The currency Vault plugins see, if one is configured and exists. */
    private Optional<Currency> currency() {
        String configured = settings.get().vault().currency();
        return configured.isEmpty() ? Optional.empty() : ledger.resolve(configured).flatMap(ledger::currency);
    }

    // ── identity ───────────────────────────────────────────────────────────

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public String getName() {
        return "GeoEconomy";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return Money.DIGITS;
    }

    @Override
    public String format(double amount) {
        long minor = Money.isUsable(amount) ? Money.toMinor(amount) : 0;
        return currency().map(c -> Money.plain(minor) + " " + c.symbol()).orElse(Money.plain(minor));
    }

    @Override
    public String currencyNamePlural() {
        return currency().map(Currency::name).orElse("units");
    }

    @Override
    public String currencyNameSingular() {
        return currency().map(Currency::name).orElse("unit");
    }

    // ── accounts ───────────────────────────────────────────────────────────

    @Override
    public boolean hasAccount(String playerName) {
        UUID id = idOf(playerName);
        return id != null && ledger.hasAccount(id);
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return ledger.hasAccount(player.getUniqueId());
    }

    @Override
    public boolean hasAccount(String playerName, String worldName) {
        return hasAccount(playerName);
    }

    @Override
    public boolean hasAccount(OfflinePlayer player, String worldName) {
        return hasAccount(player);
    }

    @Override
    public boolean createPlayerAccount(String playerName) {
        UUID id = idOf(playerName);
        return id != null && ledger.createAccount(id);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player) {
        return ledger.createAccount(player.getUniqueId());
    }

    @Override
    public boolean createPlayerAccount(String playerName, String worldName) {
        return createPlayerAccount(playerName);
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player, String worldName) {
        return createPlayerAccount(player);
    }

    // ── balances ───────────────────────────────────────────────────────────

    @Override
    public double getBalance(String playerName) {
        UUID id = idOf(playerName);
        return id == null ? 0 : balance(id);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        return balance(player.getUniqueId());
    }

    @Override
    public double getBalance(String playerName, String world) {
        return getBalance(playerName);
    }

    @Override
    public double getBalance(OfflinePlayer player, String world) {
        return getBalance(player);
    }

    @Override
    public boolean has(String playerName, double amount) {
        UUID id = idOf(playerName);
        return id != null && has(id, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        return has(player.getUniqueId(), amount);
    }

    @Override
    public boolean has(String playerName, String worldName, double amount) {
        return has(playerName, amount);
    }

    @Override
    public boolean has(OfflinePlayer player, String worldName, double amount) {
        return has(player, amount);
    }

    // ── withdraw / deposit ─────────────────────────────────────────────────

    @Override
    public EconomyResponse withdrawPlayer(String playerName, double amount) {
        UUID id = idOf(playerName);
        return id == null ? failure(amount, 0, "Unknown player " + playerName) : withdraw(id, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        return withdraw(player.getUniqueId(), amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, double amount) {
        UUID id = idOf(playerName);
        return id == null ? failure(amount, 0, "Unknown player " + playerName) : deposit(id, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        return deposit(player.getUniqueId(), amount);
    }

    @Override
    public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    // ── banks (unsupported) ────────────────────────────────────────────────

    @Override
    public EconomyResponse createBank(String name, String player) {
        return noBanks();
    }

    @Override
    public EconomyResponse createBank(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankOwner(String name, String playerName) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankOwner(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankMember(String name, String playerName) {
        return noBanks();
    }

    @Override
    public EconomyResponse isBankMember(String name, OfflinePlayer player) {
        return noBanks();
    }

    @Override
    public List<String> getBanks() {
        return List.of();
    }

    // ── internals ──────────────────────────────────────────────────────────

    private double balance(UUID id) {
        return currency().map(c -> Money.toMajor(ledger.balance(id, c.id()))).orElse(0.0);
    }

    private boolean has(UUID id, double amount) {
        return Money.isUsable(amount) && currency().map(c -> ledger.balance(id, c.id()) >= Money.toMinor(amount)).orElse(false);
    }

    private EconomyResponse withdraw(UUID id, double amount) {
        Optional<Currency> currency = currency();
        if (currency.isEmpty()) {
            return failure(amount, 0, "No Vault currency is set in GeoEconomy's config (vault.currency)");
        }
        if (!Money.isUsable(amount)) {
            return failure(amount, balance(id), "Invalid amount");
        }
        if (!ledger.withdraw(id, currency.get().id(), Money.toMinor(amount))) {
            return failure(amount, balance(id), "Insufficient funds");
        }
        return new EconomyResponse(amount, balance(id), ResponseType.SUCCESS, null);
    }

    private EconomyResponse deposit(UUID id, double amount) {
        Optional<Currency> currency = currency();
        if (currency.isEmpty()) {
            return failure(amount, 0, "No Vault currency is set in GeoEconomy's config (vault.currency)");
        }
        if (!Money.isUsable(amount)) {
            return failure(amount, balance(id), "Invalid amount");
        }
        if (!ledger.deposit(id, currency.get().id(), Money.toMinor(amount))) {
            return failure(amount, balance(id), "Could not deposit");
        }
        return new EconomyResponse(amount, balance(id), ResponseType.SUCCESS, null);
    }

    private static EconomyResponse failure(double amount, double balance, String message) {
        return new EconomyResponse(Double.isFinite(amount) ? amount : 0, balance, ResponseType.FAILURE, message);
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, NO_BANKS);
    }

    /** Resolves a name Vault handed us without ever doing a network lookup. */
    private static UUID idOf(String name) {
        var online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online.getUniqueId();
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        return cached == null ? null : cached.getUniqueId();
    }
}
