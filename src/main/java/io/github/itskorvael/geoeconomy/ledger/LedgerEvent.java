package io.github.itskorvael.geoeconomy.ledger;

/** One line of a currency's public ledger. {@code actor} and {@code target} are player UUIDs, or text like "staff:Name". */
public record LedgerEvent(long id, long timestamp, String currency, String type, String actor, String target,
                          long amount, String note) {
}
