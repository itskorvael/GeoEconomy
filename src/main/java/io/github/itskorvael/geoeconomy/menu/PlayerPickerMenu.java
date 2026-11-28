package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/** Pick one of the players who are online (heads with their skins). For anyone else, the command takes a name. */
public final class PlayerPickerMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final Consumer<UUID> chosen;
    private final Runnable back;
    private final int page;
    private final Component title;

    public PlayerPickerMenu(GeoEconomyPlugin plugin, Player viewer, Component title, Consumer<UUID> chosen, Runnable back) {
        this(plugin, viewer, title, chosen, back, 0);
    }

    private PlayerPickerMenu(GeoEconomyPlugin plugin, Player viewer, Component title, Consumer<UUID> chosen, Runnable back, int page) {
        super(plugin, viewer, 6, title);
        this.title = title;
        this.chosen = chosen;
        this.back = back;
        this.page = page;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Player> others = Bukkit.getOnlinePlayers().stream().map(p -> (Player) p).filter(p -> !p.getUniqueId().equals(viewer.getUniqueId()))
                .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER)).toList();
        int start = page * PER_PAGE;
        if (others.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.pick-player-none-name"), messages.getList("menu.pick-player-none-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < others.size(); i++) {
            Player other = others.get(start + i);
            set(i, Icons.head(other.getUniqueId(), messages.get("menu.pick-player-name", Messages.p("name", other.getName())), messages.getList("menu.pick-player-lore")),
                    click -> chosen.accept(other.getUniqueId()));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new PlayerPickerMenu(plugin, viewer, title, chosen, back, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < others.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new PlayerPickerMenu(plugin, viewer, title, chosen, back, page + 1).open());
        }
    }
}
