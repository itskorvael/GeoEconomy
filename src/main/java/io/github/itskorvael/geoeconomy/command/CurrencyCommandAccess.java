package io.github.itskorvael.geoeconomy.command;

/** Lets other packages (the menus) format a fee or tax the same way the commands do. */
public final class CurrencyCommandAccess {

    private CurrencyCommandAccess() {
    }

    /** Basis points as text, e.g. {@code 250} becomes {@code 2.50%}. */
    public static String percent(int bps) {
        return CurrencyCommand.percent(bps);
    }
}
