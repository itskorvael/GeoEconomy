package io.github.itskorvael.geoeconomy.toll;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Toll signs. Put a sign next to a door, fence gate or trapdoor and write {@code [Toll]}, the fare ({@code 5 GLD}) and, if you like,
 * how many seconds it stays open. Anyone who right-clicks the sign holding a banknote in that currency worth at least the fare pays
 * it to the sign's owner (the rest comes back as a new note) and the gate opens for a few seconds. The owner walks through free.
 */
public final class TollListener implements Listener {

    private static final Pattern FARE = Pattern.compile("^(\\d+(?:\\.\\d{1,2})?)\\s+(\\S+)$");
    private static final int SEARCH = 2;

    private final GeoEconomyPlugin plugin;
    private final Set<String> open = new HashSet<>();

    public TollListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    private static String plain(Component line) {
        return line == null ? "" : PlainTextComponentSerializer.plainText().serialize(line).trim();
    }

    // ── making a toll ──────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        if (!plain(event.line(0)).equalsIgnoreCase("[Toll]")) {
            return;
        }
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        var rules = plugin.settings().tolls();
        if (!rules.enabled() || !player.hasPermission("geoeconomy.toll.create")) {
            reject(event, "toll.not-allowed");
            return;
        }
        if (plugin.tolls().countOf(player.getUniqueId()) >= rules.maxPerPlayer()) {
            reject(event, "toll.too-many");
            return;
        }
        Matcher fare = FARE.matcher(plain(event.line(1)));
        if (!fare.matches()) {
            reject(event, "toll.bad-fare");
            return;
        }
        String currency = plugin.ledger().resolve(fare.group(2)).orElse(null);
        long amount = io.github.itskorvael.geoeconomy.ledger.Money.toMinorDown(Double.parseDouble(fare.group(1)));
        if (currency == null || amount <= 0) {
            reject(event, "toll.bad-fare");
            return;
        }
        int seconds = 3;
        String secondsText = plain(event.line(2)).replaceAll("[^0-9]", "");
        if (!secondsText.isEmpty()) {
            seconds = Math.max(1, Math.min(rules.maxSeconds(), Integer.parseInt(secondsText.substring(0, Math.min(3, secondsText.length())))));
        }
        Block sign = event.getBlock();
        Block gate = nearestGate(sign);
        if (gate == null) {
            reject(event, "toll.no-gate");
            return;
        }
        if (plugin.tolls().atGate(gate) != null) {
            reject(event, "toll.gate-taken");
            return;
        }
        plugin.tolls().add(new Toll(sign.getWorld().getName(), sign.getX(), sign.getY(), sign.getZ(), gate.getX(), gate.getY(), gate.getZ(),
                player.getUniqueId(), currency, amount, seconds));
        event.line(0, messages.get("toll.sign-title"));
        event.line(1, Component.text(plugin.format(currency, amount)));
        event.line(2, Component.text(seconds + " s"));
        event.line(3, Component.text(player.getName()));
        messages.send(player, "toll.created", Messages.p("fare", plugin.format(currency, amount)), Messages.p("seconds", seconds));
    }

    private void reject(SignChangeEvent event, String key) {
        plugin.messages().send(event.getPlayer(), key);
        event.setCancelled(true);
    }

    /** The closest door, fence gate or trapdoor within two blocks of the sign. */
    private Block nearestGate(Block sign) {
        Block best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH; dx <= SEARCH; dx++) {
            for (int dy = -SEARCH; dy <= SEARCH; dy++) {
                for (int dz = -SEARCH; dz <= SEARCH; dz++) {
                    Block candidate = sign.getRelative(dx, dy, dz);
                    if (candidate.equals(sign) || !(candidate.getBlockData() instanceof Openable)) {
                        continue;
                    }
                    double distance = dx * dx + dy * dy + dz * dz;
                    if (candidate.getBlockData() instanceof Door door && door.getHalf() == Bisected.Half.TOP) {
                        distance += 0.5; // prefer the lower half of a door
                    }
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate;
                    }
                }
            }
        }
        return best;
    }

    // ── paying it ──────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        Toll toll = plugin.tolls().atSign(event.getClickedBlock());
        if (toll == null) {
            // A toll gate only opens by paying at its sign: nobody else can open it by hand.
            Toll gateToll = plugin.tolls().gateAt(event.getClickedBlock());
            Player user = event.getPlayer();
            if (gateToll != null && !gateToll.owner().equals(user.getUniqueId()) && !user.hasPermission("geoeconomy.toll.admin")) {
                event.setCancelled(true);
                plugin.messages().send(user, "toll.locked");
            }
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        World world = Bukkit.getWorld(toll.world());
        Block gate = world == null ? null : world.getBlockAt(toll.gx(), toll.gy(), toll.gz());
        if (gate == null || !(gate.getBlockData() instanceof Openable)) {
            messages.send(player, "toll.gate-gone");
            return;
        }
        String fare = plugin.format(toll.currency(), toll.amount());
        if (toll.owner().equals(player.getUniqueId())) {
            openFor(gate, toll);
            messages.send(player, "toll.free");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        String serial = plugin.cash().serial(held);
        if (serial == null) {
            messages.send(player, "toll.need-note", Messages.p("fare", fare));
            return;
        }
        CashService.Withdrawal result = plugin.cash().payToll(toll.owner(), serial, toll.currency(), toll.amount());
        switch (result.result()) {
            case OK -> {
                held.setAmount(held.getAmount() - 1);
                player.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
                if (result.note() != null) {
                    for (ItemStack left : player.getInventory().addItem(plugin.cash().item(result.note(), player.getName())).values()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), left);
                    }
                }
                openFor(gate, toll);
                messages.send(player, "toll.paid", Messages.p("fare", fare),
                        Messages.p("change", result.note() == null ? "no change" : plugin.format(toll.currency(), result.note().amount()) + " back"));
                Player owner = Bukkit.getPlayer(toll.owner());
                if (owner != null) {
                    messages.send(owner, "toll.earned", Messages.p("player", player.getName()), Messages.p("fare", fare));
                }
            }
            case WRONG_CURRENCY -> messages.send(player, "toll.wrong-currency", Messages.p("currency", plugin.nameOf(toll.currency())));
            case TOO_LITTLE -> messages.send(player, "toll.too-little", Messages.p("fare", fare));
            case IS_A_BOND -> messages.send(player, "toll.no-bonds");
            default -> messages.send(player, "cash.worthless");
        }
    }

    private void openFor(Block gate, Toll toll) {
        String key = Toll.key(gate);
        setOpen(gate, true);
        if (open.add(key)) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                setOpen(gate, false);
                open.remove(key);
            }, toll.seconds() * 20L);
        }
    }

    /** Opens or closes a door (both halves), fence gate or trapdoor. */
    static void setOpen(Block block, boolean value) {
        BlockData data = block.getBlockData();
        if (!(data instanceof Openable openable)) {
            return;
        }
        openable.setOpen(value);
        block.setBlockData(data, true);
        if (data instanceof Door door) {
            Block other = block.getRelative(door.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN);
            if (other.getBlockData() instanceof Door otherDoor) {
                otherDoor.setOpen(value);
                other.setBlockData(otherDoor, true);
            }
        }
        block.getWorld().playSound(block.getLocation(), value ? Sound.BLOCK_IRON_DOOR_OPEN : Sound.BLOCK_IRON_DOOR_CLOSE, 0.8f, 1.0f);
    }

    /** Closes every gate this listener is holding open (when the plugin stops). */
    public void closeAll() {
        for (Toll toll : plugin.tolls().all()) {
            if (open.contains(toll.gateKey())) {
                World world = Bukkit.getWorld(toll.world());
                if (world != null) {
                    setOpen(world.getBlockAt(toll.gx(), toll.gy(), toll.gz()), false);
                }
            }
        }
        open.clear();
    }

    // ── protection ─────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Toll toll = plugin.tolls().covering(block);
        if (toll == null) {
            return;
        }
        Player player = event.getPlayer();
        if (!toll.owner().equals(player.getUniqueId()) && !player.hasPermission("geoeconomy.toll.admin")) {
            event.setCancelled(true);
            plugin.messages().send(player, "toll.protected");
            return;
        }
        plugin.tolls().remove(toll);
        plugin.messages().send(player, "toll.removed");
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
        blocks.removeIf(block -> plugin.tolls().covering(block) != null);
    }

    /** Names the fare in the sign's own words, for the ledger-free record staff can read in the console. */
    static String describe(Toll toll) {
        return toll.amount() + " " + toll.currency().toLowerCase(Locale.ROOT);
    }
}
