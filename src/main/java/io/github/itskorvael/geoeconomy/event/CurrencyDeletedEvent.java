package io.github.itskorvael.geoeconomy.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired (on the main thread) after staff removed a currency. Everything GeoEconomy itself held in it is already gone:
 * balances, banks, escrow accounts and pools. Plugins that kept their own records in the currency should drop them.
 */
public final class CurrencyDeletedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String id;
    private final String name;
    private final String symbol;

    public CurrencyDeletedEvent(String id, String name, String symbol) {
        this.id = id;
        this.name = name;
        this.symbol = symbol;
    }

    /** The currency id, as other plugins used it (the lower-case name). */
    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public String symbol() {
        return symbol;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
