package io.github.itskorvael.geoeconomy.command;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import org.bukkit.entity.Player;

/** What fraction of a pool a player owns, as text (shared by the pool command and the liquidity menu). */
public final class PoolShare {

    private PoolShare() {
    }

    public static String percent(GeoEconomyPlugin plugin, MarketPool pool, Player player) {
        return PoolCommand.sharePercent(plugin, pool, player);
    }
}
