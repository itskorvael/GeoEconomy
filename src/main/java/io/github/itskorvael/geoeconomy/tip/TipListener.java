package io.github.itskorvael.geoeconomy.tip;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;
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
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tip jars. Write {@code [Tip]} on a sign that sits on a chest, and on line 2 either a fare-like amount ({@code 1 GLD}: it takes exactly
 * that and gives the change back) or just a currency ({@code GLD}: it takes the whole note), or {@code any} for a note of any currency.
 * Players tip by right-clicking the sign holding a banknote; the money goes straight to the owner and the sign keeps a running total.
 * The chest is decoration: nobody can open it.
 */
public final class TipListener implements Listener {

    private static final Pattern FIXED = Pattern.compile("^(\\d+(?:\\.\\d{1,2})?)\\s+(\\S+)$");

    private final GeoEconomyPlugin plugin;

    public TipListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    private static String plain(Component line) {
        return line == null ? "" : PlainTextComponentSerializer.plainText().serialize(line).trim();
    }

    // ── making a jar ───────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        if (!plain(event.line(0)).equalsIgnoreCase("[Tip]")) {
            return;
        }
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        var rules = plugin.settings().tips();
        if (!rules.enabled() || !player.hasPermission("geoeconomy.tip.create")) {
            reject(event, "tip.not-allowed");
            return;
        }
        if (plugin.tips().countOf(player.getUniqueId()) >= rules.maxPerPlayer()) {
            reject(event, "tip.too-many");
            return;
        }
        Block sign = event.getBlock();
        Block chest = chestBehind(sign);
        if (chest == null) {
            reject(event, "tip.no-chest");
            return;
        }
        if (plugin.tips().atChest(chest) != null || plugin.shops().atChest(chest) != null) {
            reject(event, "tip.chest-taken");
            return;
        }
        String text = plain(event.line(1));
        String currency;
        long amount = 0;
        if (text.equalsIgnoreCase("any")) {
            currency = "";
        } else {
            Matcher fixed = FIXED.matcher(text);
            String name = fixed.matches() ? fixed.group(2) : text;
            currency = plugin.ledger().resolve(name).orElse(null);
            if (currency == null) {
                reject(event, "tip.bad-line");
                return;
            }
            if (fixed.matches()) {
                amount = io.github.itskorvael.geoeconomy.ledger.Money.toMinorDown(Double.parseDouble(fixed.group(1)));
                if (amount <= 0) {
                    reject(event, "tip.bad-line");
                    return;
                }
            }
        }
        Tip tip = plugin.tips().add(new Tip(sign.getWorld().getName(), sign.getX(), sign.getY(), sign.getZ(), chest.getX(), chest.getY(), chest.getZ(),
                player.getUniqueId(), currency, amount, 0, 0));
        writeSign(event, tip);
        messages.send(player, "tip.created");
    }

    private void reject(SignChangeEvent event, String key) {
        plugin.messages().send(event.getPlayer(), key);
        event.setCancelled(true);
    }

    /** The chest the sign is on: behind a wall sign, or under a standing sign. */
    private static Block chestBehind(Block sign) {
        Block behind = sign.getBlockData() instanceof WallSign wall ? sign.getRelative(wall.getFacing().getOppositeFace()) : sign.getRelative(BlockFace.DOWN);
        return behind.getType() == Material.CHEST || behind.getType() == Material.TRAPPED_CHEST ? behind : null;
    }

    private void writeSign(SignChangeEvent event, Tip tip) {
        List<Component> lines = lines(tip);
        for (int i = 0; i < 4; i++) {
            event.line(i, lines.get(i));
        }
    }

    private List<Component> lines(Tip tip) {
        Messages messages = plugin.messages();
        String what = tip.anyCurrency() ? "any note" : tip.amount() > 0 ? plugin.format(tip.currency(), tip.amount()) : "any amount of " + plugin.nameOf(tip.currency());
        String total = tip.anyCurrency() ? tip.count() + " tips" : "Tips: " + plugin.format(tip.currency(), tip.total());
        return List.of(messages.get("tip.sign-title"), Component.text(what), Component.text(total), Component.text(GeoEconomyPlugin.playerName(tip.owner())));
    }

    private void refreshSign(Block block, Tip tip) {
        if (block.getState() instanceof Sign state) {
            List<Component> lines = lines(tip);
            for (int i = 0; i < 4; i++) {
                state.getSide(Side.FRONT).line(i, lines.get(i));
            }
            state.update();
        }
    }

    // ── tipping ────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        Block block = event.getClickedBlock();
        if (plugin.tips().atChest(block) != null) {
            event.setCancelled(true); // the chest is decoration
            return;
        }
        Tip tip = plugin.tips().atSign(block);
        if (tip == null) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        if (tip.owner().equals(player.getUniqueId())) {
            messages.send(player, "tip.own", Messages.p("total", tip.anyCurrency() ? tip.count() + " tips" : plugin.format(tip.currency(), tip.total())));
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        String serial = plugin.cash().serial(held);
        if (serial == null) {
            messages.send(player, "tip.need-note");
            return;
        }
        var entry = plugin.cash().peek(serial);
        if (entry == null) {
            messages.send(player, "cash.worthless");
            return;
        }
        String currency = tip.anyCurrency() ? entry.currency() : tip.currency();
        long amount = tip.amount() > 0 ? tip.amount() : entry.amount();
        CashService.Withdrawal result = plugin.cash().payToll(tip.owner(), serial, currency, amount);
        switch (result.result()) {
            case OK -> {
                held.setAmount(held.getAmount() - 1);
                player.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
                if (result.note() != null) {
                    for (ItemStack left : player.getInventory().addItem(plugin.cash().item(result.note(), player.getName())).values()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), left);
                    }
                }
                Tip now = plugin.tips().tipped(tip, amount);
                refreshSign(block, now);
                String shown = plugin.format(currency, amount);
                messages.send(player, "tip.thanks", Messages.p("amount", shown));
                Player owner = Bukkit.getPlayer(tip.owner());
                if (owner != null) {
                    messages.send(owner, "tip.received", Messages.p("player", player.getName()), Messages.p("amount", shown));
                }
            }
            case WRONG_CURRENCY -> messages.send(player, "tip.wrong-currency", Messages.p("currency", plugin.nameOf(tip.currency())));
            case TOO_LITTLE -> messages.send(player, "tip.too-little", Messages.p("amount", plugin.format(tip.currency(), tip.amount())));
            case IS_A_BOND -> messages.send(player, "toll.no-bonds");
            default -> messages.send(player, "cash.worthless");
        }
    }

    // ── protection ─────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        InventoryHolder holder = event.getInventory().getHolder(false);
        List<Block> blocks = new ArrayList<>();
        if (holder instanceof org.bukkit.block.Chest chest) {
            blocks.add(chest.getBlock());
        } else if (holder instanceof org.bukkit.block.DoubleChest doubleChest) {
            if (doubleChest.getLeftSide(false) instanceof org.bukkit.block.Chest left) {
                blocks.add(left.getBlock());
            }
            if (doubleChest.getRightSide(false) instanceof org.bukkit.block.Chest right) {
                blocks.add(right.getBlock());
            }
        }
        for (Block block : blocks) {
            if (plugin.tips().atChest(block) != null) {
                event.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Tip tip = plugin.tips().atSign(block);
        if (tip == null) {
            tip = plugin.tips().atChest(block);
        }
        if (tip == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!tip.owner().equals(player.getUniqueId()) && !player.hasPermission("geoeconomy.tip.admin")) {
            event.setCancelled(true);
            plugin.messages().send(player, "tip.protected");
            return;
        }
        plugin.tips().remove(tip);
        plugin.messages().send(player, "tip.removed");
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
        blocks.removeIf(block -> plugin.tips().atSign(block) != null || plugin.tips().atChest(block) != null);
    }
}
