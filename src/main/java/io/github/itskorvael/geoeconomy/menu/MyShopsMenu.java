package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.shop.Shop;
import io.github.itskorvael.geoeconomy.shop.ShopType;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** The chest shops you own: what each sells or buys, for how much, and where it is. */
public final class MyShopsMenu extends Menu {

    private static final int PER_PAGE = 45;

    private final int page;

    public MyShopsMenu(GeoEconomyPlugin plugin, Player viewer, int page) {
        super(plugin, viewer, 6, title(plugin, viewer, page));
        this.page = page;
    }

    private static Component title(GeoEconomyPlugin plugin, Player viewer, int page) {
        int pages = Math.max(1, (plugin.shops().ownedBy(viewer.getUniqueId()).size() + PER_PAGE - 1) / PER_PAGE);
        return plugin.messages().get("menu.shops-title", Messages.p("page", page + 1), Messages.p("pages", pages));
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Shop> mine = plugin.shops().ownedBy(viewer.getUniqueId());
        int start = page * PER_PAGE;
        if (mine.isEmpty()) {
            set(22, Icons.item(Material.BARRIER, messages.get("menu.shops-empty-name"), messages.getList("menu.shops-empty-lore")));
        }
        for (int i = 0; i < PER_PAGE && start + i < mine.size(); i++) {
            set(i, item(mine.get(start + i)));
        }
        if (page > 0) {
            set(45, Icons.item(Material.ARROW, messages.get("menu.prev")), click -> new MyShopsMenu(plugin, viewer, page - 1).open());
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> new HubMenu(plugin, viewer).open());
        if (start + PER_PAGE < mine.size()) {
            set(53, Icons.item(Material.ARROW, messages.get("menu.next")), click -> new MyShopsMenu(plugin, viewer, page + 1).open());
        }
    }

    private ItemStack item(Shop shop) {
        Messages messages = plugin.messages();
        String price = shop.type() == ShopType.BARTER && shop.payItem() != null
                ? shop.payAmount() + " " + words(shop.payItem().getType().name())
                : shop.prices().stream().map(p -> plugin.format(p.currency(), p.amount())).collect(Collectors.joining(" / "));
        Material icon = shop.item().getType().isItem() && !shop.item().getType().isAir() ? shop.item().getType() : Material.CHEST;
        return Icons.item(icon,
                messages.get("menu.shops-item-name", Messages.p("amount", shop.amount()), Messages.p("item", words(shop.item().getType().name()))),
                messages.getList("menu.shops-item-lore",
                        Messages.p("kind", shop.type().name().toLowerCase(Locale.ROOT)),
                        Messages.p("price", price),
                        Messages.p("where", shop.world() + " " + shop.signX() + " " + shop.signY() + " " + shop.signZ())));
    }

    private static String words(String material) {
        return material.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
