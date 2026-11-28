package io.github.itskorvael.geoeconomy.shop;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Money;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Container;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creating, using and protecting shops.
 *
 * <p>Put a wall sign on a chest or barrel and write, on the first line, the kind of shop:
 * <ul>
 *   <li>{@code [Shop]} sells the chest's stock. Line 2: how many per purchase. Line 3: the price and currency
 *       ({@code 10 GLD}). Line 4 (optional): a second price in another currency ({@code 25 SLV}).</li>
 *   <li>{@code [Buy]} buys the item you are holding. Same lines; the owner pays and the chest collects the items.</li>
 *   <li>{@code [Barter]} swaps the chest's stock for another item. Line 2: how many you give. Line 3: what you want
 *       back, like {@code 2 iron_ingot}.</li>
 * </ul>
 * Right-click the sign to use it (sneak to prefer a shop's second price). Only the owner can open the chest or
 * break the shop.
 */
public final class ShopListener implements Listener {

    private static final Pattern PRICE = Pattern.compile("^(\\d+(?:\\.\\d{1,2})?)\\s+(\\S+)$");
    private static final Pattern BARTER = Pattern.compile("^(\\d+)\\s+([A-Za-z_ ]+)$");
    private static final long COOLDOWN_MS = 400L;

    private final GeoEconomyPlugin plugin;
    private final Map<UUID, Long> lastUse = new HashMap<>();

    public ShopListener(GeoEconomyPlugin plugin) {
        this.plugin = plugin;
    }

    private ShopService shops() {
        return plugin.shops();
    }

    private static String plain(Component line) {
        return line == null ? "" : PlainTextComponentSerializer.plainText().serialize(line).trim();
    }

    // ── creating ───────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        ShopType type = switch (plain(event.line(0)).toLowerCase(Locale.ROOT)) {
            case "[shop]" -> ShopType.SELL;
            case "[buy]" -> ShopType.BUY;
            case "[barter]" -> ShopType.BARTER;
            default -> null;
        };
        if (type == null || !(event.getBlock().getBlockData() instanceof WallSign wall)) {
            return;
        }
        Player player = event.getPlayer();
        Messages messages = plugin.messages();
        if (!plugin.settings().shops().enabled()) {
            reject(event, "shop.disabled");
            return;
        }
        if (!player.hasPermission("geoeconomy.shop.create")) {
            reject(event, "shop.no-permission");
            return;
        }
        Block chest = event.getBlock().getRelative(wall.getFacing().getOppositeFace());
        if (!ShopService.isContainer(chest.getType())) {
            reject(event, "shop.need-chest");
            return;
        }
        if (shops().atChest(chest) != null || plugin.atms().atBarrel(chest) != null) {
            reject(event, "shop.already");
            return;
        }
        if (shops().ownedBy(player.getUniqueId()).size() >= plugin.settings().shops().maxPerPlayer()) {
            reject(event, "shop.limit", Messages.p("max", plugin.settings().shops().maxPerPlayer()));
            return;
        }

        int amount;
        try {
            amount = Integer.parseInt(plain(event.line(1)));
        } catch (NumberFormatException e) {
            reject(event, "shop.bad-amount");
            return;
        }

        // What the shop deals in: the chest's first item (SELL, BARTER) or the item in the owner's hand (BUY).
        ItemStack template = type == ShopType.BUY ? heldItem(player) : firstItem(chest);
        if (template == null) {
            reject(event, type == ShopType.BUY ? "shop.need-held" : "shop.need-stock");
            return;
        }
        if (amount < 1 || amount > template.getMaxStackSize()) {
            reject(event, "shop.bad-amount");
            return;
        }

        List<Shop.Price> prices = new ArrayList<>();
        ItemStack payItem = null;
        int payAmount = 0;
        if (type == ShopType.BARTER) {
            Matcher want = BARTER.matcher(plain(event.line(2)));
            Material material = want.matches() ? Material.matchMaterial(want.group(2).replace(' ', '_')) : null;
            if (material == null || !material.isItem() || material.isAir()) {
                reject(event, "shop.bad-barter");
                return;
            }
            payItem = new ItemStack(material);
            payAmount = Integer.parseInt(want.group(1));
            if (payAmount < 1 || payAmount > payItem.getMaxStackSize()) {
                reject(event, "shop.bad-barter");
                return;
            }
        } else {
            for (int line = 2; line <= 3; line++) {
                String written = plain(event.line(line));
                if (written.isEmpty() && line == 3) {
                    break;
                }
                Matcher price = PRICE.matcher(written);
                if (!price.matches()) {
                    reject(event, "shop.bad-price");
                    return;
                }
                String currencyId = plugin.ledger().resolve(price.group(2)).orElse(null);
                if (currencyId == null) {
                    reject(event, "generic.unknown-currency", Messages.p("currency", price.group(2)));
                    return;
                }
                long cost = Money.toMinorDown(Double.parseDouble(price.group(1)));
                if (cost <= 0 || (!prices.isEmpty() && prices.get(0).currency().equals(currencyId))) {
                    reject(event, "shop.bad-price");
                    return;
                }
                prices.add(new Shop.Price(currencyId, cost));
            }
        }

        shops().add(type, player.getUniqueId(), event.getBlock(), chest, template, amount, prices, payItem, payAmount);
        String item = itemName(template);
        switch (type) {
            case SELL -> {
                sign(event, "[Shop]", NamedTextColor.DARK_GREEN, amount + " x " + item, priceLine(prices.get(0)),
                        prices.size() > 1 ? priceLine(prices.get(1)) : player.getName());
                messages.send(player, "shop.created", Messages.p("amount", amount), Messages.p("item", item),
                        Messages.p("price", pricesText(prices)));
            }
            case BUY -> {
                sign(event, "[Buy]", NamedTextColor.DARK_RED, amount + " x " + item, priceLine(prices.get(0)),
                        prices.size() > 1 ? priceLine(prices.get(1)) : player.getName());
                messages.send(player, "shop.created-buy", Messages.p("amount", amount), Messages.p("item", item),
                        Messages.p("price", pricesText(prices)));
            }
            case BARTER -> {
                sign(event, "[Barter]", NamedTextColor.DARK_PURPLE, amount + " x " + item,
                        "for " + payAmount + " x " + itemName(payItem), player.getName());
                messages.send(player, "shop.created-barter", Messages.p("amount", amount), Messages.p("item", item),
                        Messages.p("pay-amount", payAmount), Messages.p("pay-item", itemName(payItem)));
            }
        }
    }

    private void reject(SignChangeEvent event, String key, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... resolvers) {
        plugin.messages().send(event.getPlayer(), key, resolvers);
        event.setCancelled(true);
    }

    private static void sign(SignChangeEvent event, String title, TextColor color, String l1, String l2, String l3) {
        event.line(0, Component.text(title, color));
        event.line(1, Component.text(l1));
        event.line(2, Component.text(l2, NamedTextColor.DARK_BLUE));
        event.line(3, Component.text(l3, l3.contains(" ") || Character.isDigit(l3.isEmpty() ? 'x' : l3.charAt(0)) ? NamedTextColor.DARK_BLUE : NamedTextColor.BLACK));
    }

    private String priceLine(Shop.Price price) {
        return Money.plain(price.amount()) + " " + plugin.ledger().currency(price.currency()).map(Currency::symbol).orElse("?");
    }

    private String pricesText(List<Shop.Price> prices) {
        StringBuilder out = new StringBuilder();
        for (Shop.Price price : prices) {
            if (out.length() > 0) {
                out.append(" or ");
            }
            out.append(plugin.format(price.currency(), price.amount()));
        }
        return out.toString();
    }

    private static ItemStack heldItem(Player player) {
        ItemStack held = player.getInventory().getItemInMainHand();
        return held == null || held.getType().isAir() ? null : held;
    }

    private static ItemStack firstItem(Block chest) {
        if (!(chest.getState() instanceof Container container)) {
            return null;
        }
        for (ItemStack stack : container.getInventory().getContents()) {
            if (stack != null && !stack.getType().isAir()) {
                return stack;
            }
        }
        return null;
    }

    static String itemName(ItemStack item) {
        var meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return plain(meta.displayName());
        }
        StringBuilder out = new StringBuilder();
        for (String word : item.getType().name().toLowerCase(Locale.ROOT).split("_")) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    // ── using ──────────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();

        Shop sign = shops().atSign(block);
        if (sign != null) {
            event.setUseInteractedBlock(Event.Result.DENY); // no editing the sign
            if (event.getHand() != EquipmentSlot.HAND || coolingDown(player)) {
                return;
            }
            purchase(player, sign);
            return;
        }

        Shop chest = shops().atChest(block);
        if (chest != null && !chest.owner().equals(player.getUniqueId()) && !player.hasPermission("geoeconomy.shop.admin")) {
            event.setUseInteractedBlock(Event.Result.DENY);
            plugin.messages().send(player, "shop.private");
        }
    }

    private boolean coolingDown(Player player) {
        long now = System.currentTimeMillis();
        Long last = lastUse.get(player.getUniqueId());
        lastUse.put(player.getUniqueId(), now);
        return last != null && now - last < COOLDOWN_MS;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastUse.remove(event.getPlayer().getUniqueId());
    }

    /** Public so tests can drive a purchase without a real click. */
    public void purchase(Player player, Shop shop) {
        Messages messages = plugin.messages();
        ItemStack held = player.getInventory().getItemInMainHand();
        String serial = plugin.cash().serial(held);
        boolean notes = paysWithNotes(shop, serial);
        ShopService.Outcome outcome = notes
                ? shops().useWithNotes(player.getUniqueId(), player.getInventory(), shop, plugin.cash(), serial, player.isSneaking())
                : shops().use(player.getUniqueId(), player.getInventory(), shop, player.isSneaking());
        String item = itemName(shop.item());
        String owner = GeoEconomyPlugin.playerName(shop.owner());
        var price = outcome.price();
        String paid = price == null ? "" : plugin.format(price.currency(), price.amount());
        switch (outcome.result()) {
            case OK -> {
                switch (shop.type()) {
                    case SELL -> messages.send(player, "shop.bought", Messages.p("amount", shop.amount()), Messages.p("item", item),
                            Messages.p("price", paid), Messages.p("owner", owner));
                    case BUY -> messages.send(player, "shop.sold-to", Messages.p("amount", shop.amount()), Messages.p("item", item),
                            Messages.p("price", plugin.format(price.currency(), price.amount() - outcome.tax())), Messages.p("owner", owner),
                            Messages.p("tax", plugin.format(price.currency(), outcome.tax())));
                    case BARTER -> messages.send(player, "shop.bartered", Messages.p("amount", shop.amount()), Messages.p("item", item),
                            Messages.p("pay-amount", shop.payAmount()), Messages.p("pay-item", itemName(shop.payItem())), Messages.p("owner", owner));
                }
                if (notes) {
                    handOverNote(player, shop, held, outcome);
                }
                notifyOwner(player, shop, outcome, item);
            }
            case OWN_SHOP -> messages.send(player, "shop.own");
            case OUT_OF_STOCK -> messages.send(player, "shop.out-of-stock");
            case NO_ROOM -> messages.send(player, "shop.no-room");
            case LACKS_ITEMS -> messages.send(player, "shop.lacks-items");
            case SHOP_FULL -> messages.send(player, "shop.shop-full");
            case OWNER_BROKE -> messages.send(player, "shop.owner-broke");
            case INSUFFICIENT -> messages.send(player, "shop.insufficient", Messages.p("price", pricesText(shop.prices())));
            case BROKEN -> messages.send(player, "shop.broken");
            case NEED_NOTE -> messages.send(player, "shop.need-note", Messages.p("price", pricesText(shop.prices())));
            case WORTHLESS -> messages.send(player, "cash.worthless");
            case IS_A_BOND -> messages.send(player, "toll.no-bonds");
            case WRONG_CURRENCY -> messages.send(player, "shop.wrong-currency", Messages.p("price", pricesText(shop.prices())));
            case TOO_LITTLE -> messages.send(player, "shop.too-little", Messages.p("price", pricesText(shop.prices())));
        }
    }

    /**
     * True when this purchase is paid with a banknote. Under {@code shops.payment: notes} every {@code [Shop]} and {@code [Buy]} shop
     * works in banknotes; under {@code both} a customer holding a note pays with it and everyone else pays from the wallet; barter
     * shops never involve money. Without paper cash, shops fall back to the wallet so they never stop working.
     */
    private boolean paysWithNotes(Shop shop, String serial) {
        if (shop.type() == ShopType.BARTER || !plugin.settings().cash().enabled()) {
            return false;
        }
        return switch (plugin.settings().shops().payment()) {
            case NOTES -> true;
            case BOTH -> shop.type() == ShopType.SELL && serial != null;
            case WALLET -> false;
        };
    }

    /** Takes the spent note from the player's hand (a purchase) and gives them the note they are owed (change, or a seller's payout). */
    private void handOverNote(Player player, Shop shop, ItemStack held, ShopService.Outcome outcome) {
        if (shop.type() == ShopType.SELL) {
            held.setAmount(held.getAmount() - 1);
            player.getInventory().setItemInMainHand(held.getAmount() <= 0 ? null : held);
        }
        var note = outcome.note();
        if (note != null) {
            for (ItemStack left : player.getInventory().addItem(plugin.cash().item(note, player.getName())).values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), left);
            }
            plugin.messages().send(player, shop.type() == ShopType.SELL ? "shop.change" : "shop.note-received",
                    Messages.p("amount", plugin.format(note.currency(), note.amount())));
        }
    }

    private void notifyOwner(Player player, Shop shop, ShopService.Outcome outcome, String item) {
        Player owner = plugin.getServer().getPlayer(shop.owner());
        if (owner == null) {
            return;
        }
        Messages messages = plugin.messages();
        var price = outcome.price();
        switch (shop.type()) {
            case SELL -> messages.send(owner, "shop.sold", Messages.p("player", player.getName()), Messages.p("amount", shop.amount()),
                    Messages.p("item", item), Messages.p("price", plugin.format(price.currency(), price.amount() - outcome.tax())),
                    Messages.p("tax", plugin.format(price.currency(), outcome.tax())));
            case BUY -> messages.send(owner, "shop.bought-from", Messages.p("player", player.getName()), Messages.p("amount", shop.amount()),
                    Messages.p("item", item), Messages.p("price", plugin.format(price.currency(), price.amount())));
            case BARTER -> messages.send(owner, "shop.bartered-with", Messages.p("player", player.getName()), Messages.p("amount", shop.amount()),
                    Messages.p("item", item), Messages.p("pay-amount", shop.payAmount()), Messages.p("pay-item", itemName(shop.payItem())));
        }
    }

    // ── protecting ─────────────────────────────────────────────────────────

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Shop shop = shops().atSign(block);
        if (shop == null) {
            shop = shops().atChest(block);
        }
        if (shop == null) {
            return;
        }
        Player player = event.getPlayer();
        if (shop.owner().equals(player.getUniqueId()) || player.hasPermission("geoeconomy.shop.admin")) {
            // Breaking the extra half of a double chest the owner added doesn't close the shop; only its sign or its own chest does.
            String broken = Shop.key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
            if (!broken.equals(shop.signKey()) && !broken.equals(shop.chestKey())) {
                return;
            }
            shops().remove(shop, player.getUniqueId().toString());
            plugin.messages().send(player, "shop.removed");
        } else {
            event.setCancelled(true);
            plugin.messages().send(player, "shop.protected");
        }
    }

    /** Stops someone placing a chest beside a shop chest to join it into a double chest they can open. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (!ShopService.isContainer(event.getBlockPlaced().getType())) {
            return;
        }
        Player player = event.getPlayer();
        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Shop shop = shops().atChest(event.getBlockPlaced().getRelative(face));
            if (shop != null && !shop.owner().equals(player.getUniqueId())) {
                event.setCancelled(true);
                plugin.messages().send(player, "shop.protected");
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isShopBlock);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isShopBlock);
    }

    /** Hoppers (and anything else that moves items) may not pull stock out of a shop. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMove(InventoryMoveItemEvent event) {
        Inventory source = event.getSource();
        if (source.getLocation() != null && shops().atChest(source.getLocation().getBlock()) != null) {
            event.setCancelled(true);
        }
    }

    /** However a shop chest is opened (not just by a click), only its owner or staff may look inside. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOpen(org.bukkit.event.inventory.InventoryOpenEvent event) {
        Inventory inventory = event.getInventory();
        if (inventory.getLocation() == null || !(inventory.getHolder(false) instanceof org.bukkit.block.Container
                || inventory.getHolder(false) instanceof org.bukkit.block.DoubleChest)) {
            return;
        }
        Shop shop = shops().atChest(inventory.getLocation().getBlock());
        if (shop != null && !shop.owner().equals(event.getPlayer().getUniqueId()) && !event.getPlayer().hasPermission("geoeconomy.shop.admin")) {
            event.setCancelled(true);
        }
    }

    private boolean isShopBlock(Block block) {
        return block.getType() != Material.AIR && (shops().atSign(block) != null || shops().atChest(block) != null);
    }
}
