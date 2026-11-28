package io.github.itskorvael.geoeconomy;

import io.github.itskorvael.geoeconomy.command.BalanceCommand;
import io.github.itskorvael.geoeconomy.command.CurrencyCommand;
import io.github.itskorvael.geoeconomy.command.EcoCommand;
import io.github.itskorvael.geoeconomy.command.LoanCommand;
import io.github.itskorvael.geoeconomy.command.EconomyCommand;
import io.github.itskorvael.geoeconomy.command.ExchangeCommand;
import io.github.itskorvael.geoeconomy.command.PayCommand;
import io.github.itskorvael.geoeconomy.command.PoolCommand;
import io.github.itskorvael.geoeconomy.command.ShopCommand;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.Money;
import io.github.itskorvael.geoeconomy.ledger.PriceHistory;
import io.github.itskorvael.geoeconomy.loan.LoanReport;
import io.github.itskorvael.geoeconomy.loan.LoanService;
import io.github.itskorvael.geoeconomy.listener.AccountListener;
import io.github.itskorvael.geoeconomy.menu.Menu;
import io.github.itskorvael.geoeconomy.menu.MenuListener;
import io.github.itskorvael.geoeconomy.shop.ShopListener;
import io.github.itskorvael.geoeconomy.shop.ShopService;
import io.github.itskorvael.geoeconomy.storage.Storage;
import io.github.itskorvael.geoeconomy.vault.GeoVaultEconomy;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * An economy with no built-in currency: every currency is created by a player,
 * each has a bank that hands it out, and any two can be traded through
 * liquidity pools whose rates float with demand. Chest shops are built in and
 * each one sets its own currency.
 *
 * <p>{@link Ledger} owns every balance, bank and pool. {@link GeoVaultEconomy}
 * shows one chosen currency to plugins that only know classic Vault.
 */
@NullMarked
public final class GeoEconomyPlugin extends JavaPlugin {

    private volatile Settings settings;
    private Messages messages;
    private @Nullable Storage storage;
    private Ledger ledger;
    private PriceHistory history;
    private ShopService shops;
    private LoanService loans;
    private @Nullable BukkitTask loanTask;
    private @Nullable BukkitTask foundingTask;
    private @Nullable BukkitTask backupTask;
    private io.github.itskorvael.geoeconomy.storage.BackupService backups;
    private io.github.itskorvael.geoeconomy.founding.FoundingService founding;
    private io.github.itskorvael.geoeconomy.request.RequestService requests;
    private io.github.itskorvael.geoeconomy.cash.CashService cash;
    private io.github.itskorvael.geoeconomy.toll.TollService tolls;
    private io.github.itskorvael.geoeconomy.toll.TollListener tollListener;
    private io.github.itskorvael.geoeconomy.tip.TipService tips;
    private io.github.itskorvael.geoeconomy.atm.AtmService atms;
    private final io.github.itskorvael.geoeconomy.menu.Prompts prompts = new io.github.itskorvael.geoeconomy.menu.Prompts(this);
    private io.github.itskorvael.geoeconomy.fare.FareService fares;
    private @Nullable GeoVaultEconomy vault;
    private @Nullable BukkitTask samplerTask;
    private volatile List<String> lastWarnings = List.of();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "messages.yml").exists()) {
            saveResource("messages.yml", false);
        }
        loadSettings();

        try {
            this.storage = new Storage("jdbc:sqlite:" + new File(getDataFolder(), "geoeconomy.db").getAbsolutePath(),
                    getLogger());
            this.storage.initialize();
        } catch (SQLException e) {
            getLogger().severe("Could not open the database: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        this.backups = new io.github.itskorvael.geoeconomy.storage.BackupService(new File(getDataFolder(), "backups").toPath(),
                "geoeconomy", storage, getLogger());
        this.ledger = new Ledger(storage, this::settings);
        this.ledger.load();
        this.history = new PriceHistory(storage);
        this.shops = new ShopService(storage, ledger, getLogger());
        this.shops.load();
        this.loans = new LoanService(storage, ledger, this::settings, getLogger());
        this.loans.load();
        this.founding = new io.github.itskorvael.geoeconomy.founding.FoundingService(this, storage, ledger);
        this.requests = new io.github.itskorvael.geoeconomy.request.RequestService(storage, ledger, this::settings);
        this.requests.load();
        this.cash = new io.github.itskorvael.geoeconomy.cash.CashService(this, storage, ledger);
        this.cash.load();
        this.tolls = new io.github.itskorvael.geoeconomy.toll.TollService(storage, getLogger());
        this.tolls.load();
        this.tips = new io.github.itskorvael.geoeconomy.tip.TipService(storage, getLogger());
        this.tips.load();
        this.atms = new io.github.itskorvael.geoeconomy.atm.AtmService(this, storage, getLogger());
        this.atms.load();
        this.fares = new io.github.itskorvael.geoeconomy.fare.FareService(this);
        this.vault = new GeoVaultEconomy(ledger, this::settings);
        syncVaultRegistration();

        var pm = getServer().getPluginManager();
        pm.registerEvents(new AccountListener(this), this);
        pm.registerEvents(new MenuListener(), this);
        pm.registerEvents(prompts, this);
        pm.registerEvents(new ShopListener(this), this);
        pm.registerEvents(new io.github.itskorvael.geoeconomy.cash.CashListener(this), this);
        this.tollListener = new io.github.itskorvael.geoeconomy.toll.TollListener(this);
        pm.registerEvents(tollListener, this);
        pm.registerEvents(new io.github.itskorvael.geoeconomy.tip.TipListener(this), this);
        pm.registerEvents(new io.github.itskorvael.geoeconomy.atm.AtmListener(this), this);
        pm.registerEvents(new io.github.itskorvael.geoeconomy.listener.ReinforceListener(this), this);
        startSampler();
        startLoanTask();
        startFoundingTask();
        startBackupTask(true);

        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var registrar = event.registrar();
            registrar.register(BalanceCommand.build(this), "Show balances", List.of("bal", "money"));
            registrar.register(PayCommand.build(this), "Pay another player");
            registrar.register(CurrencyCommand.build(this), "Create, inspect and manage currencies, banknotes and bonds");
            registrar.register(io.github.itskorvael.geoeconomy.command.RequestCommand.build(this), "Ask someone to pay you");
            registrar.register(PoolCommand.build(this), "Open and inspect trading pools");
            registrar.register(ExchangeCommand.build(this), "Convert between currencies");
            registrar.register(EcoCommand.build(this), "Staff: move currency out of / into a bank");
            registrar.register(ShopCommand.build(this), "List your shops");
            registrar.register(LoanCommand.build(this), "Lend and borrow money", List.of("loans"));
            registrar.register(EconomyCommand.hub(this), "Open the economy menu", List.of("geo"));
            registrar.register(EconomyCommand.market(this), "Open the currency market");
        });

        getLogger().info(() -> "GeoEconomy v" + getPluginMeta().getVersion() + " enabled — "
                + ledger.currencies().size() + " currency(ies), " + ledger.pools().size() + " pool(s), "
                + shops.all().size() + " shop(s).");
    }

    @Override
    public void onDisable() {
        // Don't leave anyone staring at a menu that no longer does anything.
        for (var player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu) {
                player.closeInventory();
            }
        }
        getServer().getServicesManager().unregisterAll(this);
        if (samplerTask != null) {
            samplerTask.cancel();
            samplerTask = null;
        }
        if (tollListener != null) {
            tollListener.closeAll();
        }
        if (backupTask != null) {
            backupTask.cancel();
            backupTask = null;
        }
        if (foundingTask != null) {
            foundingTask.cancel();
            foundingTask = null;
        }
        if (loanTask != null) {
            loanTask.cancel();
            loanTask = null;
        }
        if (storage != null) {
            storage.close();
            storage = null;
        }
    }

    // ── configuration ──────────────────────────────────────────────────────

    /** (Re)reads config.yml and messages.yml. Safe to call while running. */
    public void loadSettings() {
        reloadConfig();
        List<String> warnings = new ArrayList<>();
        this.settings = Settings.load(getConfig(), warnings);
        this.lastWarnings = List.copyOf(warnings);
        warnings.forEach(w -> getLogger().warning(w));

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "messages.yml"));
        try (var in = getResource("messages.yml")) {
            if (in != null) {
                yaml.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (java.io.IOException e) {
            getLogger().warning("Could not read packaged messages.yml: " + e.getMessage());
        }
        this.messages = new Messages(yaml);
        if (storage != null) {
            startSampler(); // the sample interval may have changed
            startLoanTask();
            startFoundingTask();
            startBackupTask(false);
            syncVaultRegistration();
        }
    }

    /**
     * Classic-Vault plugins can only see one currency, and there is no default
     * one, so the Vault economy is only offered once {@code vault.currency} is set.
     */
    private void syncVaultRegistration() {
        getServer().getServicesManager().unregister(Economy.class, vault);
        if (!settings.vault().currency().isEmpty()) {
            getServer().getServicesManager().register(Economy.class, vault, this, ServicePriority.Highest);
            getLogger().info("Vault economy offered, backed by the currency '" + settings.vault().currency() + "'.");
        } else {
            getLogger().info("vault.currency is not set, so Vault-only plugins can't use GeoEconomy yet.");
        }
    }

    private void startSampler() {
        if (samplerTask != null) {
            samplerTask.cancel();
        }
        long ticks = settings.history().sampleMinutes() * 60L * 20L;
        this.samplerTask = getServer().getScheduler().runTaskTimer(this,
                () -> history.sample(ledger.pools()), ticks, ticks);
    }

    public Settings settings() {
        return settings;
    }

    public Messages messages() {
        return messages;
    }

    public List<String> lastWarnings() {
        return lastWarnings;
    }

    public Ledger ledger() {
        return ledger;
    }

    /** Everything that happened when a currency was removed, for the staff member's report. */
    public record Deletion(Ledger.Removal removal, ShopService.Fallout shops, boolean vaultCleared, int loans) {
    }

    /**
     * Removes a currency and cleans up after it: its pools are dissolved (see {@link Ledger#delete}), shops stop pricing in it, the
     * Vault economy is switched off if it was backed by it, open menus are closed, and other plugins are told.
     */
    public java.util.Optional<Deletion> deleteCurrency(String actor, String id) {
        String vaultCurrency = settings.vault().currency();
        boolean wasVault = !vaultCurrency.isEmpty() && ledger.resolve(vaultCurrency).filter(id::equals).isPresent();
        var removed = ledger.delete(actor, id);
        if (removed.isEmpty()) {
            return java.util.Optional.empty();
        }
        founding.forfeit(id);
        requests.currencyRemoved(id);
        cash.currencyRemoved(id);
        tolls.currencyRemoved(id);
        tips.currencyRemoved(id);
        var fallout = shops.currencyRemoved(id);
        int loansAffected = loans.currencyRemoved(id);
        if (wasVault) {
            getConfig().set("vault.currency", "");
            saveConfig();
            loadSettings(); // also withdraws the Vault economy
        }
        for (var player : getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu) {
                player.closeInventory(); // the screen may be showing a currency that no longer exists
            }
        }
        var r = removed.get();
        getServer().getPluginManager().callEvent(new io.github.itskorvael.geoeconomy.event.CurrencyDeletedEvent(r.id(), r.name(), r.symbol()));
        return java.util.Optional.of(new Deletion(r, fallout, wasVault, loansAffected));
    }

    /** On join: a reminder if the player has loans that are due soon or overdue. */
    public void loanNotice(org.bukkit.entity.Player player) {
        long now = System.currentTimeMillis();
        int soon = 0;
        int owedToYou = 0;
        for (var loan : loans.loansOf(player.getUniqueId())) {
            if (player.getUniqueId().equals(loan.borrower()) && loan.isOpen()
                    && (loan.status() == io.github.itskorvael.geoeconomy.loan.Loan.Status.DEFAULTED || loan.dueAt() - now <= 24L * 3_600_000L)) {
                soon++;
            }
            if (loan.lender().equals(player.getUniqueId()) && loan.status() == io.github.itskorvael.geoeconomy.loan.Loan.Status.DEFAULTED) {
                owedToYou++;
            }
        }
        if (soon > 0) {
            messages.send(player, "loan.join-due", Messages.p("count", soon));
        }
        if (owedToYou > 0) {
            messages.send(player, "loan.join-defaulted", Messages.p("count", owedToYou));
        }
    }

    public LoanService loans() {
        return loans;
    }

    /** Makes a backup of the database now; the future completes with its path. */
    public java.util.concurrent.CompletableFuture<java.nio.file.Path> backupNow(String label) {
        return backups.backup(label).thenApply(path -> {
            backups.prune(settings.backups().keep());
            return path;
        });
    }

    /** Backups: one when the server starts (if asked) and then every interval-hours. */
    private void startBackupTask(boolean atStart) {
        if (backupTask != null) {
            backupTask.cancel();
            backupTask = null;
        }
        if (!settings.backups().enabled()) {
            return;
        }
        if (atStart) {
            backupNow("start").exceptionally(e -> {
                getLogger().warning("Could not make the start-up backup: " + e.getMessage());
                return null;
            });
        }
        long period = 72_000L * settings.backups().intervalHours();
        this.backupTask = getServer().getScheduler().runTaskTimer(this, () -> backupNow("").exceptionally(e -> {
            getLogger().warning("Could not make a backup: " + e.getMessage());
            return null;
        }), period, period);
    }

    public io.github.itskorvael.geoeconomy.request.RequestService requests() {
        return requests;
    }

    /** Fares for other plugins; AutomatedTrains calls this by reflection. */
    public io.github.itskorvael.geoeconomy.fare.FareService fares() {
        return fares;
    }

    /** Menus use this to ask a player to type a line in chat. */
    public io.github.itskorvael.geoeconomy.menu.Prompts prompts() {
        return prompts;
    }

    public io.github.itskorvael.geoeconomy.atm.AtmService atms() {
        return atms;
    }

    public io.github.itskorvael.geoeconomy.tip.TipService tips() {
        return tips;
    }

    public io.github.itskorvael.geoeconomy.toll.TollService tolls() {
        return tolls;
    }

    public io.github.itskorvael.geoeconomy.cash.CashService cash() {
        return cash;
    }

    /** On join: tells the player how many payment requests are waiting for them. */
    public void requestNotice(org.bukkit.entity.Player player) {
        var waiting = requests.incoming(player.getUniqueId(), System.currentTimeMillis());
        if (!waiting.isEmpty()) {
            messages.send(player, "request.waiting", io.github.itskorvael.geoeconomy.config.Messages.p("count", waiting.size()));
        }
    }

    public io.github.itskorvael.geoeconomy.founding.FoundingService founding() {
        return founding;
    }

    /** Every ten minutes: refund deposits that are due, charge upkeep and remove currencies nobody uses. */
    private void startFoundingTask() {
        if (foundingTask != null) {
            foundingTask.cancel();
        }
        this.foundingTask = getServer().getScheduler().runTaskTimer(this, () -> {
            founding.process(System.currentTimeMillis());
            requests.expire(System.currentTimeMillis());
        }, 12_000L, 12_000L);
    }

    /** Settles loans that have fallen due, now and then, and tells the people involved. */
    private void startLoanTask() {
        if (loanTask != null) {
            loanTask.cancel();
        }
        long period = 20L * settings.loans().checkSeconds();
        this.loanTask = getServer().getScheduler().runTaskTimer(this, () -> {
            if (settings.loans().enabled()) {
                loans.processDue(System.currentTimeMillis()).forEach(due -> LoanReport.due(this, due));
            }
        }, period, period);
    }

    public PriceHistory history() {
        return history;
    }

    public ShopService shops() {
        return shops;
    }

    // ── formatting ─────────────────────────────────────────────────────────

    /** {@code 1,234.50 GLD}. */
    public String format(String currencyId, long minor) {
        return ledger.currency(currencyId).map(c -> Money.plain(minor) + " " + c.symbol()).orElse(Money.plain(minor));
    }

    /** The display name of a currency id. */
    public String nameOf(String currencyId) {
        return ledger.currency(currencyId).map(Currency::name).orElse(currencyId);
    }

    /** "Gold (92%), Silver (60%)": the given currencies whose issuer still holds most of the supply, as far as this player should be warned. */
    public String riskNote(UUID viewer, String... currencyIds) {
        StringBuilder out = new StringBuilder();
        for (String id : currencyIds) {
            if (ledger.riskyFor(viewer, id)) {
                if (out.length() > 0) {
                    out.append(", ");
                }
                out.append(nameOf(id)).append(" (").append(Math.round(ledger.issuerControlPercent(id))).append("%)");
            }
        }
        return out.toString();
    }

    /**
     * "about 12.30 REF" for an amount, in the {@code display.reference-currency}, if one is set
     * and the currency is connected to it by pools. Empty otherwise.
     */
    public Optional<String> worthText(String currencyId, long units) {
        String configured = settings.display().referenceCurrency();
        if (configured.isEmpty()) {
            return Optional.empty();
        }
        return ledger.resolve(configured).flatMap(reference -> ledger.worth(currencyId, units, reference)
                .map(value -> format(reference, value)));
    }

    /** A player's name even if they're offline (falls back to a short UUID). */
    public static String playerName(UUID id) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(id);
        String name = player.getName();
        return name != null ? name : id.toString().substring(0, 8);
    }
}
