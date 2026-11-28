package io.github.itskorvael.geoeconomy.config;

import io.github.itskorvael.geoeconomy.ledger.Money;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Immutable snapshot of {@code config.yml}. Money values are held in minor
 * units (hundredths). Invalid values fall back to defaults and add a warning.
 */
public record Settings(Currencies currencies, Exchange exchange, Pay pay, History history, Menu menu,
                       Vault vault, Display display, Shops shops, PublicLedger publicLedger, Loans loans, Safety safety, Founding founding, Upkeep upkeep, Requests requests, Cash cash, Backups backups, Bonds bonds, Tolls tolls, Tips tips, Atms atms) {

    /** Without payment requests and paper cash settings (they take their defaults). */
    public Settings(Currencies currencies, Exchange exchange, Pay pay, History history, Menu menu, Vault vault, Display display,
                    Shops shops, PublicLedger publicLedger, Loans loans, Safety safety, Founding founding, Upkeep upkeep) {
        this(currencies, exchange, pay, history, menu, vault, display, shops, publicLedger, loans, safety, founding, upkeep,
                new Requests(true, 24, 5), new Cash(true, 100, 10_000_000L), new Backups(false, 6, 10), new Bonds(true, 7, 500), new Tolls(true, 10, 30), new Tips(true, 10), new Atms(true, 5, 500, 0));
    }

    /** ATMs: how many a player may own, the most an owner may charge (basis points) and the fee a new one starts at. */
    public record Atms(boolean enabled, int maxPerPlayer, int maxFeeBps, int defaultFeeBps) {
    }

    /** Tip jars: how many a player may own. */
    public record Tips(boolean enabled, int maxPerPlayer) {
    }

    /**
     * Savings bonds: a banknote that matures. The issuer of a currency sets a rate (up to {@code maxBps}); a bond cashed after
     * {@code days} days pays that interest, out of the currency's bank, which sets the interest aside when the bond is bought.
     */
    public record Bonds(boolean enabled, int days, int maxBps) {
    }

    /** Toll signs: how many a player may own and the longest a gate stays open, in seconds. */
    public record Tolls(boolean enabled, int maxPerPlayer, int maxSeconds) {
    }

    /** Automatic copies of the database: how often, and how many to keep. */
    public record Backups(boolean enabled, int intervalHours, int keep) {
    }

    /** Payment requests: how long one stays open and how many a player may have open at once. */
    public record Requests(boolean enabled, int expireHours, int maxPending) {
    }

    /** Paper cash: the least and most (minor units) that one banknote may be worth. */
    public record Cash(boolean enabled, long minAmount, long maxAmount, boolean requireAtm) {
        public Cash(boolean enabled, long minAmount, long maxAmount) {
            this(enabled, minAmount, maxAmount, false);
        }

    }

    /** Supply bounds are in whole units; {@code creatorSharePercent} is how much of a new supply the issuer keeps. */
    public record Currencies(long minSupply, long maxSupply, int creatorSharePercent,
                             int maxPerPlayer, Symbols symbols) {
    }

    /**
     * What a currency symbol may contain: {@code special} allows currency, maths and other single-character signs
     * ({@code $ € ★}), {@code otherScripts} allows letters from other alphabets (Cyrillic, Greek, CJK...), and no
     * symbol is longer than {@code maxLength} characters.
     */
    public record Symbols(boolean special, int maxLength, boolean otherScripts) {
    }

    /**
     * {@code feeBps} is the fee a new currency starts with (its issuer can change it, up to {@code maxFeeBps}).
     * {@code liquidityFeePercent} is how much of every fee stays in the pool for its liquidity providers; the
     * rest goes to the bank of the currency paid in. {@code minPoolAmount} is the least either side of a new pool
     * may hold, in minor units.
     */
    public record Exchange(int feeBps, int maxFeeBps, int liquidityFeePercent, long minPoolAmount) {
    }

    public record Pay(long minAmount) {
    }

    public record History(int sampleMinutes) {
    }

    /** {@code tradePercents} are 1-99; a 100% button is always added. At most three. */
    public record Menu(List<Integer> tradePercents) {
    }

    /** The one currency plugins that only know the old Vault API (ExileBounty, say) can see. Blank = none. */
    public record Vault(String currency) {
    }

    /** Optional currency used to show "worth about" figures. Blank = none. */
    public record Display(String referenceCurrency) {
    }

    /** {@code maxTaxBps} caps the tax an issuer may put on shop sales in their currency. */
    public record Shops(boolean enabled, int maxPerPlayer, int maxTaxBps, Payment payment) {
        /** How customers pay in {@code [Shop]} and {@code [Buy]} shops. */
        public enum Payment { NOTES, WALLET, BOTH }

        public Shops(boolean enabled, int maxPerPlayer, int maxTaxBps) {
            this(enabled, maxPerPlayer, maxTaxBps, Payment.NOTES);
        }

        static Payment parse(String text) {
            return switch (text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "wallet", "digital" -> Payment.WALLET;
                case "both", "any" -> Payment.BOTH;
                default -> Payment.NOTES;
            };
        }
    }

    /**
     * A currency's public ledger records every big move, meaning one of at least {@code bigMovePercent} of the
     * currency's supply, and keeps the newest {@code keep} entries per currency.
     */
    public record PublicLedger(double bigMovePercent, int keep) {
    }

    /**
     * Limits that stop a currency's issuer from draining other people through the markets: how much the bank may pay
     * out ({@code vestPercentPerDay} of the supply a day, saved up to {@code vestBurstDays} days; 0 = no limit), how long an
     * issuer's own stake in a pool stays locked ({@code poolLockDays}; 0 = never), the most a single trade may move a
     * pool's price ({@code maxImpactPercent}; 0 = no limit) and the share of a currency's supply held by its issuer from
     * which players are warned ({@code issuerControlPercent}).
     */
    public record Safety(double vestPercentPerDay, double vestBurstDays, int poolLockDays, double maxImpactPercent,
                         int issuerControlPercent, int breakerWindowMinutes, double breakerMovePercent, int breakerHaltMinutes) {
        /** Without the circuit breaker. */
        public Safety(double vestPercentPerDay, double vestBurstDays, int poolLockDays, double maxImpactPercent, int issuerControlPercent) {
            this(vestPercentPerDay, vestBurstDays, poolLockDays, maxImpactPercent, issuerControlPercent, 60, 0, 15);
        }
    }

    /**
     * What founding a currency costs, in {@code item}s from the founder's inventory: a {@code deposit} that is given
     * back once the currency has {@code refundHolders} holders besides its issuer (and a market, if
     * {@code refundNeedsMarket}) and is {@code refundDays} old, plus a price by symbol length ({@code symbolPrice}) and
     * an extra for symbols that aren't plain letters and digits ({@code specialExtra}).
     */
    public record Founding(String item, int deposit, int refundHolders, boolean refundNeedsMarket, int refundDays,
                           java.util.Map<Integer, Integer> symbolPrice, int specialExtra) {
    }

    /**
     * What keeps a currency alive: each month {@code percentPerMonth} of what its issuer controls (bank and wallet) is burned,
     * and a currency with no holder but its issuer and no market for {@code unusedDays} days is removed (the issuer is warned
     * {@code warnDays} days before).
     */
    public record Upkeep(double percentPerMonth, int unusedDays, int warnDays) {
    }

    /**
     * Player-to-player loans. Amounts are minor units; {@code maxInterestBps} caps the flat interest a lender may charge for a
     * whole term; {@code maxActive} caps open offers + running loans per player in each role; {@code collectOnDue} takes what is
     * owed from the borrower's wallet when a loan falls due.
     */
    public record Loans(boolean enabled, long minAmount, int maxInterestBps, int maxDays, int maxActive, boolean collectOnDue, int checkSeconds) {
    }

    public static Settings load(FileConfiguration c, List<String> warnings) {
        long minSupply = Math.max(1, (long) c.getDouble("currencies.min-supply", 10_000));
        long maxSupply = Math.max(minSupply, (long) c.getDouble("currencies.max-supply", 1_000_000_000d));
        int share = c.getInt("currencies.creator-share-percent", 10);
        if (share < 0 || share > 100) {
            warnings.add("currencies.creator-share-percent must be 0-100; using 10");
            share = 10;
        }
        int symbolLength = c.getInt("currencies.symbols.max-length", 5);
        if (symbolLength < 1 || symbolLength > 8) {
            warnings.add("currencies.symbols.max-length must be 1-8; using 5");
            symbolLength = 5;
        }
        Symbols symbols = new Symbols(c.getBoolean("currencies.symbols.allow-special", true), symbolLength,
                c.getBoolean("currencies.symbols.allow-other-alphabets", false));
        Currencies currencies = new Currencies(minSupply, maxSupply, share,
                Math.max(1, c.getInt("currencies.max-per-player", 3)), symbols);

        double feePercent = c.getDouble("exchange.fee-percent", 1.0);
        if (feePercent < 0 || feePercent >= 50) {
            warnings.add("exchange.fee-percent must be between 0 and 50; using 1");
            feePercent = 1.0;
        }
        double maxFeePercent = c.getDouble("exchange.max-fee-percent", 5.0);
        if (maxFeePercent < feePercent || maxFeePercent >= 50) {
            warnings.add("exchange.max-fee-percent must be at least the default fee and under 50; using " + Math.max(5.0, feePercent));
            maxFeePercent = Math.max(5.0, feePercent);
        }
        int liquidityShare = c.getInt("exchange.liquidity-fee-share-percent", 50);
        if (liquidityShare < 0 || liquidityShare > 100) {
            warnings.add("exchange.liquidity-fee-share-percent must be 0-100; using 50");
            liquidityShare = 50;
        }
        Exchange exchange = new Exchange((int) Math.round(feePercent * 100), (int) Math.round(maxFeePercent * 100), liquidityShare,
                Math.max(1, minor(c.getDouble("exchange.min-pool-amount", 10), 1_000, "exchange.min-pool-amount", warnings)));

        Pay pay = new Pay(Math.max(1, minor(c.getDouble("pay.min-amount", 0.01), 1, "pay.min-amount", warnings)));
        History history = new History(Math.max(1, c.getInt("history.sample-minutes", 10)));

        List<Integer> percents = new ArrayList<>();
        for (Integer percent : c.getIntegerList("menu.trade-percents")) {
            if (percents.size() < 3 && percent >= 1 && percent < 100) {
                percents.add(percent);
            }
        }
        if (percents.isEmpty()) {
            percents = List.of(10, 25, 50);
        }

        return new Settings(currencies, exchange, pay, history, new Menu(List.copyOf(percents)),
                new Vault(clean(c.getString("vault.currency", ""))),
                new Display(clean(c.getString("display.reference-currency", ""))),
                new Shops(c.getBoolean("shops.enabled", true), Math.max(1, c.getInt("shops.max-per-player", 30)),
                        (int) Math.round(Math.max(0, Math.min(50, c.getDouble("shops.max-tax-percent", 10.0))) * 100),
                        Shops.parse(c.getString("shops.payment", "notes"))),
                new PublicLedger(Math.max(0, c.getDouble("ledger.big-move-percent", 1.0)), Math.max(50, c.getInt("ledger.keep", 1000))),
                new Loans(c.getBoolean("loans.enabled", true), Math.max(1, minor(c.getDouble("loans.min-amount", 1), 100, "loans.min-amount", warnings)),
                        (int) Math.round(Math.max(0, Math.min(1000, c.getDouble("loans.max-interest-percent", 100.0))) * 100),
                        Math.max(1, Math.min(3650, c.getInt("loans.max-days", 90))), Math.max(1, c.getInt("loans.max-active-per-player", 10)),
                        c.getBoolean("loans.collect-on-due", true), Math.max(5, c.getInt("loans.check-interval-seconds", 60))),
                safety(c, warnings), founding(c, warnings), upkeep(c, warnings),
                new Requests(c.getBoolean("requests.enabled", true), Math.max(1, Math.min(720, c.getInt("requests.expire-hours", 24))),
                        Math.max(1, c.getInt("requests.max-pending-per-player", 5))),
                new Cash(c.getBoolean("cash.enabled", true), Math.max(1, minor(c.getDouble("cash.min-amount", 0.10), 10, "cash.min-amount", warnings)),
                        Math.max(100, minor(c.getDouble("cash.max-amount", 100_000), 10_000_000L, "cash.max-amount", warnings)),
                        c.getBoolean("cash.require-atm", true)),
                new Backups(c.getBoolean("backups.enabled", true), Math.max(1, Math.min(720, c.getInt("backups.interval-hours", 6))),
                        Math.max(1, Math.min(1000, c.getInt("backups.keep", 10)))),
                new Bonds(c.getBoolean("bonds.enabled", true), Math.max(1, Math.min(365, c.getInt("bonds.days", 7))),
                        (int) Math.round(Math.max(0, Math.min(100, c.getDouble("bonds.max-interest-percent", 5.0))) * 100)),
                new Tolls(c.getBoolean("tolls.enabled", true), Math.max(1, c.getInt("tolls.max-per-player", 10)),
                        Math.max(1, Math.min(300, c.getInt("tolls.max-open-seconds", 30)))),
                new Tips(c.getBoolean("tips.enabled", true), Math.max(1, c.getInt("tips.max-per-player", 10))),
                atms(c));
    }

    private static Founding founding(org.bukkit.configuration.file.FileConfiguration c, List<String> warnings) {
        java.util.Map<Integer, Integer> prices = new java.util.TreeMap<>();
        var section = c.getConfigurationSection("founding.symbol-price");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    int length = Integer.parseInt(key);
                    int price = section.getInt(key);
                    if (length >= 1 && price >= 0) {
                        prices.put(length, price);
                    } else {
                        warnings.add("founding.symbol-price." + key + " is ignored (length 1 or more, price 0 or more)");
                    }
                } catch (NumberFormatException e) {
                    warnings.add("founding.symbol-price." + key + " is ignored (the key is a symbol length)");
                }
            }
        }
        return new Founding(clean(c.getString("founding.item", "DIAMOND")), Math.max(0, c.getInt("founding.deposit", 8)),
                Math.max(0, c.getInt("founding.refund-min-holders", 5)), c.getBoolean("founding.refund-requires-market", true),
                Math.max(0, c.getInt("founding.refund-after-days", 7)), java.util.Map.copyOf(prices),
                Math.max(0, c.getInt("founding.special-symbol-extra", 8)));
    }

    private static Upkeep upkeep(org.bukkit.configuration.file.FileConfiguration c, List<String> warnings) {
        double percent = c.getDouble("upkeep.percent-per-month", 1.0);
        if (percent < 0 || percent > 100) {
            warnings.add("upkeep.percent-per-month must be 0-100; using 1");
            percent = 1.0;
        }
        return new Upkeep(percent, Math.max(0, c.getInt("upkeep.unused-days", 30)), Math.max(0, c.getInt("upkeep.warn-days", 7)));
    }

    private static Safety safety(org.bukkit.configuration.file.FileConfiguration c, List<String> warnings) {
        double vest = c.getDouble("safety.bank-vest-percent-per-day", 2.0);
        if (vest < 0 || vest > 100) {
            warnings.add("safety.bank-vest-percent-per-day must be 0-100; using 2");
            vest = 2.0;
        }
        double burst = c.getDouble("safety.bank-vest-burst-days", 3.0);
        if (burst < 1 || burst > 365) {
            warnings.add("safety.bank-vest-burst-days must be 1-365; using 3");
            burst = 3.0;
        }
        int lock = c.getInt("safety.issuer-pool-lock-days", 7);
        if (lock < 0 || lock > 3650) {
            warnings.add("safety.issuer-pool-lock-days must be 0-3650; using 7");
            lock = 7;
        }
        double impact = c.getDouble("safety.max-price-impact-percent", 20.0);
        if (impact < 0 || impact > 1000) {
            warnings.add("safety.max-price-impact-percent must be 0-1000; using 20");
            impact = 20.0;
        }
        int control = c.getInt("safety.issuer-control-warning-percent", 50);
        if (control < 0 || control > 100) {
            warnings.add("safety.issuer-control-warning-percent must be 0-100; using 50");
            control = 50;
        }
        int window = c.getInt("safety.circuit-breaker-window-minutes", 60);
        double move = c.getDouble("safety.circuit-breaker-move-percent", 50.0);
        int halt = c.getInt("safety.circuit-breaker-halt-minutes", 15);
        if (window < 1 || window > 1440 || move < 0 || halt < 1 || halt > 1440) {
            warnings.add("safety.circuit-breaker-* values are out of range (window 1-1440, move 0 or more, halt 1-1440); using 60 / 50 / 15");
            window = 60;
            move = 50.0;
            halt = 15;
        }
        return new Safety(vest, burst, lock, impact, control, window, move, halt);
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static long minor(double major, long fallbackMinor, String path, List<String> warnings) {
        if (!Money.isUsable(major)) {
            warnings.add(path + ": " + major + " is not a valid amount; using " + Money.plain(fallbackMinor));
            return fallbackMinor;
        }
        return Money.toMinor(major);
    }

    private static Atms atms(org.bukkit.configuration.file.FileConfiguration c) {
        int max = (int) Math.round(Math.max(0, Math.min(50, c.getDouble("atms.max-fee-percent", 5.0))) * 100);
        int fee = (int) Math.round(Math.max(0, c.getDouble("atms.default-fee-percent", 0.0)) * 100);
        return new Atms(c.getBoolean("atms.enabled", true), Math.max(1, c.getInt("atms.max-per-player", 5)), max, Math.min(max, fee));
    }
}
