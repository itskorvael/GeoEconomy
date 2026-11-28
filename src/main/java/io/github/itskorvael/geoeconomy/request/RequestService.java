package io.github.itskorvael.geoeconomy.request;

import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Payment requests: one player asks another for an amount of any currency, and the other accepts (the money moves
 * at once) or declines. Pending requests expire. Only pending requests are kept in memory.
 */
public final class RequestService {

    /** A request waiting for an answer. */
    public record Request(long id, UUID requester, UUID payer, String currency, long amount, String note, long createdAt, long expiresAt) {
    }

    public enum Result { OK, DISABLED, SELF, UNKNOWN_CURRENCY, BAD_AMOUNT, TOO_MANY, NOT_FOUND, NOT_YOURS, INSUFFICIENT, EXPIRED }

    /** Outcome of creating a request. */
    public record Created(Result result, Request request) {
    }

    private static final int MAX_PER_PAIR = 2;
    public static final int MAX_NOTE = 60;

    private final Storage storage;
    private final Ledger ledger;
    private final Supplier<Settings> settings;
    private final Map<Long, Request> pending = new LinkedHashMap<>();

    public RequestService(Storage storage, Ledger ledger, Supplier<Settings> settings) {
        this.storage = storage;
        this.ledger = ledger;
        this.settings = settings;
    }

    public void load() {
        synchronized (ledger) {
            pending.clear();
            for (Request r : storage.query("SELECT id, requester, payer, currency, amount, note, created_at, expires_at FROM requests WHERE status = 'PENDING'",
                    rs -> new Request(rs.getLong(1), UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getString(4),
                            rs.getLong(5), rs.getString(6), rs.getLong(7), rs.getLong(8)))) {
                pending.put(r.id(), r);
            }
        }
    }

    public boolean enabled() {
        return settings.get().requests().enabled();
    }

    /** Asks {@code payer} for {@code amount} of {@code currency}. The note is cut to {@link #MAX_NOTE} characters. */
    public Created create(UUID requester, UUID payer, String currency, long amount, String note, long now) {
        synchronized (ledger) {
            Settings.Requests rules = settings.get().requests();
            if (!rules.enabled()) {
                return new Created(Result.DISABLED, null);
            }
            if (requester.equals(payer)) {
                return new Created(Result.SELF, null);
            }
            if (!ledger.knows(currency)) {
                return new Created(Result.UNKNOWN_CURRENCY, null);
            }
            if (amount < Math.max(1, settings.get().pay().minAmount())) {
                return new Created(Result.BAD_AMOUNT, null);
            }
            expire(now);
            long mine = pending.values().stream().filter(r -> r.requester().equals(requester)).count();
            long pair = pending.values().stream().filter(r -> r.requester().equals(requester) && r.payer().equals(payer)).count();
            if (mine >= rules.maxPending() || pair >= MAX_PER_PAIR) {
                return new Created(Result.TOO_MANY, null);
            }
            String clean = note == null ? "" : note.replaceAll("[\\p{Cntrl}§]", "").trim();
            if (clean.length() > MAX_NOTE) {
                clean = clean.substring(0, MAX_NOTE);
            }
            long expires = now + rules.expireHours() * 3_600_000L;
            long id = storage.insert("INSERT INTO requests(requester, payer, currency, amount, note, created_at, expires_at, status) VALUES(?, ?, ?, ?, ?, ?, ?, 'PENDING')",
                    requester.toString(), payer.toString(), currency, amount, clean, now, expires);
            Request request = new Request(id, requester, payer, currency, amount, clean, now, expires);
            pending.put(id, request);
            return new Created(Result.OK, request);
        }
    }

    /** The payer accepts: the money moves from them to the requester. */
    public Result accept(UUID payer, long id, long now) {
        synchronized (ledger) {
            Request request = pending.get(id);
            if (request == null) {
                return Result.NOT_FOUND;
            }
            if (!request.payer().equals(payer)) {
                return Result.NOT_YOURS;
            }
            if (request.expiresAt() <= now) {
                close(request, "EXPIRED");
                return Result.EXPIRED;
            }
            if (!ledger.knows(request.currency())) {
                close(request, "CANCELLED");
                return Result.UNKNOWN_CURRENCY;
            }
            Ledger.TransferResult moved = ledger.transfer(payer, request.requester(), request.currency(), request.amount());
            if (moved == Ledger.TransferResult.INSUFFICIENT) {
                return Result.INSUFFICIENT;
            }
            if (moved != Ledger.TransferResult.OK) {
                return Result.BAD_AMOUNT;
            }
            close(request, "PAID");
            return Result.OK;
        }
    }

    /** The payer says no. */
    public Result decline(UUID payer, long id) {
        synchronized (ledger) {
            Request request = pending.get(id);
            if (request == null) {
                return Result.NOT_FOUND;
            }
            if (!request.payer().equals(payer)) {
                return Result.NOT_YOURS;
            }
            close(request, "DECLINED");
            return Result.OK;
        }
    }

    /** The requester takes it back. */
    public Result cancel(UUID requester, long id) {
        synchronized (ledger) {
            Request request = pending.get(id);
            if (request == null) {
                return Result.NOT_FOUND;
            }
            if (!request.requester().equals(requester)) {
                return Result.NOT_YOURS;
            }
            close(request, "CANCELLED");
            return Result.OK;
        }
    }

    /** Drops requests whose time is up. */
    public void expire(long now) {
        synchronized (ledger) {
            for (Request r : new ArrayList<>(pending.values())) {
                if (r.expiresAt() <= now) {
                    close(r, "EXPIRED");
                }
            }
        }
    }

    /** A removed currency takes its requests with it. */
    public void currencyRemoved(String currency) {
        synchronized (ledger) {
            for (Request r : new ArrayList<>(pending.values())) {
                if (r.currency().equals(currency)) {
                    close(r, "CANCELLED");
                }
            }
        }
    }

    private void close(Request request, String status) {
        pending.remove(request.id());
        storage.update("UPDATE requests SET status = ? WHERE id = ?", status, request.id());
    }

    public List<Request> incoming(UUID payer, long now) {
        synchronized (ledger) {
            return pending.values().stream().filter(r -> r.payer().equals(payer) && r.expiresAt() > now)
                    .sorted(Comparator.comparingLong(Request::id)).toList();
        }
    }

    public List<Request> outgoing(UUID requester, long now) {
        synchronized (ledger) {
            return pending.values().stream().filter(r -> r.requester().equals(requester) && r.expiresAt() > now)
                    .sorted(Comparator.comparingLong(Request::id)).toList();
        }
    }
}
