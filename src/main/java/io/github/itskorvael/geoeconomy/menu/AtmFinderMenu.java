package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.atm.Atm;
import io.github.itskorvael.geoeconomy.config.Messages;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Every ATM on the server, nearest first. Click one to point your compass at it. */
public final class AtmFinderMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final Runnable back;
    private final int page;

    public AtmFinderMenu(GeoEconomyPlugin plugin, Player viewer, Runnable back) {
        this(plugin, viewer, back, 0);
    }

    private AtmFinderMenu(GeoEconomyPlugin plugin, Player viewer, Runnable back, int page) {
        super(plugin, viewer, 6, plugin.messages().get("menu.finder-title"));
        this.back = back;
        this.page = page;
    }

    /** Blocks between the player and an ATM in the same world, or -1 when it is in another world. */
    private long distance(Atm atm) {
        World world = viewer.getWorld();
        if (world == null || !world.getName().equals(atm.world())) {
            return -1;
        }
        Location here = viewer.getLocation();
        double dx = here.getX() - atm.sx(), dy = here.getY() - atm.sy(), dz = here.getZ() - atm.sz();
        return Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Atm> all = new ArrayList<>(plugin.atms().all());
        all.sort(Comparator.comparingLong((Atm atm) -> distance(atm) < 0 ? Long.MAX_VALUE : distance(atm)).thenComparing(Atm::signKey));
        int start = page * PER_PAGE;
        if (all.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.finder-none-name"), messages.getList("menu.finder-none-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < all.size(); i++) {
            Atm atm = all.get(start + i);
            long away = distance(atm);
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>(messages.getList("menu.finder-item-lore",
                    Messages.p("owner", GeoEconomyPlugin.playerName(atm.owner())), Messages.p("fee", Atm.percent(atm.feeBps())),
                    Messages.p("where", atm.world() + " " + atm.sx() + " " + atm.sy() + " " + atm.sz()),
                    Messages.p("away", away < 0 ? "another world" : away + " blocks"), Messages.p("uses", atm.uses())));
            set(i, Icons.item(Material.BARREL, messages.get("menu.finder-item-name", Messages.p("owner", GeoEconomyPlugin.playerName(atm.owner()))), lore), click -> {
                World world = Bukkit.getWorld(atm.world());
                if (world == null || away < 0) {
                    messages.send(viewer, "atm.finder-other-world", Messages.p("world", atm.world()));
                    return;
                }
                viewer.setCompassTarget(new Location(world, atm.sx(), atm.sy(), atm.sz()));
                messages.send(viewer, "atm.finder-compass", Messages.p("where", atm.sx() + " " + atm.sy() + " " + atm.sz()));
            });
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new AtmFinderMenu(plugin, viewer, back, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
        if (start + PER_PAGE < all.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new AtmFinderMenu(plugin, viewer, back, page + 1).open());
        }
    }
}
