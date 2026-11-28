package io.github.itskorvael.geoeconomy.listener;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/** Opens an account (and pays the starting balance) the first time a player joins. */
public final class AccountListener implements Listener {

    private final GeoEconomyPlugin plugin;

    public AccountListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.ledger().createAccount(event.getPlayer().getUniqueId());
        plugin.founding().deliverPending(event.getPlayer());
        plugin.requestNotice(event.getPlayer());
        if (plugin.settings().loans().enabled()) {
            plugin.loanNotice(event.getPlayer());
        }
    }
}
