package io.github.itskorvael.geoeconomy.request;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestServiceTest {

    private static final long HOUR = 3_600_000L;

    private Path file;
    private Storage storage;
    private Ledger ledger;
    private RequestService requests;
    private final UUID asker = UUID.nameUUIDFromBytes("asker".getBytes());
    private final UUID payer = UUID.nameUUIDFromBytes("payer".getBytes());
    private final UUID third = UUID.nameUUIDFromBytes("third".getBytes());

    private static Settings settings() {
        return new Settings(new Settings.Currencies(100, 1_000_000_000L, 10, 3, new Settings.Symbols(true, 5, false)),
                new Settings.Exchange(100, 500, 50, 1_000), new Settings.Pay(1), new Settings.History(10),
                new Settings.Menu(List.of(10, 25, 50)), new Settings.Vault(""), new Settings.Display(""),
                new Settings.Shops(true, 30, 1_000), new Settings.PublicLedger(1.0, 1000),
                new Settings.Loans(true, 100, 10_000, 90, 3, true, 60), new Settings.Safety(0, 3, 0, 0, 0),
                new Settings.Founding("DIAMOND", 0, 5, true, 7, java.util.Map.of(), 0), new Settings.Upkeep(0, 0, 0));
    }

    @BeforeEach
    void open(@TempDir Path dir) throws Exception {
        file = dir.resolve("eco.db");
        storage = new Storage("jdbc:sqlite:" + file, Logger.getAnonymousLogger());
        storage.initialize();
        ledger = new Ledger(storage, RequestServiceTest::settings);
        ledger.load();
        requests = new RequestService(storage, ledger, RequestServiceTest::settings);
        requests.load();
        assertEquals(Ledger.CreateResult.OK, ledger.create(asker, "Gold", "GLD", 1_000_000).result());
        ledger.staffGive("t", "gold", payer, 50_000);
    }

    @AfterEach
    void close() {
        storage.close();
    }

    private RequestService.Request ask(long amount) {
        var created = requests.create(asker, payer, "gold", amount, "for the diamonds", 0);
        assertEquals(RequestService.Result.OK, created.result());
        return created.request();
    }

    @Test
    void acceptingMovesTheMoneyAndClosesTheRequest() {
        var request = ask(20_000);
        long before = ledger.balance(asker, "gold");
        assertEquals(RequestService.Result.OK, requests.accept(payer, request.id(), 1));
        assertEquals(before + 20_000, ledger.balance(asker, "gold"));
        assertEquals(30_000, ledger.balance(payer, "gold"));
        assertEquals(RequestService.Result.NOT_FOUND, requests.accept(payer, request.id(), 2), "only once");
        assertTrue(requests.incoming(payer, 3).isEmpty());
    }

    @Test
    void onlyThePayerCanAnswerAndOnlyTheAskerCanCancel() {
        var request = ask(1_000);
        assertEquals(RequestService.Result.NOT_YOURS, requests.accept(third, request.id(), 1));
        assertEquals(RequestService.Result.NOT_YOURS, requests.decline(third, request.id()));
        assertEquals(RequestService.Result.NOT_YOURS, requests.cancel(payer, request.id()));
        assertEquals(RequestService.Result.OK, requests.cancel(asker, request.id()));
        assertEquals(RequestService.Result.NOT_FOUND, requests.decline(payer, request.id()));
    }

    @Test
    void decliningMovesNothing() {
        var request = ask(1_000);
        assertEquals(RequestService.Result.OK, requests.decline(payer, request.id()));
        assertEquals(50_000, ledger.balance(payer, "gold"));
    }

    @Test
    void aPayerWhoCantAffordItCanTryAgainLater() {
        var request = ask(90_000);
        assertEquals(RequestService.Result.INSUFFICIENT, requests.accept(payer, request.id(), 1));
        assertEquals(1, requests.incoming(payer, 2).size(), "it stays open");
        ledger.staffGive("t", "gold", payer, 50_000);
        assertEquals(RequestService.Result.OK, requests.accept(payer, request.id(), 3));
    }

    @Test
    void requestsRunOut() {
        var request = ask(1_000);
        assertEquals(24 * HOUR, request.expiresAt());
        assertEquals(1, requests.incoming(payer, 23 * HOUR).size());
        assertTrue(requests.incoming(payer, 25 * HOUR).isEmpty());
        assertEquals(RequestService.Result.EXPIRED, requests.accept(payer, request.id(), 25 * HOUR));
        assertEquals(50_000, ledger.balance(payer, "gold"));
    }

    @Test
    void limitsAndRefusals() {
        assertEquals(RequestService.Result.SELF, requests.create(asker, asker, "gold", 1_000, "", 0).result());
        assertEquals(RequestService.Result.UNKNOWN_CURRENCY, requests.create(asker, payer, "nope", 1_000, "", 0).result());
        assertEquals(RequestService.Result.BAD_AMOUNT, requests.create(asker, payer, "gold", 0, "", 0).result());
        ask(1_000);
        ask(1_000);
        assertEquals(RequestService.Result.TOO_MANY, requests.create(asker, payer, "gold", 1_000, "", 0).result(), "two per person at most");
        for (int i = 0; i < 3; i++) {
            UUID other = UUID.randomUUID();
            assertEquals(RequestService.Result.OK, requests.create(asker, other, "gold", 1_000, "", 0).result());
        }
        assertEquals(RequestService.Result.TOO_MANY, requests.create(asker, UUID.randomUUID(), "gold", 1_000, "", 0).result(), "five open at most");
    }

    @Test
    void theNoteIsCleanedAndCut() {
        var created = requests.create(asker, payer, "gold", 1_000, "  §cpay\u0007 me " + "x".repeat(100), 0);
        assertTrue(created.request().note().length() <= RequestService.MAX_NOTE);
        assertTrue(created.request().note().startsWith("cpay me"));
    }

    @Test
    void openRequestsSurviveARestartAndAClosedOneDoesNot() {
        var open = ask(1_000);
        var paid = ask(2_000);
        requests.accept(payer, paid.id(), 1);
        storage.flush();
        RequestService again = new RequestService(storage, ledger, RequestServiceTest::settings);
        again.load();
        assertEquals(List.of(open.id()), again.incoming(payer, 2).stream().map(RequestService.Request::id).toList());
    }

    @Test
    void aRemovedCurrencyTakesItsRequestsWithIt() {
        ask(1_000);
        requests.currencyRemoved("gold");
        assertTrue(requests.incoming(payer, 1).isEmpty());
    }
}
