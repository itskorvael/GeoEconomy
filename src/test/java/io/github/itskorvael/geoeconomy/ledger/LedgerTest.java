package io.github.itskorvael.geoeconomy.ledger;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LedgerTest {

    private static final long SUPPLY = 1_000_000; // 10,000.00 units
    private static final long MIN_POOL = 1_000;   // 10.00

    private Path file;
    private Storage storage;
    private Ledger ledger;
    private final UUID alice = UUID.nameUUIDFromBytes("alice".getBytes());
    private final UUID bob = UUID.nameUUIDFromBytes("bob".getBytes());
    private final UUID carol = UUID.nameUUIDFromBytes("carol".getBytes());

    /** The safety limits are off unless a test turns them on. */
    private static final Settings.Safety NO_LIMITS = new Settings.Safety(0, 3, 0, 0, 0);
    private static Settings.Safety safety = NO_LIMITS;
    private static Settings.Upkeep upkeep = new Settings.Upkeep(0, 0, 0);

    private static Settings settings() {
        return new Settings(new Settings.Currencies(100, 1_000_000_000L, 10, 3, new Settings.Symbols(true, 5, false)),
                new Settings.Exchange(100, 500, 50, MIN_POOL), new Settings.Pay(1), new Settings.History(10),
                new Settings.Menu(List.of(10, 25, 50)), new Settings.Vault(""), new Settings.Display(""),
                new Settings.Shops(true, 30, 1_000), new Settings.PublicLedger(1.0, 1000),
                new Settings.Loans(true, 100, 10_000, 90, 10, true, 60), safety, new Settings.Founding("DIAMOND", 0, 5, true, 7, java.util.Map.of(), 0), upkeep);
    }

    @BeforeEach
    void open(@TempDir Path dir) throws Exception {
        file = dir.resolve("eco.db");
        storage = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger());
        storage.initialize();
        safety = NO_LIMITS;
        upkeep = new Settings.Upkeep(0, 0, 0);
        ledger = new Ledger(storage, LedgerTest::settings);
        ledger.load();
    }

    @AfterEach
    void close() {
        storage.close();
    }

    private Currency found(UUID issuer, String name, String symbol) {
        Ledger.Created created = ledger.create(issuer, name, symbol, SUPPLY);
        assertEquals(Ledger.CreateResult.OK, created.result(), name);
        return created.currency();
    }

    /** Hands units out of a currency's bank to a player. */
    private void give(String currency, UUID to, long amount) {
        assertEquals(Ledger.BankResult.OK, ledger.staffGive("test", currency, to, amount));
    }

    /** Every unit of a currency must be in a wallet, its bank, or a pool - nowhere else, nowhere twice. */
    private void assertConserved(String id) {
        Currency c = ledger.currency(id).orElseThrow();
        assertEquals(c.supply(), ledger.inWallets(id) + c.bank() + ledger.inPools(id), "units of " + id);
    }

    // ── creating ───────────────────────────────────────────────────────────

    @Test
    void aNewCurrencyKeepsASmallShareForTheIssuerAndTheRestInTheBank() {
        Currency gold = found(alice, "Gold", "gld");
        assertEquals("gold", gold.id());
        assertEquals("GLD", gold.symbol());
        assertEquals(SUPPLY / 10, ledger.balance(alice, "gold"), "the issuer keeps 10%");
        assertEquals(SUPPLY - SUPPLY / 10, gold.bank(), "the rest is in the bank");
        assertEquals(SUPPLY, gold.supply());
        assertConserved("gold");
    }

    @Test
    void creationRulesAreEnforced() {
        assertEquals(Ledger.CreateResult.BAD_NAME, ledger.create(alice, "x", "X", SUPPLY).result());
        assertEquals(Ledger.CreateResult.BAD_NAME, ledger.create(alice, "bank", "BNK", SUPPLY).result());
        assertEquals(Ledger.CreateResult.BAD_SYMBOL, ledger.create(alice, "Gold", "TOOLONG", SUPPLY).result());
        assertEquals(Ledger.CreateResult.SUPPLY_RANGE, ledger.create(alice, "Gold", "GLD", 9_999).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(alice, "Gold", "GLD", SUPPLY).result());
        assertEquals(Ledger.CreateResult.NAME_TAKEN, ledger.create(bob, "GOLD", "G2", SUPPLY).result());
        assertEquals(Ledger.CreateResult.SYMBOL_TAKEN, ledger.create(bob, "Silver", "gld", SUPPLY).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(alice, "Silver", "SLV", SUPPLY).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(alice, "Copper", "CPR", SUPPLY).result());
        assertEquals(Ledger.CreateResult.LIMIT_REACHED, ledger.create(alice, "Tin", "TIN", SUPPLY).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(bob, "Tin", "TIN", SUPPLY).result(), "limits are per player");
    }

    @Test
    void resolvesANameOrASymbolCaseInsensitively() {
        found(alice, "Gold", "GLD");
        assertEquals("gold", ledger.resolve("GOLD").orElseThrow());
        assertEquals("gold", ledger.resolve("gld").orElseThrow());
        assertTrue(ledger.resolve("unobtainium").isEmpty());
    }

    // ── balances & banks ───────────────────────────────────────────────────

    @Test
    void transfersMoveMoneyAndCreateNone() {
        found(alice, "Gold", "GLD");
        give("gold", alice, 50_000);
        long before = ledger.balance(alice, "gold");
        assertEquals(Ledger.TransferResult.OK, ledger.transfer(alice, bob, "gold", 4_000));
        assertEquals(before - 4_000, ledger.balance(alice, "gold"));
        assertEquals(4_000, ledger.balance(bob, "gold"));
        assertEquals(Ledger.TransferResult.INSUFFICIENT, ledger.transfer(bob, alice, "gold", 4_001));
        assertEquals(Ledger.TransferResult.SAME_ACCOUNT, ledger.transfer(alice, alice, "gold", 1));
        assertEquals(Ledger.TransferResult.INVALID, ledger.transfer(alice, bob, "gold", 0));
        assertEquals(Ledger.TransferResult.UNKNOWN_CURRENCY, ledger.transfer(alice, bob, "nope", 1));
        assertConserved("gold");
    }

    @Test
    void onlyTheIssuerCanHandOutOfTheBank() {
        Currency gold = found(alice, "Gold", "GLD");
        long bank = gold.bank();
        assertEquals(Ledger.BankResult.NOT_ISSUER, ledger.bankPay(bob, "gold", carol, 100));
        assertEquals(Ledger.BankResult.OK, ledger.bankPay(alice, "gold", bob, 25_000));
        assertEquals(25_000, ledger.balance(bob, "gold"));
        assertEquals(bank - 25_000, gold.bank());
        assertEquals(Ledger.BankResult.INSUFFICIENT, ledger.bankPay(alice, "gold", bob, bank));
        assertEquals(Ledger.BankResult.INVALID, ledger.bankPay(alice, "gold", bob, 0));
        assertEquals(Ledger.BankResult.UNKNOWN_CURRENCY, ledger.bankPay(alice, "nope", bob, 5));
        assertConserved("gold");
    }

    @Test
    void theIssuerCanPutUnitsBackInTheBank() {
        Currency gold = found(alice, "Gold", "GLD");
        long bank = gold.bank();
        assertEquals(Ledger.BankResult.OK, ledger.bankDeposit(alice, "gold", 10_000));
        assertEquals(bank + 10_000, gold.bank());
        assertEquals(Ledger.BankResult.NOT_ISSUER, ledger.bankDeposit(bob, "gold", 1));
        assertEquals(Ledger.BankResult.INSUFFICIENT, ledger.bankDeposit(alice, "gold", SUPPLY));
        assertConserved("gold");
    }

    @Test
    void staffMovesGoThroughTheBankSoNothingIsCreated() {
        Currency gold = found(alice, "Gold", "GLD");
        assertEquals(Ledger.BankResult.OK, ledger.staffGive("mod", "gold", carol, 777));
        assertEquals(777, ledger.balance(carol, "gold"));
        assertEquals(Ledger.BankResult.OK, ledger.staffTake("mod", "gold", carol, 700));
        assertEquals(77, ledger.balance(carol, "gold"));
        assertEquals(Ledger.BankResult.INSUFFICIENT, ledger.staffTake("mod", "gold", carol, 78));
        assertConserved("gold");
        assertEquals(SUPPLY, gold.supply());
    }

    @Test
    void concurrentTransfersNeverLoseOrInventMoney() throws Exception {
        found(alice, "Gold", "GLD");
        give("gold", alice, 300_000);
        give("gold", bob, 300_000);
        long total = ledger.balance(alice, "gold") + ledger.balance(bob, "gold");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 4_000; i++) {
            boolean forward = i % 2 == 0;
            pool.submit(() -> ledger.transfer(forward ? alice : bob, forward ? bob : alice, "gold", 37));
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS));
        assertEquals(total, ledger.balance(alice, "gold") + ledger.balance(bob, "gold"));
        assertConserved("gold");
    }

    @Test
    void classicVaultStyleDepositsMintAndWithdrawalsBurnWhileTheBooksStillBalance() {
        Currency gold = found(alice, "Gold", "GLD");
        long supply = gold.supply();
        assertTrue(ledger.deposit(bob, "gold", 5_000));
        assertEquals(supply + 5_000, gold.supply(), "a deposit mints");
        assertEquals(5_000, ledger.balance(bob, "gold"));
        assertConserved("gold");
        assertTrue(ledger.withdraw(bob, "gold", 2_000));
        assertEquals(supply + 3_000, gold.supply(), "a withdrawal burns");
        assertFalse(ledger.withdraw(bob, "gold", 3_001), "can't overdraw");
        assertEquals(3_000, ledger.balance(bob, "gold"));
        assertFalse(ledger.deposit(bob, "nope", 1));
        assertConserved("gold");
    }

    // ── pools ──────────────────────────────────────────────────────────────

    /** Gold, Silver and Copper, each issued by someone different, with the issuers holding some of everything. */
    private void threeCurrencies() {
        found(alice, "Gold", "GLD");
        found(bob, "Silver", "SLV");
        found(carol, "Copper", "CPR");
        for (UUID p : new UUID[]{alice, bob, carol}) {
            for (String c : new String[]{"gold", "silver", "copper"}) {
                give(c, p, 250_000);
            }
        }
    }

    @Test
    void openingAPoolSetsTheRateFromTheTwoAmounts() {
        threeCurrencies();
        Ledger.Opened opened = ledger.openPool(alice, "gold", "silver", 20_000, 60_000); // 1 GLD = 3 SLV
        assertEquals(Ledger.PoolResult.OK, opened.result());
        MarketPool pool = opened.pool();
        assertEquals(3.0, pool.price("gold", "silver"), 1e-12);
        assertEquals(1.0 / 3.0, pool.price("silver", "gold"), 1e-12);
        assertEquals("gold|silver", pool.key());
        assertTrue(ledger.pool("silver", "gold").isPresent(), "order doesn't matter");
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void thePairOrderTheOpenerTypesDoesNotMatter() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "silver", "gold", 60_000, 20_000).pool(); // typed silver first
        assertEquals(3.0, pool.price("gold", "silver"), 1e-12);
        assertEquals(20_000, pool.reserve("gold"));
        assertEquals(60_000, pool.reserve("silver"));
    }

    @Test
    void poolOpeningRulesAreEnforced() {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.SAME_CURRENCY, ledger.openPool(alice, "gold", "gold", 5_000, 5_000).result());
        assertEquals(Ledger.PoolResult.UNKNOWN_CURRENCY, ledger.openPool(alice, "gold", "nope", 5_000, 5_000).result());
        assertEquals(Ledger.PoolResult.TOO_SMALL, ledger.openPool(alice, "gold", "silver", MIN_POOL - 1, 5_000).result());
        assertEquals(Ledger.PoolResult.INSUFFICIENT, ledger.openPool(alice, "gold", "silver", 999_999_999, 5_000).result(),
                "can't pay for it, and alice is not silver's issuer");
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 5_000, 5_000).result());
        assertEquals(Ledger.PoolResult.EXISTS, ledger.openPool(bob, "silver", "gold", 5_000, 5_000).result());
    }

    @Test
    void theIssuerCanTopUpTheirSideFromTheBankButNobodyElseCan() {
        Currency gold = found(alice, "Gold", "GLD");
        found(bob, "Silver", "SLV");
        found(carol, "Copper", "CPR");
        give("silver", alice, 50_000);
        long walletGold = ledger.balance(alice, "gold"); // the issuer's 10%
        long bankBefore = gold.bank();
        long want = walletGold + 200_000; // more than the wallet holds
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", want, 50_000).result());
        assertEquals(0, ledger.balance(alice, "gold"), "wallet emptied first");
        assertEquals(bankBefore - 200_000, gold.bank(), "the shortfall came out of the bank");
        assertEquals(want, ledger.pool("gold", "silver").orElseThrow().reserve("gold"));
        assertConserved("gold");
        assertConserved("silver");

        // bob issued silver, not gold or copper: he can't draw those from their banks
        give("gold", bob, 1_000);
        give("copper", bob, 1_000);
        assertEquals(Ledger.PoolResult.INSUFFICIENT, ledger.openPool(bob, "gold", "copper", 50_000, 5_000).result());
        // ...but he can top up his own silver side from silver's bank
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "silver", "copper", 400_000, 1_000).result());
        assertConserved("silver");
    }

    // ── exchange ───────────────────────────────────────────────────────────

    @Test
    void buyingMovesTheRateAndHalfTheFeeGrowsTheBankOfWhatYouPaid() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        Currency gold = ledger.currency("gold").orElseThrow();
        Currency silver = ledger.currency("silver").orElseThrow();
        double before = ledger.pool("gold", "silver").orElseThrow().price("gold", "silver");
        long silverBank = silver.bank();
        long carolSilver = ledger.balance(carol, "silver");

        Ledger.Swap swap = ledger.exchange(carol, "silver", "gold", 6_000); // pay silver, get gold
        assertEquals(Ledger.SwapResult.OK, swap.result());
        assertFalse(swap.routed());
        assertEquals(carolSilver - 6_000, ledger.balance(carol, "silver"));
        assertTrue(ledger.balance(carol, "gold") > 250_000);
        assertEquals(30, silver.bank() - silverBank, "half of the 1% fee (60) went to the bank of the currency paid in; the other half stayed in the pool");
        assertTrue(ledger.pool("gold", "silver").orElseThrow().price("gold", "silver") > before, "gold got more expensive");
        assertConserved("gold");
        assertConserved("silver");
        assertTrue(gold.bank() > 0);
    }

    @Test
    void aRoundTripAlwaysLosesSomething() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        long start = ledger.balance(carol, "silver");
        Ledger.Swap there = ledger.exchange(carol, "silver", "gold", 10_000);
        Ledger.Swap back = ledger.exchange(carol, "gold", "silver", there.out());
        assertEquals(Ledger.SwapResult.OK, back.result());
        assertTrue(ledger.balance(carol, "silver") < start);
    }

    @Test
    void aQuoteMatchesWhatTheExchangeThenDoes() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        Ledger.Swap quote = ledger.quote("silver", "gold", 7_777);
        Ledger.Swap real = ledger.exchange(carol, "silver", "gold", 7_777);
        assertEquals(quote.out(), real.out());
    }

    @Test
    void failedExchangesChangeNothing() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        long a = pool.reserve("gold");
        long b = pool.reserve("silver");
        assertEquals(Ledger.SwapResult.INSUFFICIENT, ledger.exchange(carol, "silver", "gold", 999_999_999).result());
        assertEquals(Ledger.SwapResult.SAME_CURRENCY, ledger.exchange(carol, "gold", "gold", 10).result());
        assertEquals(Ledger.SwapResult.UNKNOWN_CURRENCY, ledger.exchange(carol, "gold", "nope", 10).result());
        assertEquals(Ledger.SwapResult.NO_ROUTE, ledger.exchange(carol, "gold", "copper", 10).result());
        assertEquals(Ledger.SwapResult.TOO_SMALL, ledger.exchange(carol, "silver", "gold", 1).result());
        assertEquals(a, pool.reserve("gold"));
        assertEquals(b, pool.reserve("silver"));
    }

    @Test
    void currenciesWithNoPoolBetweenThemRouteThroughACurrencyThatConnectsThem() {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 20_000, 60_000).result());   // 1 GLD = 3 SLV
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "silver", "copper", 60_000, 120_000).result());  // 1 SLV = 2 CPR
        assertEquals(Ledger.SwapResult.OK, ledger.quote("gold", "copper", 1_000).result());

        long goldBefore = ledger.balance(carol, "gold");
        long silverBefore = ledger.balance(carol, "silver");
        long copperBefore = ledger.balance(carol, "copper");
        Ledger.Swap swap = ledger.exchange(carol, "gold", "copper", 1_000);

        assertEquals(Ledger.SwapResult.OK, swap.result());
        assertTrue(swap.routed());
        assertEquals(2, swap.hops().size());
        assertEquals("silver", swap.hops().get(0).to(), "through silver");
        assertTrue(swap.out() > 0 && swap.out() < 6_000, "about 6 copper per gold, less fees and slippage: " + swap.out());
        assertEquals(goldBefore - 1_000, ledger.balance(carol, "gold"));
        assertEquals(copperBefore + swap.out(), ledger.balance(carol, "copper"));
        assertEquals(silverBefore, ledger.balance(carol, "silver"), "the middle currency never touches the wallet");
        for (String id : new String[]{"gold", "silver", "copper"}) {
            assertConserved(id);
        }
    }

    @Test
    void theBetterRouteWinsWhenThereIsADirectPoolToo() {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 60_000, 180_000).result());    // deep: 1 GLD = 3 SLV
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(carol, "silver", "copper", 180_000, 360_000).result()); // deep: 1 SLV = 2 CPR => 6 CPR per GLD
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "copper", 2_000, 4_000).result());       // shallow and poor: 1 GLD = 2 CPR
        Ledger.Swap swap = ledger.quote("gold", "copper", 5_000);
        assertTrue(swap.routed(), "the deep two-hop route beats the shallow direct pool");
        assertTrue(swap.out() > 20_000, "got " + swap.out());
        Ledger.Swap direct = ledger.quote("copper", "gold", 100);
        assertFalse(direct.routed() && direct.out() == 0);
    }

    @Test
    void unconnectedCurrenciesHaveNoRoute() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        assertEquals(Ledger.SwapResult.NO_ROUTE, ledger.quote("copper", "gold", 1_000).result());
        assertTrue(ledger.rate("copper", "gold").isEmpty());
    }

    @Test
    void ratesAndWorthFollowThePoolsDirectlyOrThroughOne() {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 20_000, 60_000).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "silver", "copper", 60_000, 120_000).result());
        assertEquals(3.0, ledger.rate("gold", "silver").getAsDouble(), 1e-12);
        assertEquals(6.0, ledger.rate("gold", "copper").getAsDouble(), 1e-12, "3 silver x 2 copper");
        assertEquals(1.0, ledger.rate("gold", "gold").getAsDouble(), 1e-12);
        assertEquals(6_000L, ledger.worth("gold", 1_000, "copper").orElseThrow());
    }

    @Test
    void nothingIsEverCreatedOrDestroyedByTrading() {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 80_000, 240_000).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "silver", "copper", 100_000, 200_000).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(carol, "copper", "gold", 200_000, 33_000).result());
        String[] ids = {"gold", "silver", "copper"};
        UUID[] players = {alice, bob, carol};
        Random random = new Random(7);
        for (int i = 0; i < 6_000; i++) {
            ledger.exchange(players[random.nextInt(3)], ids[random.nextInt(3)], ids[random.nextInt(3)], 1 + random.nextInt(9_000));
            if (i % 500 == 0) {
                for (String id : ids) {
                    assertConserved(id);
                }
            }
        }
        for (String id : ids) {
            assertConserved(id);
        }
        for (MarketPool pool : ledger.pools()) {
            assertTrue(pool.reserve(pool.a()) > 0 && pool.reserve(pool.b()) > 0, "pool " + pool.key() + " stayed alive");
        }
        long fees = ledger.currencies().stream().mapToLong(Currency::bank).sum();
        assertTrue(fees > 0);
    }

    // ── persistence ────────────────────────────────────────────────────────

    @Test
    void everythingSurvivesARestart() throws Exception {
        threeCurrencies();
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 20_000, 60_000).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "silver", "copper", 60_000, 120_000).result());
        ledger.exchange(carol, "gold", "copper", 1_000);
        ledger.exchange(carol, "silver", "gold", 2_345);
        ledger.bankPay(alice, "gold", bob, 999);
        long goldBank = ledger.currency("gold").orElseThrow().bank();
        long silverBank = ledger.currency("silver").orElseThrow().bank();
        long carolCopper = ledger.balance(carol, "copper");
        long reserveGold = ledger.pool("gold", "silver").orElseThrow().reserve("gold");
        long reserveCopper = ledger.pool("silver", "copper").orElseThrow().reserve("copper");
        storage.close(); // drains queued writes

        try (Storage reopened = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger())) {
            reopened.initialize();
            Ledger fresh = new Ledger(reopened, LedgerTest::settings);
            fresh.load();
            assertEquals(3, fresh.currencies().size());
            assertEquals(2, fresh.pools().size());
            assertEquals(goldBank, fresh.currency("gold").orElseThrow().bank());
            assertEquals(silverBank, fresh.currency("silver").orElseThrow().bank());
            assertEquals(alice, fresh.currency("gold").orElseThrow().issuer());
            assertEquals(carolCopper, fresh.balance(carol, "copper"));
            assertEquals(reserveGold, fresh.pool("silver", "gold").orElseThrow().reserve("gold"));
            assertEquals(reserveCopper, fresh.pool("copper", "silver").orElseThrow().reserve("copper"));
            assertNotNull(fresh.resolve("cpr").orElse(null));
            for (String id : new String[]{"gold", "silver", "copper"}) {
                Currency c = fresh.currency(id).orElseThrow();
                assertEquals(c.supply(), fresh.inWallets(id) + c.bank() + fresh.inPools(id), id + " after restart");
            }
        }
    }

    // ── terms the issuer sets ──────────────────────────────────────────────

    @Test
    void newCurrenciesStartWithTheServerDefaultFeeAndNoTax() {
        Currency gold = found(alice, "Gold", "GLD");
        assertEquals(100, gold.feeBps());
        assertEquals(0, gold.taxBps());
    }

    @Test
    void onlyTheIssuerSetsTheFeeAndTaxAndTheServerCapsThem() {
        Currency gold = found(alice, "Gold", "GLD");
        assertEquals(Ledger.SettingResult.NOT_ISSUER, ledger.setFee(bob, "gold", 50));
        assertEquals(Ledger.SettingResult.NOT_ISSUER, ledger.setTax(bob, "gold", 50));
        assertEquals(Ledger.SettingResult.OUT_OF_RANGE, ledger.setFee(alice, "gold", 501), "capped at 5%");
        assertEquals(Ledger.SettingResult.OUT_OF_RANGE, ledger.setTax(alice, "gold", 1_001), "capped at 10%");
        assertEquals(Ledger.SettingResult.OUT_OF_RANGE, ledger.setFee(alice, "gold", -1));
        assertEquals(Ledger.SettingResult.UNKNOWN_CURRENCY, ledger.setFee(alice, "nope", 50));
        assertEquals(Ledger.SettingResult.OK, ledger.setFee(alice, "gold", 250));
        assertEquals(Ledger.SettingResult.OK, ledger.setTax(alice, "gold", 500));
        assertEquals(250, gold.feeBps());
        assertEquals(500, gold.taxBps());
    }

    @Test
    void theFeeOnATradeIsTheOneSetByTheIssuerOfWhatYouPayIn() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 40_000, 120_000);
        ledger.setFee(alice, "gold", 0);   // gold: free to pay in
        ledger.setFee(bob, "silver", 500); // silver: 5% to pay in
        Ledger.Swap payGold = ledger.quote("gold", "silver", 10_000);
        Ledger.Swap paySilver = ledger.quote("silver", "gold", 30_000);
        assertEquals(0, payGold.hops().get(0).fee(), "paying in gold costs nothing");
        assertEquals(1_500, paySilver.hops().get(0).fee(), "paying in silver costs 5% of 30,000");
    }

    @Test
    void aSaleTaxGoesToTheCurrencysBankAndTheSellerGetsTheRest() {
        Currency gold = found(alice, "Gold", "GLD");
        give("gold", bob, 100_000);
        give("gold", carol, 100_000);
        ledger.setTax(alice, "gold", 500); // 5%
        long bank = gold.bank();
        Ledger.Sale sale = ledger.sale(bob, carol, "gold", 20_000);
        assertEquals(Ledger.TransferResult.OK, sale.result());
        assertEquals(1_000, sale.tax());
        assertEquals(80_000, ledger.balance(bob, "gold"), "the payer pays the full price");
        assertEquals(100_000 + 19_000, ledger.balance(carol, "gold"), "the seller gets it less tax");
        assertEquals(bank + 1_000, gold.bank());
        assertConserved("gold");
        assertEquals(Ledger.TransferResult.INSUFFICIENT, ledger.sale(bob, carol, "gold", 999_999).result());
        assertEquals(Ledger.TransferResult.SAME_ACCOUNT, ledger.sale(bob, bob, "gold", 1).result());
    }

    @Test
    void aQuietSaleMovesMoneyAndTaxTheSameWay() {
        Currency gold = found(alice, "Gold", "GLD");
        give("gold", bob, 100_000);
        give("gold", carol, 100_000);
        ledger.setTax(alice, "gold", 500); // 5%
        long bank = gold.bank();
        Ledger.Sale sale = ledger.saleQuiet(bob, carol, "gold", 20_000);
        assertEquals(Ledger.TransferResult.OK, sale.result());
        assertEquals(1_000, sale.tax());
        assertEquals(80_000, ledger.balance(bob, "gold"));
        assertEquals(119_000, ledger.balance(carol, "gold"));
        assertEquals(bank + 1_000, gold.bank());
        assertConserved("gold");
    }

    // ── liquidity ──────────────────────────────────────────────────────────

    @Test
    void theOpenerOwnsAllTheSharesAtFirst() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 80_000).pool();
        assertEquals(40_000, pool.totalShares(), "geometric mean of the two amounts");
        assertEquals(40_000, ledger.sharesOf(pool, alice));
        assertEquals(1, ledger.positions(alice).size());
        assertTrue(ledger.positions(bob).isEmpty());
    }

    @Test
    void anyoneCanAddLiquidityAtTheCurrentRateAndGetsAProportionalStake() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        double rate = pool.price("gold", "silver");
        Ledger.Liquidity added = ledger.addLiquidity(bob, "gold", 10_000, "silver");
        assertEquals(Ledger.LiquidityResult.OK, added.result());
        assertEquals(10_000, added.amountX());
        assertEquals(30_000, added.amountY(), "the other side is worked out to keep the rate");
        assertEquals(rate, pool.price("gold", "silver"), 1e-9, "adding liquidity doesn't move the price");
        assertEquals(30_000, pool.reserve("gold"));
        assertEquals(90_000, pool.reserve("silver"));
        long total = pool.totalShares();
        assertEquals(1.0 / 3.0, ledger.sharesOf(pool, bob) / (double) total, 1e-3, "bob put in a third of the pool");
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void addingLiquidityCanBeGivenInEitherCurrencyOfThePair() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        Ledger.Liquidity added = ledger.addLiquidity(bob, "silver", 30_000, "gold");
        assertEquals(Ledger.LiquidityResult.OK, added.result());
        assertEquals(30_000, added.amountX(), "x is the silver the player named");
        assertEquals(10_000, added.amountY());
        assertEquals(30_000, pool.reserve("gold"));
    }

    @Test
    void liquidityRulesAreEnforced() {
        threeCurrencies();
        assertEquals(Ledger.LiquidityResult.NO_POOL, ledger.addLiquidity(bob, "gold", 100, "silver").result());
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        assertEquals(Ledger.LiquidityResult.UNKNOWN_CURRENCY, ledger.addLiquidity(bob, "gold", 100, "nope").result());
        assertEquals(Ledger.LiquidityResult.TOO_SMALL, ledger.addLiquidity(bob, "gold", 0, "silver").result());
        assertEquals(Ledger.LiquidityResult.INSUFFICIENT, ledger.addLiquidity(bob, "gold", 9_999_999, "silver").result());
        assertEquals(Ledger.LiquidityResult.NOTHING_TO_REMOVE, ledger.removeLiquidity(bob, "gold", "silver", 100).result(),
                "bob has no stake");
        assertEquals(Ledger.LiquidityResult.NO_POOL, ledger.removeLiquidity(bob, "gold", "copper", 100).result());
    }

    @Test
    void withdrawingGetsBackAtMostWhatYouPutInUntilTradesPayFees() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        long goldBefore = ledger.balance(bob, "gold");
        long silverBefore = ledger.balance(bob, "silver");
        Ledger.Liquidity added = ledger.addLiquidity(bob, "gold", 10_000, "silver");
        Ledger.Liquidity removed = ledger.removeLiquidity(bob, "gold", "silver", 100);
        assertEquals(Ledger.LiquidityResult.OK, removed.result());
        assertTrue(removed.amountX() <= added.amountX() && removed.amountY() <= added.amountY(), "rounding favours the pool");
        assertTrue(ledger.balance(bob, "gold") >= goldBefore - 1 && ledger.balance(bob, "silver") >= silverBefore - 1);
        assertEquals(0, ledger.sharesOf(pool, bob));
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void providersEarnTheFeesThatStayInThePool() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        Ledger.Liquidity added = ledger.addLiquidity(bob, "gold", 10_000, "silver");
        // Traders churn the pool back and forth; each round trip leaves fees behind.
        for (int i = 0; i < 400; i++) {
            ledger.exchange(carol, "silver", "gold", 3_000);
            ledger.exchange(carol, "gold", "silver", ledger.balance(carol, "gold") > 0 ? 1_000 : 1);
        }
        Ledger.Liquidity removed = ledger.removeLiquidity(bob, "gold", "silver", 100);
        assertEquals(Ledger.LiquidityResult.OK, removed.result());
        java.math.BigInteger deposited = java.math.BigInteger.valueOf(added.amountX()).multiply(java.math.BigInteger.valueOf(added.amountY()));
        java.math.BigInteger withdrawn = java.math.BigInteger.valueOf(removed.amountX()).multiply(java.math.BigInteger.valueOf(removed.amountY()));
        assertTrue(withdrawn.compareTo(deposited) > 0, "the stake grew: " + deposited + " -> " + withdrawn);
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void thePoolClosesWhenTheLastProviderLeavesAndCanBeReopened() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        assertEquals(Ledger.LiquidityResult.OK, ledger.removeLiquidity(alice, "gold", "silver", 100).result());
        assertTrue(ledger.pool("gold", "silver").isEmpty(), "closed");
        assertEquals(Ledger.SwapResult.NO_ROUTE, ledger.quote("gold", "silver", 100).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(bob, "gold", "silver", 5_000, 5_000).result(), "a new pool can open");
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void partialWithdrawalsLeaveTheRestInPlace() {
        threeCurrencies();
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        long shares = ledger.sharesOf(pool, alice);
        assertEquals(Ledger.LiquidityResult.OK, ledger.removeLiquidity(alice, "gold", "silver", 25).result());
        assertEquals(shares - shares * 25 / 100, ledger.sharesOf(pool, alice));
        assertTrue(pool.reserve("gold") >= 15_000 && pool.reserve("gold") <= 15_005,
                "about a quarter of 20,000 came out, rounded in the pool's favour: " + pool.reserve("gold"));
        assertTrue(pool.reserve("silver") >= 45_000 && pool.reserve("silver") <= 45_015, "" + pool.reserve("silver"));
    }

    @Test
    void theIssuerCanFundLiquidityFromTheBank() {
        Currency gold = found(alice, "Gold", "GLD");
        found(bob, "Silver", "SLV");
        give("silver", alice, 300_000);
        ledger.openPool(alice, "gold", "silver", 100_000, 300_000); // gold drawn from the bank beyond alice's 10%
        long bankAfterOpen = gold.bank();
        give("silver", alice, 100_000); // the silver side of the deposit (60,000 at this pool's rate)
        assertEquals(Ledger.LiquidityResult.OK, ledger.addLiquidity(alice, "gold", 20_000, "silver").result());
        assertEquals(bankAfterOpen - 20_000, gold.bank(), "no gold in the wallet, so the bank covered it");
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void liquidityAndTradingTogetherNeverCreateOrDestroyUnits() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 80_000, 240_000);
        ledger.openPool(bob, "silver", "copper", 100_000, 200_000);
        String[] ids = {"gold", "silver", "copper"};
        UUID[] players = {alice, bob, carol};
        Random random = new Random(11);
        for (int i = 0; i < 4_000; i++) {
            UUID who = players[random.nextInt(3)];
            switch (random.nextInt(4)) {
                case 0, 1 -> ledger.exchange(who, ids[random.nextInt(3)], ids[random.nextInt(3)], 1 + random.nextInt(8_000));
                case 2 -> ledger.addLiquidity(who, ids[random.nextInt(2)], 1 + random.nextInt(5_000), ids[1 + random.nextInt(2)]);
                default -> ledger.removeLiquidity(who, "gold", "silver", 1 + random.nextInt(60));
            }
            if (i % 400 == 0) {
                for (String id : ids) {
                    assertConserved(id);
                }
            }
        }
        for (String id : ids) {
            assertConserved(id);
        }
    }

    // ── the public ledger ──────────────────────────────────────────────────

    @Test
    void theLedgerRecordsWhatTheIssuerDoes() {
        found(alice, "Gold", "GLD");
        found(bob, "Silver", "SLV");
        ledger.bankPay(alice, "gold", bob, 25_000);
        ledger.setFee(alice, "gold", 200);
        ledger.openPool(bob, "gold", "silver", 20_000, 60_000);
        var events = ledger.events("gold", 20, 0);
        List<String> types = events.stream().map(LedgerEvent::type).toList();
        assertEquals(List.of("POOL_OPEN", "SETTING", "BANK_PAY", "CREATE"), types, "newest first");
        LedgerEvent pay = events.get(2);
        assertEquals(alice.toString(), pay.actor());
        assertEquals(bob.toString(), pay.target());
        assertEquals(25_000, pay.amount());
        assertTrue(events.get(1).note().contains("1.00%") && events.get(1).note().contains("2.00%"), events.get(1).note());
        assertEquals(4, ledger.eventCount("gold"));
        assertEquals(2, ledger.events("gold", 2, 2).size(), "paging works");
    }

    @Test
    void onlyBigPaymentsAndTradesAreRecorded() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 80_000, 240_000);
        int before = ledger.eventCount("gold");
        // 1% of a 1,000,000 supply is 10,000
        ledger.transfer(alice, bob, "gold", 9_999);
        assertEquals(before, ledger.eventCount("gold"), "a small payment isn't recorded");
        ledger.transfer(alice, bob, "gold", 10_000);
        assertEquals(before + 1, ledger.eventCount("gold"));
        assertEquals("BIG_PAY", ledger.events("gold", 1, 0).get(0).type());
        ledger.exchange(carol, "gold", "silver", 20_000);
        assertTrue(ledger.events("gold", 3, 0).stream().anyMatch(e -> e.type().equals("BIG_TRADE")), "a big trade is");
    }

    @Test
    void classicVaultMintsAndBurnsAreRecordedWhenBig() {
        found(alice, "Gold", "GLD");
        ledger.deposit(bob, "gold", 50_000);
        ledger.withdraw(bob, "gold", 20_000);
        List<String> types = ledger.events("gold", 5, 0).stream().map(LedgerEvent::type).toList();
        assertEquals(List.of("BURN", "MINT", "CREATE"), types);
    }

    @Test
    void theLedgerKeepsOnlyTheNewestEntries() {
        found(alice, "Gold", "GLD");
        for (int i = 0; i < 1_300; i++) {
            ledger.bankPay(alice, "gold", bob, 1);
        }
        assertTrue(ledger.eventCount("gold") <= 1_000 + 200, "pruned down to about the configured size: " + ledger.eventCount("gold"));
        assertEquals("BANK_PAY", ledger.events("gold", 1, 0).get(0).type(), "the newest survive");
    }

    // ── persistence of the new state ───────────────────────────────────────

    @Test
    void termsSharesAndTheLedgerSurviveARestart() throws Exception {
        threeCurrencies();
        ledger.setFee(alice, "gold", 250);
        ledger.setTax(alice, "gold", 400);
        MarketPool pool = ledger.openPool(alice, "gold", "silver", 20_000, 60_000).pool();
        ledger.addLiquidity(bob, "gold", 10_000, "silver");
        ledger.exchange(carol, "silver", "gold", 5_000);
        long aliceShares = ledger.sharesOf(pool, alice);
        long bobShares = ledger.sharesOf(pool, bob);
        long total = pool.totalShares();
        int events = ledger.eventCount("gold");
        storage.close(); // drains queued writes

        try (Storage reopened = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger())) {
            reopened.initialize();
            Ledger fresh = new Ledger(reopened, LedgerTest::settings);
            fresh.load();
            Currency gold = fresh.currency("gold").orElseThrow();
            assertEquals(250, gold.feeBps());
            assertEquals(400, gold.taxBps());
            MarketPool again = fresh.pool("gold", "silver").orElseThrow();
            assertEquals(total, again.totalShares());
            assertEquals(aliceShares, fresh.sharesOf(again, alice));
            assertEquals(bobShares, fresh.sharesOf(again, bob));
            assertEquals(events, fresh.eventCount("gold"));
            for (String id : new String[]{"gold", "silver", "copper"}) {
                Currency c = fresh.currency(id).orElseThrow();
                assertEquals(c.supply(), fresh.inWallets(id) + c.bank() + fresh.inPools(id), id);
            }
        }
    }

    @Test
    void poolsSavedBeforeSharesExistedBelongToTheirOpener() throws Exception {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        storage.close();
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file); var statement = connection.createStatement()) {
            statement.execute("UPDATE pools SET total_shares = 0");
            statement.execute("DELETE FROM pool_shares");
        }
        try (Storage reopened = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger())) {
            reopened.initialize();
            Ledger fresh = new Ledger(reopened, LedgerTest::settings);
            fresh.load();
            MarketPool pool = fresh.pool("gold", "silver").orElseThrow();
            assertTrue(pool.totalShares() > 0);
            assertEquals(pool.totalShares(), fresh.sharesOf(pool, alice));
        }
    }

    // ── for other plugins that hold money in trust ─────────────────────────

    @Test
    void escrowTakesTheAmountIntoTheAccountAndTheFeeIntoTheBankInOneStep() {
        Currency gold = found(alice, "Gold", "GLD");
        give("gold", bob, 100_000);
        UUID escrow = Ledger.escrowAccount("bounties");
        ledger.registerSystemAccount(escrow, "bounties");
        long bank = gold.bank();
        assertEquals(Ledger.TransferResult.OK, ledger.escrow(bob, escrow, "gold", 5_000, 350, "bounty fee"));
        assertEquals(100_000 - 5_350, ledger.balance(bob, "gold"));
        assertEquals(5_000, ledger.balance(escrow, "gold"));
        assertEquals(bank + 350, gold.bank(), "the fee grows the issuer's bank");
        assertConserved("gold");
        assertEquals(1, ledger.holders("gold") - 1, "only alice (the issuer) and bob hold gold; the escrow account doesn't count");
    }

    @Test
    void escrowIsAllOrNothing() {
        found(alice, "Gold", "GLD");
        give("gold", bob, 5_000);
        UUID escrow = Ledger.escrowAccount("bounties");
        assertEquals(Ledger.TransferResult.INSUFFICIENT, ledger.escrow(bob, escrow, "gold", 5_000, 1, "fee"), "needs amount + fee");
        assertEquals(5_000, ledger.balance(bob, "gold"));
        assertEquals(0, ledger.balance(escrow, "gold"));
        assertEquals(Ledger.TransferResult.INVALID, ledger.escrow(bob, escrow, "gold", 0, 0, "fee"));
        assertEquals(Ledger.TransferResult.UNKNOWN_CURRENCY, ledger.escrow(bob, escrow, "nope", 1, 0, "fee"));
        assertConserved("gold");
    }

    @Test
    void escrowedMoneyCanBePaidOutOrRefundedAndAPenaltyGoesToTheBank() {
        Currency gold = found(alice, "Gold", "GLD");
        give("gold", bob, 100_000);
        UUID escrow = Ledger.escrowAccount("bounties");
        ledger.escrow(bob, escrow, "gold", 10_000, 0, "fee");
        assertEquals(Ledger.TransferResult.OK, ledger.transfer(escrow, carol, "gold", 6_000), "a payout");
        assertEquals(Ledger.TransferResult.OK, ledger.transfer(escrow, bob, "gold", 3_000), "a refund");
        long bank = gold.bank();
        assertEquals(Ledger.BankResult.OK, ledger.payIntoBank("cancel penalty", escrow, "gold", 1_000));
        assertEquals(bank + 1_000, gold.bank());
        assertEquals(0, ledger.balance(escrow, "gold"));
        assertEquals(Ledger.BankResult.INSUFFICIENT, ledger.payIntoBank("again", escrow, "gold", 1));
        assertConserved("gold");
    }

    @Test
    void feesAndSystemAccountsAreLabelledInThePublicLedger() {
        found(alice, "Gold", "GLD");
        give("gold", bob, 100_000);
        UUID escrow = Ledger.escrowAccount("bounties");
        ledger.registerSystemAccount(escrow, "bounties");
        ledger.escrow(bob, escrow, "gold", 50_000, 3_500, "bounty fee");
        ledger.transfer(escrow, carol, "gold", 50_000); // a big payout from the escrow account
        List<LedgerEvent> events = ledger.events("gold", 10, 0);
        LedgerEvent payout = events.stream().filter(e -> e.type().equals("BIG_PAY")).findFirst().orElseThrow();
        assertEquals("system:bounties", payout.actor());
        LedgerEvent fee = events.stream().filter(e -> e.type().equals("FEE")).findFirst().orElseThrow();
        assertEquals(bob.toString(), fee.actor());
        assertEquals(3_500, fee.amount());
        assertEquals("bounty fee", fee.note());
    }
    // ── removing a currency ────────────────────────────────────────────────

    @Test
    void removingACurrencyDestroysItsUnitsButNeverAnotherCurrenciesUnits() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        ledger.openPool(bob, "silver", "copper", 30_000, 90_000);
        ledger.addLiquidity(carol, "gold", 10_000, "silver"); // a second provider in gold/silver
        long silverSupply = ledger.currency("silver").orElseThrow().supply();
        long copperSupply = ledger.currency("copper").orElseThrow().supply();
        long silverInGoldPool = ledger.pool("gold", "silver").orElseThrow().reserve("silver");
        long aliceSilver = ledger.balance(alice, "silver"), carolSilver = ledger.balance(carol, "silver");
        long silverBank = ledger.currency("silver").orElseThrow().bank();

        Ledger.Removal removal = ledger.delete("staff", "gold").orElseThrow();

        assertEquals("gold", removal.id());
        assertEquals(1, removal.pools());
        assertTrue(ledger.currency("gold").isEmpty());
        assertTrue(ledger.resolve("gld").isEmpty());
        assertEquals(0, ledger.balance(alice, "gold"));
        assertTrue(ledger.pool("gold", "silver").isEmpty(), "the pool with gold is gone");
        assertTrue(ledger.pool("silver", "copper").isPresent(), "unrelated pools stay");
        // the silver side of the dissolved pool went back to its providers (and nothing was lost to rounding)
        long returned = (ledger.balance(alice, "silver") - aliceSilver) + (ledger.balance(carol, "silver") - carolSilver)
                + (ledger.currency("silver").orElseThrow().bank() - silverBank);
        assertEquals(silverInGoldPool, returned);
        assertTrue(ledger.balance(carol, "silver") > carolSilver, "the second provider was paid too");
        assertEquals(silverSupply, ledger.currency("silver").orElseThrow().supply());
        assertEquals(copperSupply, ledger.currency("copper").orElseThrow().supply());
        assertConserved("silver");
        assertConserved("copper");
        assertEquals(0, ledger.eventCount("gold"), "its public ledger goes with it");
        assertFalse(ledger.balances(alice).containsKey("gold"));
    }

    @Test
    void removingAnUnknownCurrencyDoesNothing() {
        found(alice, "Gold", "gld");
        assertTrue(ledger.delete("staff", "nope").isEmpty());
        assertTrue(ledger.removalPreview("nope").isEmpty());
        assertTrue(ledger.currency("gold").isPresent());
    }

    @Test
    void thePreviewReportsWhatWouldBeDestroyedAndChangesNothing() {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        Ledger.Removal preview = ledger.removalPreview("gold").orElseThrow();
        assertEquals(SUPPLY, preview.supply());
        assertEquals(1, preview.pools());
        assertTrue(preview.holders() >= 3);
        assertEquals(preview.inWallets(), ledger.inWallets("gold"));
        assertTrue(ledger.currency("gold").isPresent());
        assertEquals(1, ledger.pools().size());
    }

    @Test
    void aRemovedCurrencyStaysRemovedAfterARestartAndItsNameCanBeUsedAgain() throws Exception {
        threeCurrencies();
        ledger.openPool(alice, "gold", "silver", 20_000, 60_000);
        ledger.delete("staff", "gold");
        long aliceSilver = ledger.balance(alice, "silver");
        storage.close();

        try (Storage reopened = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger())) {
            reopened.initialize();
            Ledger fresh = new Ledger(reopened, LedgerTest::settings);
            fresh.load();
            assertTrue(fresh.currency("gold").isEmpty());
            assertEquals(2, fresh.currencies().size());
            assertEquals(0, fresh.pools().size());
            assertEquals(aliceSilver, fresh.balance(alice, "silver"));
            assertEquals(0, fresh.balance(alice, "gold"), "no old balance comes back");
            Currency again = fresh.create(carol, "Gold", "GLD", SUPPLY).currency();
            assertEquals(SUPPLY, again.supply());
            assertEquals(0, fresh.inWallets("gold") - (SUPPLY - again.bank()), "the new Gold starts clean");
            reopened.flush();
        }
    }

    @Test
    void specialSymbolsAreStoredAndFoundByTheirSign() {
        Ledger.Created euro = ledger.create(alice, "Euro", "€", SUPPLY);
        assertEquals(Ledger.CreateResult.OK, euro.result());
        assertEquals("€", euro.currency().symbol());
        assertEquals(java.util.Optional.of("euro"), ledger.resolve("€"));
        assertEquals(Ledger.CreateResult.SYMBOL_TAKEN, ledger.create(bob, "Eur2", "€", SUPPLY).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(bob, "Dollar", "＄", SUPPLY).result(), "full-width is stored as a plain $");
        assertEquals(java.util.Optional.of("dollar"), ledger.resolve("$"));
        assertEquals(Ledger.CreateResult.BAD_SYMBOL, ledger.create(bob, "Spaced", "A B", SUPPLY).result());
        assertEquals(Ledger.CreateResult.BAD_SYMBOL, ledger.create(bob, "Lookalike", "АВС", SUPPLY).result());
    }

    // ── safety limits ──────────────────────────────────────────────────────

    @Test
    void theBankOnlyPaysOutAsFastAsItsAllowanceBuildsUp() {
        safety = new Settings.Safety(2.0, 3.0, 0, 0, 0); // 2% of the supply a day, saved up to 3 days: 6% to start with
        found(alice, "Gold", "gld"); // supply 10,000.00
        assertEquals(20_000, ledger.payoutPerDay("gold"));
        assertEquals(60_000, ledger.payoutAvailable("gold"));
        assertEquals(Ledger.BankResult.VESTING, ledger.bankPay(alice, "gold", bob, 60_001));
        assertEquals(Ledger.BankResult.OK, ledger.bankPay(alice, "gold", bob, 50_000));
        assertEquals(10_000, ledger.payoutAvailable("gold"), 5);
        assertEquals(Ledger.BankResult.VESTING, ledger.bankPay(alice, "gold", bob, 20_000));
        assertEquals(Ledger.BankResult.OK, ledger.bankPay(alice, "gold", bob, 10_000));
        assertConserved("gold");
    }

    @Test
    void staffAreNotHeldToTheBanksPayoutLimit() {
        safety = new Settings.Safety(1.0, 1.0, 0, 0, 0);
        found(alice, "Gold", "gld");
        assertEquals(Ledger.BankResult.OK, ledger.staffGive("test", "gold", bob, 500_000));
    }

    @Test
    void theLimitCountsWhatTheIssuerPutsIntoAPoolFromTheBank() {
        safety = new Settings.Safety(1.0, 1.0, 0, 0, 0); // 100.00 GLD
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 500_000);
        assertEquals(Ledger.PoolResult.VESTING, ledger.openPool(alice, "gold", "silver", 110_001, 60_000).result());
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 110_000, 60_000).result(),
                "the issuer's own wallet share (1,000.00) plus up to 100.00 from the bank");
        assertEquals(0, ledger.payoutAvailable("gold"), 5);
    }

    @Test
    void anIssuersStakeInAPoolOfTheirCurrencyIsLockedButAnotherPlayersIsNot() {
        safety = new Settings.Safety(0, 3, 7, 0, 0);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("gold", bob, 200_000);
        give("silver", alice, 30_000);
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 200_000, 20_000).result());
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        assertTrue(ledger.lockedUntil(pool, alice) > System.currentTimeMillis() + 6 * 86_400_000L, "the opener is also gold's issuer");
        assertEquals(Ledger.LiquidityResult.LOCKED, ledger.removeLiquidity(alice, "gold", "silver", 100).result());
        assertEquals(Ledger.LiquidityResult.OK, ledger.addLiquidity(bob, "gold", 10_000, "silver").result(), "bob issued silver, so his stake is locked too");
        assertEquals(Ledger.LiquidityResult.LOCKED, ledger.removeLiquidity(bob, "gold", "silver", 100).result());
        UUID carol = UUID.randomUUID();
        give("gold", carol, 20_000);
        give("silver", carol, 5_000);
        assertEquals(Ledger.LiquidityResult.OK, ledger.addLiquidity(carol, "gold", 10_000, "silver").result());
        assertEquals(0, ledger.lockedUntil(pool, carol));
        assertEquals(Ledger.LiquidityResult.OK, ledger.removeLiquidity(carol, "gold", "silver", 100).result(), "an ordinary provider can leave at once");
    }

    @Test
    void aLockSurvivesARestart() {
        safety = new Settings.Safety(0, 3, 7, 0, 0);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 30_000);
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 200_000, 20_000).result());
        storage.flush();
        Ledger again = new Ledger(storage, LedgerTest::settings);
        again.load();
        assertEquals(Ledger.LiquidityResult.LOCKED, again.removeLiquidity(alice, "gold", "silver", 100).result());
    }

    @Test
    void aTradeThatMovesThePriceTooMuchIsRefusedAndNothingMoves() {
        safety = new Settings.Safety(0, 3, 0, 20.0, 0);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 70_000);
        assertEquals(Ledger.PoolResult.OK, ledger.openPool(alice, "gold", "silver", 200_000, 60_000).result());
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        long reserveBefore = pool.reserve("silver");
        assertEquals(Ledger.SwapResult.TOO_BIG, ledger.quote("silver", "gold", 40_000).result());
        assertEquals(Ledger.SwapResult.TOO_BIG, ledger.exchange(bob, "silver", "gold", 40_000).result());
        assertEquals(reserveBefore, pool.reserve("silver"));
        long max = ledger.maxTrade("silver", "gold");
        assertTrue(max > 0 && max < 40_000, "max " + max);
        assertEquals(Ledger.SwapResult.OK, ledger.quote("silver", "gold", max).result());
        assertEquals(Ledger.SwapResult.TOO_BIG, ledger.quote("silver", "gold", max + 1).result(), "max is exactly the edge");
        assertEquals(Ledger.SwapResult.OK, ledger.exchange(bob, "silver", "gold", max).result());
    }

    @Test
    void theImpactLimitCanBeSwitchedOff() {
        safety = new Settings.Safety(0, 3, 0, 0, 0);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 70_000);
        ledger.openPool(alice, "gold", "silver", 200_000, 60_000);
        assertEquals(Ledger.SwapResult.OK, ledger.exchange(bob, "silver", "gold", 40_000).result());
    }

    @Test
    void anIssuerWhoHoldsMostOfTheSupplyIsFlaggedToEveryoneElse() {
        safety = new Settings.Safety(0, 3, 0, 0, 50);
        found(alice, "Gold", "gld"); // bank 90% + wallet 10%
        assertEquals(100.0, ledger.issuerControlPercent("gold"), 0.001);
        assertTrue(ledger.riskyFor(bob, "gold"));
        assertFalse(ledger.riskyFor(alice, "gold"), "not for the issuer");
        give("gold", bob, 600_000); // 60% of the supply is now out
        assertEquals(40.0, ledger.issuerControlPercent("gold"), 0.001);
        assertFalse(ledger.riskyFor(bob, "gold"));
    }

    // ── upkeep and unused currencies ───────────────────────────────────────

    private static final long MONTH = 30L * 86_400_000L;

    @Test
    void upkeepBurnsAShareOfWhatTheIssuerHoldsInProportionToTheTimeAndShrinksTheSupply() {
        found(alice, "Gold", "gld"); // bank 9,000.00 + wallet 1,000.00 = 10,000.00 of 10,000.00
        long start = System.currentTimeMillis();
        assertEquals(0, ledger.upkeep("gold", start, 1.0), "the first call only starts the clock");
        long burned = ledger.upkeep("gold", start + MONTH, 1.0); // one month at 1% of 1,000,000 minor units
        assertEquals(10_000, burned);
        Currency gold = ledger.currency("gold").orElseThrow();
        assertEquals(990_000, gold.supply());
        assertEquals(890_000, gold.bank(), "taken from the bank first");
        assertEquals(100_000, ledger.balance(alice, "gold"));
        assertConserved("gold");
        assertEquals(4_950.0, (double) ledger.upkeep("gold", start + MONTH + MONTH / 2, 1.0), 100.0, "half a month later, half as much (of what is left)");
    }

    @Test
    void upkeepReachesTheIssuersWalletWhenTheBankIsEmpty() {
        found(alice, "Gold", "gld");
        give("gold", bob, 900_000); // the whole bank paid out
        assertEquals(0, ledger.currency("gold").orElseThrow().bank());
        long start = System.currentTimeMillis();
        ledger.upkeep("gold", start, 10.0);
        assertEquals(10_000, ledger.upkeep("gold", start + MONTH, 10.0)); // 10% of the 100,000 the issuer still has
        assertEquals(90_000, ledger.balance(alice, "gold"));
        assertConserved("gold");
    }

    @Test
    void aCurrencyOnlyItsIssuerHoldsAndNoMarketTradesIsUnused() {
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        assertTrue(ledger.isUnused("gold"));
        assertEquals(0, ledger.holdersExcept("gold", alice));
        give("gold", bob, 10_000);
        assertFalse(ledger.isUnused("gold"));
        assertEquals(1, ledger.holdersExcept("gold", alice));
    }

    // ── currency details and the circuit breaker ───────────────────────────

    @Test
    void anIssuerCanSetAnIconAndADescriptionOthersCannotAndTheyPersist() {
        found(alice, "Gold", "gld");
        assertEquals(Ledger.SettingResult.OK, ledger.setIcon(alice, "gold", "GOLD_INGOT"));
        assertEquals(Ledger.SettingResult.NOT_ISSUER, ledger.setIcon(bob, "gold", "DIAMOND"));
        assertEquals(Ledger.SettingResult.OK, ledger.setDescription(alice, "gold", "  The \u00a7city\u0007 coin "));
        assertEquals("The city coin", ledger.currency("gold").orElseThrow().description(), "control and formatting characters are dropped");
        assertEquals(Ledger.SettingResult.NOT_ISSUER, ledger.setDescription(bob, "gold", "mine"));
        assertEquals(Ledger.SettingResult.OUT_OF_RANGE, ledger.setDescription(alice, "gold", "x".repeat(Ledger.MAX_DESCRIPTION + 1)));
        assertEquals(Ledger.SettingResult.UNKNOWN_CURRENCY, ledger.setDescription(alice, "nope", "x"));
        storage.flush();
        Ledger again = new Ledger(storage, LedgerTest::settings);
        again.load();
        assertEquals("GOLD_INGOT", again.currency("gold").orElseThrow().icon());
        assertEquals("The city coin", again.currency("gold").orElseThrow().description());
        assertEquals(Ledger.SettingResult.OK, ledger.setDescription(alice, "gold", ""));
        assertEquals("", ledger.currency("gold").orElseThrow().description(), "an empty text clears it");
        assertTrue(ledger.events("gold", 10, 0).stream().anyMatch(e -> e.type().equals("SETTING") && e.note().contains("icon")));
    }

    @Test
    void aPoolWhosePriceMovesTooFastIsPausedAndResumesLater() {
        safety = new Settings.Safety(0, 3, 0, 20.0, 0, 60, 50.0, 15);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 70_000);
        ledger.openPool(alice, "gold", "silver", 200_000, 60_000);
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        long[] now = {1_000_000L};
        ledger.clock = () -> now[0];
        int trades = 0;
        while (ledger.haltedUntil(pool) == 0 && trades < 20) {
            long amount = ledger.maxTrade("silver", "gold");
            assertEquals(Ledger.SwapResult.OK, ledger.exchange(bob, "silver", "gold", amount).result(), "trade " + trades);
            trades++;
            now[0] += 60_000; // a minute apart
        }
        assertTrue(trades >= 2 && trades < 20, "paused after " + trades + " trades of ~20% each");
        assertTrue(ledger.haltedUntil(pool) > now[0]);
        assertEquals(Ledger.SwapResult.HALTED, ledger.quote("silver", "gold", 1_000).result());
        assertEquals(Ledger.SwapResult.HALTED, ledger.exchange(bob, "gold", "silver", 1_000).result(), "both directions");
        assertTrue(ledger.haltLeft("silver", "gold") > 0);
        assertTrue(ledger.events("gold", 10, 0).stream().anyMatch(e -> e.type().equals("CIRCUIT_BREAKER")));
        now[0] += 16 * 60_000L;
        assertEquals(0, ledger.haltedUntil(pool));
        assertEquals(Ledger.SwapResult.OK, ledger.exchange(bob, "gold", "silver", 1_000).result(), "trading resumes");
        assertConserved("gold");
        assertConserved("silver");
    }

    @Test
    void liquidityCanStillBeAddedAndRemovedWhileAPoolIsPaused() {
        safety = new Settings.Safety(0, 3, 0, 20.0, 0, 60, 30.0, 15);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 70_000);
        ledger.openPool(alice, "gold", "silver", 200_000, 60_000);
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        while (ledger.haltedUntil(pool) == 0) {
            assertEquals(Ledger.SwapResult.OK, ledger.exchange(bob, "silver", "gold", ledger.maxTrade("silver", "gold")).result());
        }
        assertEquals(Ledger.LiquidityResult.OK, ledger.removeLiquidity(alice, "gold", "silver", 10).result());
    }

    @Test
    void theBreakerIsOffWhenItsPercentageIsZero() {
        safety = new Settings.Safety(0, 3, 0, 20.0, 0, 60, 0, 15);
        found(alice, "Gold", "gld");
        found(bob, "Silver", "slv");
        give("silver", alice, 70_000);
        ledger.openPool(alice, "gold", "silver", 200_000, 60_000);
        MarketPool pool = ledger.pool("gold", "silver").orElseThrow();
        for (int i = 0; i < 6; i++) {
            ledger.exchange(bob, "silver", "gold", ledger.maxTrade("silver", "gold"));
        }
        assertEquals(0, ledger.haltedUntil(pool));
    }

    // ── cash privacy and bond interest ─────────────────────────────────────

    @Test
    void aQuietTransferMovesMoneyButLeavesNoLineInThePublicLedger() {
        found(alice, "Gold", "gld");
        give("gold", bob, 500_000); // half the supply: a big move
        int before = ledger.eventCount("gold");
        assertEquals(Ledger.TransferResult.OK, ledger.transferQuiet(bob, alice, "gold", 400_000));
        assertEquals(before, ledger.eventCount("gold"));
        assertEquals(Ledger.TransferResult.OK, ledger.transfer(alice, bob, "gold", 400_000));
        assertEquals(before + 1, ledger.eventCount("gold"), "an ordinary payment of that size is recorded");
        assertConserved("gold");
    }

    @Test
    void bondInterestComesOutOfTheBankAndCanGoBack() {
        found(alice, "Gold", "gld");
        UUID vault = UUID.randomUUID();
        long bank = ledger.currency("gold").orElseThrow().bank();
        assertEquals(Ledger.BankResult.OK, ledger.bankReserve(vault, "gold", 3_000));
        assertEquals(bank - 3_000, ledger.currency("gold").orElseThrow().bank());
        assertEquals(3_000, ledger.balance(vault, "gold"));
        assertEquals(Ledger.BankResult.INSUFFICIENT, ledger.bankReserve(vault, "gold", bank));
        assertTrue(ledger.bankReturn(vault, "gold", 3_000));
        assertEquals(bank, ledger.currency("gold").orElseThrow().bank());
        assertFalse(ledger.bankReturn(vault, "gold", 1), "nothing left to return");
        assertConserved("gold");
    }

    @Test
    void theIssuerSetsTheBondRateUpToTheCap() {
        found(alice, "Gold", "gld");
        assertEquals(Ledger.SettingResult.OK, ledger.setBond(alice, "gold", 300));
        assertEquals(300, ledger.currency("gold").orElseThrow().bondBps());
        assertEquals(Ledger.SettingResult.NOT_ISSUER, ledger.setBond(bob, "gold", 100));
        assertEquals(Ledger.SettingResult.OUT_OF_RANGE, ledger.setBond(alice, "gold", 501), "the default cap is 5%");
        assertEquals(Ledger.SettingResult.OK, ledger.setBond(alice, "gold", 0));
    }
}
