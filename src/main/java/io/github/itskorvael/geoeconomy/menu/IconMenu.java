package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The issuer picks the item that stands for their currency in every menu: from a grid, or the item in their hand. */
public final class IconMenu extends Menu {

    private static final String[] CHOICES = {
            "GOLD_INGOT", "IRON_INGOT", "COPPER_INGOT", "NETHERITE_INGOT", "EMERALD", "DIAMOND", "LAPIS_LAZULI", "REDSTONE", "AMETHYST_SHARD",
            "QUARTZ", "PRISMARINE_CRYSTALS", "ECHO_SHARD", "GOLD_NUGGET", "IRON_NUGGET", "COAL", "GLOWSTONE_DUST", "NETHER_STAR",
            "ENDER_PEARL", "ENDER_EYE", "BLAZE_ROD", "GHAST_TEAR", "SLIME_BALL", "HONEY_BOTTLE", "WHEAT", "BREAD", "GOLDEN_APPLE",
            "CARROT", "COOKIE", "PAPER", "BOOK", "MAP", "COMPASS", "CLOCK", "NAME_TAG", "EXPERIENCE_BOTTLE", "TOTEM_OF_UNDYING",
            "HEART_OF_THE_SEA", "NAUTILUS_SHELL", "DIAMOND_PICKAXE", "GOLDEN_SWORD", "SHIELD", "SADDLE", "FIREWORK_ROCKET", "BELL"
    };

    private final String currencyId;
    private final Runnable back;

    public IconMenu(GeoEconomyPlugin plugin, Player viewer, String currencyId, Runnable back) {
        super(plugin, viewer, 6, plugin.messages().get("menu.icon-title", Messages.p("name", plugin.nameOf(currencyId))));
        this.currencyId = currencyId;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        Currency currency = plugin.ledger().currency(currencyId).orElse(null);
        if (currency == null || !currency.issuer().equals(viewer.getUniqueId())) {
            dismiss();
            return;
        }
        Material current = Icons.forCurrency(plugin, currencyId);
        int slot = 0;
        for (String name : CHOICES) {
            Material material = Material.matchMaterial(name);
            if (material == null || !material.isItem() || material.isAir()) {
                continue;
            }
            boolean chosen = material == current;
            ItemStack item = Icons.item(material, messages.get(chosen ? "menu.icon-current" : "menu.icon-choice", Messages.p("item", pretty(material))),
                    messages.getList("menu.icon-choice-lore"));
            if (chosen) {
                var meta = item.getItemMeta();
                meta.setEnchantmentGlintOverride(true);
                item.setItemMeta(meta);
            }
            set(slot++, item, click -> choose(material));
        }
        ItemStack hand = viewer.getInventory().getItemInMainHand();
        if (hand != null && !hand.getType().isAir() && hand.getType().isItem()) {
            set(47, Icons.item(hand.getType(), messages.get("menu.icon-hand-name", Messages.p("item", pretty(hand.getType()))), messages.getList("menu.icon-hand-lore")),
                    click -> choose(hand.getType()));
        } else {
            set(47, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.icon-hand-none"), messages.getList("menu.icon-hand-none-lore")));
        }
        set(49, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    private static String pretty(Material material) {
        return material.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private void choose(Material material) {
        Messages messages = plugin.messages();
        Ledger.SettingResult result = plugin.ledger().setIcon(viewer.getUniqueId(), currencyId, material.name());
        switch (result) {
            case OK -> messages.send(viewer, "currency.icon-set", Messages.p("name", plugin.nameOf(currencyId)), Messages.p("item", pretty(material)));
            case NOT_ISSUER -> messages.send(viewer, "currency.set-not-issuer", Messages.p("name", plugin.nameOf(currencyId)));
            default -> messages.send(viewer, "generic.unknown-currency", Messages.p("currency", plugin.nameOf(currencyId)));
        }
        refresh();
    }
}
