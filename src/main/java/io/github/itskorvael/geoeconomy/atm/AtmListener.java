package io.github.itskorvael.geoeconomy.atm;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.menu.AtmMenu;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

/**
 * ATMs. Write {@code [ATM]} on a sign that sits on a barrel, and on line 2 the fee you want to charge (for example {@code 1%};
 * leave it empty for the server's default). Right-clicking the sign opens the ATM menu. The barrel is decoration: nobody can open it.
 */
public final class AtmListener implements Listener {

    private final GeoEconomyPlugin plugin;

    public AtmListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    private static String plain(Component line) {
        return line == null ? "" : PlainTextComponentSerializer.plainText().serialize(line).trim();
    }

    // ── making an ATM ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        if (!plain(event.line(0)).equalsIgnoreCase("[ATM]")) {
            return;
        }
        Player player = event.getPlayer();
        var rules = plugin.settings().atms();
        if (!rules.enabled() || !plugin.settings().cash().enabled() || !player.hasPermission("geoeconomy.atm.create")) {
            reject(event, "atm.not-allowed");
            return;
        }
        if (plugin.atms().countOf(player.getUniqueId()) >= rules.maxPerPlayer()) {
            reject(event, "atm.too-many");
            return;
        }
        Block sign = event.getBlock();
        Block barrel = barrelBehind(sign);
        if (barrel == null) {
            reject(event, "atm.no-barrel");
            return;
        }
        if (plugin.atms().atBarrel(barrel) != null || plugin.shops().atChest(barrel) != null) {
            reject(event, "atm.barrel-taken");
            return;
        }
        String text = plain(event.line(1)).replace("%", "").trim();
        int fee = rules.defaultFeeBps();
        if (!text.isEmpty()) {
            try {
                fee = (int) Math.round(Double.parseDouble(text.replace(',', '.')) * 100);
            } catch (NumberFormatException e) {
                reject(event, "atm.bad-fee");
                return;
            }
            if (fee < 0) {
                reject(event, "atm.bad-fee");
                return;
            }
            if (fee > rules.maxFeeBps()) {
                plugin.messages().send(player, "atm.fee-too-high", io.github.itskorvael.geoeconomy.config.Messages.p("max", Atm.percent(rules.maxFeeBps())));
                event.setCancelled(true);
                return;
            }
        }
        Atm atm = plugin.atms().add(new Atm(sign.getWorld().getName(), sign.getX(), sign.getY(), sign.getZ(), barrel.getX(), barrel.getY(), barrel.getZ(),
                player.getUniqueId(), fee, 0));
        List<Component> lines = lines(atm);
        for (int i = 0; i < 4; i++) {
            event.line(i, lines.get(i));
        }
        plugin.messages().send(player, "atm.created", io.github.itskorvael.geoeconomy.config.Messages.p("fee", Atm.percent(fee)));
    }

    private void reject(SignChangeEvent event, String key) {
        plugin.messages().send(event.getPlayer(), key);
        event.setCancelled(true);
    }

    /** The barrel the sign is on: behind a wall sign, or under a standing sign. */
    private static Block barrelBehind(Block sign) {
        Block behind = sign.getBlockData() instanceof WallSign wall ? sign.getRelative(wall.getFacing().getOppositeFace()) : sign.getRelative(BlockFace.DOWN);
        return behind.getType() == Material.BARREL ? behind : null;
    }

    private List<Component> lines(Atm atm) {
        return List.of(plugin.messages().get("atm.sign-title"), Component.text("Fee: " + Atm.percent(atm.feeBps())),
                Component.text("Right-click"), Component.text(GeoEconomyPlugin.playerName(atm.owner())));
    }

    // ── using one ──────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        Block block = event.getClickedBlock();
        if (plugin.atms().atBarrel(block) != null) {
            event.setCancelled(true); // the barrel is decoration
            return;
        }
        Atm atm = plugin.atms().atSign(block);
        if (atm == null) {
            return;
        }
        event.setCancelled(true);
        if (!plugin.settings().atms().enabled() || !plugin.settings().cash().enabled()) {
            plugin.messages().send(event.getPlayer(), "atm.disabled");
            return;
        }
        new AtmMenu(plugin, event.getPlayer(), atm).open();
    }

    // ── protection ─────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder(false) instanceof org.bukkit.block.Barrel barrel && plugin.atms().atBarrel(barrel.getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Atm atm = plugin.atms().atSign(block);
        if (atm == null) {
            atm = plugin.atms().atBarrel(block);
        }
        if (atm == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!atm.owner().equals(player.getUniqueId()) && !player.hasPermission("geoeconomy.atm.admin")) {
            event.setCancelled(true);
            plugin.messages().send(player, "atm.protected");
            return;
        }
        plugin.atms().remove(atm);
        plugin.messages().send(player, "atm.removed");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        protect(event.blockList());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent event) {
        protect(event.blockList());
    }

    private void protect(List<Block> blocks) {
        blocks.removeIf(block -> plugin.atms().atSign(block) != null || plugin.atms().atBarrel(block) != null);
    }
}
