package io.github.itskorvael.geoeconomy.loan;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoanServiceTest {

    private static final long SUPPLY = 1_000_000;
    private static final long DAY = 24L * 3_600_000L;

    private Path file;
    private Storage storage;
    private Ledger ledger;
    private LoanService loans;
    private final UUID lender = UUID.nameUUIDFromBytes("lender".getBytes());
    private final UUID borrower = UUID.nameUUIDFromBytes("borrower".getBytes());
    private final UUID other = UUID.nameUUIDFromBytes("other".getBytes());

    private static Settings settings() {
        return new Settings(new Settings.Currencies(100, 1_000_000_000L, 10, 3, new Settings.Symbols(true, 5, false)),
                new Settings.Exchange(100, 500, 50, 1_000), new Settings.Pay(1), new Settings.History(10),
                new Settings.Menu(List.of(10, 25, 50)), new Settings.Vault(""), new Settings.Display(""),
                new Settings.Shops(true, 30, 1_000), new Settings.PublicLedger(1.0, 1000),
                new Settings.Loans(true, 100, 10_000, 90, 3, true, 60), new Settings.Safety(0, 3, 0, 0, 0), new Settings.Founding("DIAMOND", 0, 5, true, 7, java.util.Map.of(), 0), new Settings.Upkeep(0, 0, 0));
    }

    @BeforeEach
    void open(@TempDir Path dir) throws Exception {
        file = dir.resolve("eco.db");
        storage = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger());
        storage.initialize();
        ledger = new Ledger(storage, LoanServiceTest::settings);
        ledger.load();
        loans = new LoanService(storage, ledger, LoanServiceTest::settings, Logger.getAnonymousLogger());
        loans.load();
        assertEquals(Ledger.CreateResult.OK, ledger.create(lender, "Gold", "GLD", SUPPLY).result());
        assertEquals(Ledger.CreateResult.OK, ledger.create(borrower, "Silver", "SLV", SUPPLY).result());
        ledger.staffGive("t", "gold", lender, 300_000);
        ledger.staffGive("t", "gold", borrower, 10_000);
        ledger.staffGive("t", "silver", borrower, 50_000);
    }

    @AfterEach
    void close() {
        storage.close();
    }

    private void assertConserved() {
        for (String id : new String[]{"gold", "silver"}) {
            var c = ledger.currency(id).orElseThrow();
            assertEquals(c.supply(), ledger.inWallets(id) + c.bank() + ledger.inPools(id), "units of " + id);
            assertEquals(loans.escrowedIn(id), ledger.balance(loans.escrowAccount(), id), "escrow of " + id);
        }
    }

    private Loan offerGold(long amount, int bps, int days) {
        LoanService.Outcome out = loans.offer(lender, "gold", amount, bps, days, "", 0, null);
        assertTrue(out.ok(), "" + out.result());
        return out.loan();
    }

    @Test
    void interestIsAFlatPercentageOfTheAmountRoundedToTheNearestUnit() {
        assertEquals(1_000, Loan.interest(10_000, 1_000));  // 10% of 100.00
        assertEquals(0, Loan.interest(4, 1_000));            // 0.4 of a unit rounds down
        assertEquals(1, Loan.interest(5, 1_000));            // 0.5 rounds up
        assertEquals(10_000, Loan.interest(10_000, 10_000)); // 100%
    }

    @Test
    void anOfferTakesThePrincipalFromTheLenderIntoEscrow() {
        long before = ledger.balance(lender, "gold");
        Loan loan = offerGold(20_000, 1_000, 14);
        assertEquals(Loan.Status.OFFER, loan.status());
        assertEquals(before - 20_000, ledger.balance(lender, "gold"));
        assertEquals(20_000, ledger.balance(loans.escrowAccount(), "gold"));
        assertEquals(22_000, loan.total());
        assertConserved();
    }

    @Test
    void theLenderCanTakeAnUnacceptedOfferBack() {
        long before = ledger.balance(lender, "gold");
        Loan loan = offerGold(20_000, 500, 7);
        assertEquals(LoanService.Result.NOT_YOURS, loans.cancelOffer(borrower, loan.id()).result());
        assertTrue(loans.cancelOffer(lender, loan.id()).ok());
        assertEquals(before, ledger.balance(lender, "gold"));
        assertTrue(loans.byId(loan.id()).isEmpty());
        assertEquals(LoanService.Result.NOT_FOUND, loans.cancelOffer(lender, loan.id()).result());
        assertConserved();
    }

    @Test
    void offerTermsAreValidated() {
        assertEquals(LoanService.Result.BAD_AMOUNT, loans.offer(lender, "gold", 99, 0, 7, "", 0, null).result());
        assertEquals(LoanService.Result.BAD_INTEREST, loans.offer(lender, "gold", 1_000, 10_001, 7, "", 0, null).result());
        assertEquals(LoanService.Result.BAD_INTEREST, loans.offer(lender, "gold", 1_000, -1, 7, "", 0, null).result());
        assertEquals(LoanService.Result.BAD_DAYS, loans.offer(lender, "gold", 1_000, 0, 0, "", 0, null).result());
        assertEquals(LoanService.Result.BAD_DAYS, loans.offer(lender, "gold", 1_000, 0, 91, "", 0, null).result());
        assertEquals(LoanService.Result.UNKNOWN_CURRENCY, loans.offer(lender, "nope", 1_000, 0, 7, "", 0, null).result());
        assertEquals(LoanService.Result.UNKNOWN_COLLATERAL, loans.offer(lender, "gold", 1_000, 0, 7, "nope", 500, null).result());
        assertEquals(LoanService.Result.SELF, loans.offer(lender, "gold", 1_000, 0, 7, "", 0, lender).result());
        assertEquals(LoanService.Result.INSUFFICIENT, loans.offer(lender, "gold", 999_999, 0, 7, "", 0, null).result());
        assertEquals(0, loans.escrowedIn("gold"));
        assertConserved();
    }

    @Test
    void thereIsALimitOnOpenOffersAndLoans() {
        for (int i = 0; i < 3; i++) {
            offerGold(1_000, 0, 7);
        }
        assertEquals(LoanService.Result.TOO_MANY, loans.offer(lender, "gold", 1_000, 0, 7, "", 0, null).result());
    }

    @Test
    void acceptingGivesTheBorrowerTheMoneyAndStartsTheClock() {
        Loan loan = offerGold(20_000, 1_000, 14);
        long before = ledger.balance(borrower, "gold");
        long now = System.currentTimeMillis();
        LoanService.Outcome out = loans.accept(borrower, loan.id());
        assertTrue(out.ok());
        assertEquals(before + 20_000, ledger.balance(borrower, "gold"));
        assertEquals(0, ledger.balance(loans.escrowAccount(), "gold"));
        assertEquals(Loan.Status.ACTIVE, loan.status());
        assertEquals(borrower, loan.borrower());
        assertEquals(22_000, loan.owed());
        assertTrue(loan.dueAt() >= now + 14 * DAY && loan.dueAt() < now + 14 * DAY + 60_000);
        assertEquals(LoanService.Result.NOT_OPEN, loans.accept(other, loan.id()).result(), "only once");
        assertConserved();
    }

    @Test
    void youCannotAcceptYourOwnOfferOrOneMadeForSomeoneElse() {
        Loan open = offerGold(1_000, 0, 7);
        assertEquals(LoanService.Result.SELF, loans.accept(lender, open.id()).result());
        Loan private_ = loans.offer(lender, "gold", 1_000, 0, 7, "", 0, other).loan();
        assertEquals(LoanService.Result.NOT_FOR_YOU, loans.accept(borrower, private_.id()).result());
        assertTrue(loans.offersFor(borrower).stream().noneMatch(l -> l.id() == private_.id()), "not listed for others");
        assertTrue(loans.offersFor(other).stream().anyMatch(l -> l.id() == private_.id()));
        assertTrue(loans.accept(other, private_.id()).ok());
    }

    @Test
    void repayingInPartsMovesMoneyToTheLenderAndClosesTheLoanAtZero() {
        Loan loan = offerGold(20_000, 1_000, 14);
        loans.accept(borrower, loan.id());
        long lenderBefore = ledger.balance(lender, "gold");
        assertEquals(LoanService.Result.NOT_YOURS, loans.repay(other, loan.id(), 100).result());

        LoanService.Outcome part = loans.repay(borrower, loan.id(), 10_000);
        assertEquals(10_000, part.amount());
        assertEquals(12_000, loan.owed());
        assertEquals(lenderBefore + 10_000, ledger.balance(lender, "gold"));

        ledger.staffGive("t", "gold", borrower, 5_000); // to be able to afford the rest
        LoanService.Outcome rest = loans.repay(borrower, loan.id(), 999_999); // more than owed: only what is owed is taken
        assertEquals(12_000, rest.amount());
        assertEquals(Loan.Status.REPAID, loan.status());
        assertTrue(loans.byId(loan.id()).isEmpty());
        assertEquals(lenderBefore + 22_000, ledger.balance(lender, "gold"));
        assertEquals(LoanService.Result.NOT_FOUND, loans.repay(borrower, loan.id(), 1).result());
        assertConserved();
    }

    @Test
    void repayingIsCappedAtWhatTheBorrowerHolds() {
        Loan loan = offerGold(20_000, 0, 14);
        loans.accept(borrower, loan.id());
        long held = ledger.balance(borrower, "gold");
        LoanService.Outcome out = loans.repay(borrower, loan.id(), Long.MAX_VALUE);
        assertEquals(Math.min(held, 20_000), out.amount());
        assertConserved();
    }

    @Test
    void collateralIsLockedOnAcceptAndReturnedOnRepayment() {
        Loan loan = loans.offer(lender, "gold", 20_000, 1_000, 14, "silver", 30_000, null).loan();
        long silverBefore = ledger.balance(borrower, "silver");
        assertTrue(loans.accept(borrower, loan.id()).ok());
        assertEquals(silverBefore - 30_000, ledger.balance(borrower, "silver"));
        assertEquals(30_000, ledger.balance(loans.escrowAccount(), "silver"));
        assertTrue(loan.collateralHeld());
        assertConserved();

        ledger.staffGive("t", "gold", borrower, 20_000);
        assertTrue(loans.repay(borrower, loan.id(), Long.MAX_VALUE).ok());
        assertEquals(Loan.Status.REPAID, loan.status());
        assertEquals(silverBefore, ledger.balance(borrower, "silver"), "collateral came back");
        assertEquals(0, ledger.balance(loans.escrowAccount(), "silver"));
        assertConserved();
    }

    @Test
    void youNeedTheCollateralToTakeTheLoan() {
        Loan loan = loans.offer(lender, "gold", 20_000, 0, 14, "silver", 160_000, null).loan(); // borrower has 150,000 silver
        assertEquals(LoanService.Result.NO_COLLATERAL_FUNDS, loans.accept(borrower, loan.id()).result());
        assertEquals(Loan.Status.OFFER, loan.status());
        assertEquals(20_000, ledger.balance(loans.escrowAccount(), "gold"), "nothing moved");
        assertConserved();
    }

    @Test
    void whenDueTheDebtIsCollectedFromTheBorrowersWallet() {
        Loan loan = offerGold(5_000, 1_000, 3);
        loans.accept(borrower, loan.id()); // borrower now has 15,000 gold; owes 5,500
        long lenderBefore = ledger.balance(lender, "gold");
        assertTrue(loans.processDue(System.currentTimeMillis() + DAY).isEmpty(), "not due yet");

        List<LoanService.Due> events = loans.processDue(System.currentTimeMillis() + 4 * DAY);
        assertEquals(1, events.size());
        assertEquals(LoanService.Event.COLLECTED, events.get(0).event());
        assertEquals(5_500, events.get(0).collected());
        assertEquals(Loan.Status.REPAID, loan.status());
        assertEquals(lenderBefore + 5_500, ledger.balance(lender, "gold"));
        assertTrue(loans.processDue(System.currentTimeMillis() + 9 * DAY).isEmpty(), "settled once");
        assertConserved();
    }

    @Test
    void aDefaultWithCollateralGivesTheLenderTheCollateralAndClearsTheDebt() {
        Loan loan = loans.offer(lender, "gold", 5_000, 1_000, 3, "silver", 30_000, null).loan();
        loans.accept(borrower, loan.id());
        // the borrower spends the loan away
        ledger.transfer(borrower, other, "gold", ledger.balance(borrower, "gold"));
        long lenderSilver = ledger.balance(lender, "silver");

        var events = loans.processDue(System.currentTimeMillis() + 4 * DAY);
        assertEquals(LoanService.Event.DEFAULT_SEIZED, events.get(0).event());
        assertEquals(Loan.Status.DEFAULTED, loan.status());
        assertEquals(0, loan.owed());
        assertEquals(lenderSilver + 30_000, ledger.balance(lender, "silver"));
        assertEquals(0, ledger.balance(loans.escrowAccount(), "silver"));
        assertTrue(loans.byId(loan.id()).isEmpty(), "nothing left to settle");
        assertEquals(1, ledger.events("gold", 10, 0).stream().filter(e -> e.type().equals("LOAN_DEFAULT")).count(), "defaults are public");
        assertConserved();
    }

    @Test
    void aPartialCollectionIsKeptEvenWhenTheLoanDefaults() {
        Loan loan = offerGold(5_000, 1_000, 3); // owes 5,500
        loans.accept(borrower, loan.id());
        ledger.transfer(borrower, other, "gold", ledger.balance(borrower, "gold") - 2_000); // leaves 2,000
        long lenderBefore = ledger.balance(lender, "gold");

        var events = loans.processDue(System.currentTimeMillis() + 4 * DAY);
        assertEquals(LoanService.Event.DEFAULT_UNPAID, events.get(0).event());
        assertEquals(2_000, events.get(0).collected());
        assertEquals(lenderBefore + 2_000, ledger.balance(lender, "gold"));
        assertEquals(3_500, loan.owed(), "the rest stays on record");
        assertEquals(Loan.Status.DEFAULTED, loan.status());
        assertTrue(loans.byId(loan.id()).isPresent());
        assertConserved();
    }

    @Test
    void aDefaultedBorrowerCanStillPayItOffLater() {
        Loan loan = offerGold(5_000, 0, 3);
        loans.accept(borrower, loan.id());
        ledger.transfer(borrower, other, "gold", ledger.balance(borrower, "gold"));
        loans.processDue(System.currentTimeMillis() + 4 * DAY);
        assertEquals(5_000, loan.owed());

        ledger.transfer(other, borrower, "gold", 5_000);
        assertTrue(loans.repay(borrower, loan.id(), Long.MAX_VALUE).ok());
        assertEquals(Loan.Status.REPAID, loan.status());
        assertTrue(loans.byId(loan.id()).isEmpty());
        assertConserved();
    }

    @Test
    void forgivingWritesOffTheDebtAndReturnsTheCollateral() {
        Loan loan = loans.offer(lender, "gold", 5_000, 1_000, 30, "silver", 20_000, null).loan();
        loans.accept(borrower, loan.id());
        long silver = ledger.balance(borrower, "silver");
        assertEquals(LoanService.Result.NOT_YOURS, loans.forgive(borrower, loan.id()).result());
        LoanService.Outcome out = loans.forgive(lender, loan.id());
        assertTrue(out.ok());
        assertEquals(5_500, out.amount());
        assertEquals(Loan.Status.FORGIVEN, loan.status());
        assertEquals(silver + 20_000, ledger.balance(borrower, "silver"));
        assertTrue(loans.loansOf(borrower).isEmpty());
        assertConserved();
    }

    @Test
    void loansAreListedForBothSides() {
        Loan loan = offerGold(5_000, 0, 7);
        assertEquals(1, loans.loansOf(lender).size(), "an open offer shows for its lender");
        assertTrue(loans.loansOf(borrower).isEmpty());
        loans.accept(borrower, loan.id());
        assertEquals(1, loans.loansOf(lender).size());
        assertEquals(1, loans.loansOf(borrower).size());
    }

    @Test
    void removingTheLoanCurrencyVoidsTheLoanAndReturnsCollateralInAnotherCurrency() {
        Loan loan = loans.offer(lender, "gold", 5_000, 0, 30, "silver", 20_000, null).loan();
        loans.accept(borrower, loan.id());
        long silver = ledger.balance(borrower, "silver") + 20_000;

        ledger.delete("staff", "gold");
        assertEquals(1, loans.currencyRemoved("gold"));
        assertEquals(Loan.Status.VOID, loan.status());
        assertEquals(silver, ledger.balance(borrower, "silver"), "silver collateral went back");
        assertTrue(loans.allOpen().isEmpty());
        assertEquals(0, ledger.balance(loans.escrowAccount(), "silver"));
    }

    @Test
    void removingTheCollateralCurrencyLeavesTheLoanWithoutCollateral() {
        Loan loan = loans.offer(lender, "gold", 5_000, 0, 30, "silver", 20_000, null).loan();
        loans.accept(borrower, loan.id());
        ledger.delete("staff", "silver");
        assertEquals(1, loans.currencyRemoved("silver"));
        assertEquals(Loan.Status.ACTIVE, loan.status());
        assertFalse(loan.hasCollateral());
        assertEquals(5_000, loan.owed());
        // and a default now leaves the lender with an unpaid debt rather than collateral
        ledger.transfer(borrower, other, "gold", ledger.balance(borrower, "gold"));
        assertEquals(LoanService.Event.DEFAULT_UNPAID, loans.processDue(System.currentTimeMillis() + 31 * DAY).get(0).event());
    }

    @Test
    void loansAndOffersSurviveARestartExactly() throws Exception {
        Loan running = loans.offer(lender, "gold", 5_000, 1_000, 30, "silver", 20_000, null).loan();
        loans.accept(borrower, running.id());
        Loan offer = loans.offer(lender, "gold", 7_000, 500, 10, "", 0, other).loan();
        loans.repay(borrower, running.id(), 1_000);
        long runningOwed = running.owed(), dueAt = running.dueAt();
        storage.close();

        try (Storage reopened = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger())) {
            reopened.initialize();
            Ledger freshLedger = new Ledger(reopened, LoanServiceTest::settings);
            freshLedger.load();
            LoanService fresh = new LoanService(reopened, freshLedger, LoanServiceTest::settings, Logger.getAnonymousLogger());
            fresh.load();
            assertEquals(2, fresh.allOpen().size());
            Loan r = fresh.byId(running.id()).orElseThrow();
            assertEquals(Loan.Status.ACTIVE, r.status());
            assertEquals(borrower, r.borrower());
            assertEquals(runningOwed, r.owed());
            assertEquals(dueAt, r.dueAt());
            assertTrue(r.collateralHeld());
            assertEquals(20_000, r.collateralAmount());
            Loan o = fresh.byId(offer.id()).orElseThrow();
            assertEquals(Loan.Status.OFFER, o.status());
            assertEquals(other, o.offeredTo());
            assertEquals(freshLedger.balance(fresh.escrowAccount(), "gold"), 7_000);
            assertEquals(freshLedger.balance(fresh.escrowAccount(), "silver"), 20_000);
        }
    }
}
