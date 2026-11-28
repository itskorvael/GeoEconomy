package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/** Builds the items menus are made of. */
final class Icons {

    /** Each currency gets a stable icon from this set, picked from its name. */
    private static final Material[] CURRENCY_ICONS = {
            Material.GOLD_INGOT, Material.EMERALD, Material.DIAMOND, Material.IRON_INGOT, Material.COPPER_INGOT,
            Material.AMETHYST_SHARD, Material.LAPIS_LAZULI, Material.QUARTZ, Material.NETHERITE_INGOT,
            Material.REDSTONE, Material.PRISMARINE_CRYSTALS, Material.ECHO_SHARD
    };

    private Icons() {
    }

    static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(name);
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }

    /** A player's head (with their skin, once the client has it) for picking people. */
    static ItemStack head(java.util.UUID player, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        org.bukkit.inventory.meta.SkullMeta meta = (org.bukkit.inventory.meta.SkullMeta) item.getItemMeta();
        meta.setOwningPlayer(org.bukkit.Bukkit.getOfflinePlayer(player));
        meta.displayName(name);
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    static ItemStack item(Material material, Component name) {
        return item(material, name, List.of());
    }

    static ItemStack filler(GeoEconomyPlugin plugin) {
        return item(Material.GRAY_STAINED_GLASS_PANE, plugin.messages().get("menu.filler"));
    }

    /** The item the issuer chose for this currency, or a stable one picked from its name. */
    static Material forCurrency(GeoEconomyPlugin plugin, String id) {
        String chosen = plugin.ledger().currency(id).map(c -> c.icon()).orElse("");
        if (!chosen.isEmpty()) {
            Material material = Material.matchMaterial(chosen);
            if (material != null && material.isItem() && !material.isAir()) {
                return material;
            }
        }
        return forCurrency(id);
    }

    static Material forCurrency(String id) {
        return CURRENCY_ICONS[Math.floorMod(id.hashCode(), CURRENCY_ICONS.length)];
    }
}
