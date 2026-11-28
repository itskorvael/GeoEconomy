package io.github.itskorvael.geoeconomy.ledger;

import io.github.itskorvael.geoeconomy.storage.Storage;

import java.util.Collection;
import java.util.OptionalDouble;

/** Periodic samples of each pool's rate, so the 24h change can be shown. */
public final class PriceHistory {

    private static final long DAY = 24L * 3_600_000L;
    private static final long KEEP = 7 * DAY;

    private final Storage storage;

    public PriceHistory(Storage storage) {
        this.storage = storage;
    }

    /** Records every pool's rate (units of {@code b} per one {@code a}). */
    public void sample(Collection<MarketPool> pools) {
        long now = System.currentTimeMillis();
        for (MarketPool pool : pools) {
            storage.update("INSERT INTO price_history(pool, ts, rate) VALUES(?, ?, ?)",
                    pool.key(), now, pool.price(pool.a(), pool.b()));
        }
        storage.update("DELETE FROM price_history WHERE ts < ?", now - KEEP);
    }

    /** The last sampled rate (b per a) at or before {@code timestamp}. */
    public OptionalDouble rateAt(MarketPool pool, long timestamp) {
        var rows = storage.query("SELECT rate FROM price_history WHERE pool = ? AND ts <= ? ORDER BY ts DESC LIMIT 1",
                rs -> rs.getDouble(1), pool.key(), timestamp);
        return rows.isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(rows.get(0));
    }

    /**
     * Percentage change over the last 24 hours in the price of {@code of} (priced in the
     * pool's other currency), if there is a sample old enough to compare with.
     */
    public OptionalDouble change24h(MarketPool pool, String of) {
        OptionalDouble then = rateAt(pool, System.currentTimeMillis() - DAY);
        if (then.isEmpty() || then.getAsDouble() <= 0) {
            return OptionalDouble.empty();
        }
        boolean ofIsA = pool.a().equals(of);
        double before = ofIsA ? then.getAsDouble() : 1.0 / then.getAsDouble();
        double now = pool.price(of, pool.other(of));
        return OptionalDouble.of((now - before) / before * 100.0);
    }
}
