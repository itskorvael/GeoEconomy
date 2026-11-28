package io.github.itskorvael.geoeconomy.shop;

import io.github.itskorvael.geoeconomy.cash.CashService;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.storage.Storage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Sign-on-a-chest shops: selling for money, buying for money, and swapping items. Each shop picks its own
 * currency (or two), so a server can run shops in every currency at once. Money moves through {@link Ledger}
 * (so an issuer's tax on shop sales is applied) in the same step as the items change hands, and if any part
 * fails nothing changes.
 */
public final class ShopService {

    public enum Purchase {
        OK, OWN_SHOP, OUT_OF_STOCK, NO_ROOM, INSUFFICIENT, LACKS_ITEMS, SHOP_FULL, OWNER_BROKE, BROKEN,
        /** Paying with a banknote: no note in hand, a worthless one, a savings bond, the wrong currency, or too little. */
        NEED_NOTE, WORTHLESS, IS_A_BOND, WRONG_CURRENCY, TOO_LITTLE
    }

    /**
     * The result of using a shop: the price actually used (null for barter or a failure), the tax paid, and, when a banknote was
     * involved, the note the player now gets (change from a purchase, or the payout from selling to a shop).
     */
    public record Outcome(Purchase result, Shop.@Nullable Price price, long tax, CashService.@Nullable Note note) {
        public Outcome(Purchase result, Shop.@Nullable Price price, long tax) {
            this(result, price, tax, null);
        }

        static Outcome of(Purchase result) {
            return new Outcome(result, null, 0, null);
        }
    }

    private final Storage storage;
    private final Ledger ledger;
    private final Logger logger;
    private final Map<Long, Shop> shops = new HashMap<>();
    private final Map<String, Shop> bySign = new HashMap<>();
    private final Map<String, Shop> byChest = new HashMap<>();

    public ShopService(Storage storage, Ledger ledger, Logger logger) {
        this.storage = storage;
        this.ledger = ledger;
        this.logger = logger;
    }

    public void load() {
        shops.clear();
        bySign.clear();
        byChest.clear();
        for (Shop shop : storage.query("SELECT * FROM shops", rs -> {
            String pay = rs.getString("pay_item");
            return new Shop(rs.getLong("id"), ShopType.valueOf(rs.getString("type")), UUID.fromString(rs.getString("owner")),
                    rs.getString("world"),
                    rs.getInt("sign_x"), rs.getInt("sign_y"), rs.getInt("sign_z"),
                    rs.getInt("chest_x"), rs.getInt("chest_y"), rs.getInt("chest_z"),
                    decode(rs.getString("item")), rs.getInt("amount"),
                    rs.getLong("price"), rs.getString("currency"), rs.getLong("price2"), rs.getString("currency2"),
                    pay.isEmpty() ? null : decode(pay), rs.getInt("pay_amount"));
        })) {
            register(shop);
        }
        logger.info(() -> "Loaded " + shops.size() + " shop(s).");
    }

    private static ItemStack decode(String encoded) {
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(encoded));
    }

    private static String encode(ItemStack item) {
        ItemStack one = item.clone();
        one.setAmount(1);
        return Base64.getEncoder().encodeToString(one.serializeAsBytes());
    }

    // ── registry ───────────────────────────────────────────────────────────

    public Collection<Shop> all() {
        return List.copyOf(shops.values());
    }

    public List<Shop> ownedBy(UUID owner) {
        List<Shop> list = new ArrayList<>();
        for (Shop shop : shops.values()) {
            if (shop.owner().equals(owner)) {
                list.add(shop);
            }
        }
        return list;
    }

    public @Nullable Shop atSign(Block block) {
        return bySign.get(Shop.key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
    }

    /** The shop whose chest is this block, counting both halves of a double chest. */
    public @Nullable Shop atChest(Block block) {
        Shop direct = byChest.get(Shop.key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ()));
        if (direct != null) {
            return direct;
        }
        if ((block.getType() == Material.CHEST || block.getType() == Material.TRAPPED_CHEST)
                && block.getState() instanceof Chest chest && chest.getInventory().getHolder() instanceof DoubleChest double_) {
            for (InventoryHolder half : new InventoryHolder[]{double_.getLeftSide(), double_.getRightSide()}) {
                if (half instanceof Chest c) {
                    Shop shop = byChest.get(Shop.key(c.getWorld().getName(), c.getX(), c.getY(), c.getZ()));
                    if (shop != null) {
                        return shop;
                    }
                }
            }
        }
        return null;
    }

    /** True for the blocks a shop may sit on. */
    public static boolean isContainer(Material type) {
        return type == Material.CHEST || type == Material.TRAPPED_CHEST || type == Material.BARREL;
    }

    public Shop add(ShopType type, UUID owner, Block sign, Block chest, ItemStack template, int amount,
                    List<Shop.Price> prices, @Nullable ItemStack payItem, int payAmount) {
        Shop.Price first = prices.isEmpty() ? new Shop.Price("", 0) : prices.get(0);
        Shop.Price second = prices.size() > 1 ? prices.get(1) : new Shop.Price("", 0);
        ItemStack one = template.clone();
        one.setAmount(1);
        ItemStack pay = payItem == null ? null : payItem.clone();
        if (pay != null) {
            pay.setAmount(1);
        }
        long id = storage.insert("""
                INSERT INTO shops(type, owner, world, sign_x, sign_y, sign_z, chest_x, chest_y, chest_z, item, amount,
                                  price, currency, price2, currency2, pay_item, pay_amount)
                VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                type.name(), owner.toString(), sign.getWorld().getName(), sign.getX(), sign.getY(), sign.getZ(),
                chest.getX(), chest.getY(), chest.getZ(), encode(one), amount,
                first.amount(), first.currency(), second.amount(), second.currency(),
                pay == null ? "" : encode(pay), payAmount);
        Shop shop = new Shop(id, type, owner, sign.getWorld().getName(), sign.getX(), sign.getY(), sign.getZ(),
                chest.getX(), chest.getY(), chest.getZ(), one, amount, first.amount(), first.currency(),
                second.amount(), second.currency(), pay, payAmount);
        register(shop);
        storage.audit("SHOP_CREATE", owner.toString(), "shop " + id + " " + type + " " + amount + " x " + one.getType());
        return shop;
    }

    public void remove(Shop shop, String actor) {
        shops.remove(shop.id());
        bySign.remove(shop.signKey());
        byChest.remove(shop.chestKey());
        storage.update("DELETE FROM shops WHERE id = ?", shop.id());
        storage.audit("SHOP_REMOVE", actor, "shop " + shop.id());
    }

    /** What happened to shops when a currency was removed. */
    public record Fallout(int closed, int repriced) {
    }

    /** How many shops list a price in the currency. */
    public int pricedIn(String currency) {
        int count = 0;
        for (Shop shop : shops.values()) {
            if (shop.prices().stream().anyMatch(p -> p.currency().equals(currency))) {
                count++;
            }
        }
        return count;
    }

    /**
     * A currency was removed. A shop that also listed a price in another currency keeps that one; a shop that only
     * priced in the removed one is closed (its chest and stock are untouched, it is just no longer a shop).
     */
    public Fallout currencyRemoved(String currency) {
        int closed = 0;
        int repriced = 0;
        for (Shop shop : List.copyOf(shops.values())) {
            List<Shop.Price> left = shop.prices().stream().filter(p -> !p.currency().equals(currency)).toList();
            if (left.size() == shop.prices().size()) {
                continue;
            }
            if (left.isEmpty()) {
                remove(shop, "currency " + currency + " removed");
                writeSign(shop, "[Closed]", "currency removed", "", "");
                closed++;
            } else {
                Shop.Price keep = left.get(0);
                Shop updated = new Shop(shop.id(), shop.type(), shop.owner(), shop.world(), shop.signX(), shop.signY(), shop.signZ(),
                        shop.chestX(), shop.chestY(), shop.chestZ(), shop.item(), shop.amount(), keep.amount(), keep.currency(), 0, "",
                        shop.payItem(), shop.payAmount());
                storage.update("UPDATE shops SET price = ?, currency = ?, price2 = 0, currency2 = '' WHERE id = ?", keep.amount(), keep.currency(), shop.id());
                register(updated);
                String owner = Bukkit.getOfflinePlayer(shop.owner()).getName();
                writeSign(updated, null, null, io.github.itskorvael.geoeconomy.ledger.Money.plain(keep.amount()) + " "
                        + ledger.currency(keep.currency()).map(c -> c.symbol()).orElse("?"), owner == null ? "" : owner);
                repriced++;
            }
        }
        return new Fallout(closed, repriced);
    }

    /** Rewrites lines of a shop's sign; a null title/first line leaves that line as it is. */
    private void writeSign(Shop shop, @Nullable String title, @Nullable String line1, String line2, String line3) {
        var world = Bukkit.getWorld(shop.world());
        if (world == null) {
            return;
        }
        if (world.getBlockAt(shop.signX(), shop.signY(), shop.signZ()).getState() instanceof org.bukkit.block.Sign sign) {
            var side = sign.getSide(org.bukkit.block.sign.Side.FRONT);
            if (title != null) {
                side.line(0, net.kyori.adventure.text.Component.text(title, net.kyori.adventure.text.format.NamedTextColor.GRAY));
            }
            if (line1 != null) {
                side.line(1, net.kyori.adventure.text.Component.text(line1));
            }
            side.line(2, net.kyori.adventure.text.Component.text(line2, net.kyori.adventure.text.format.NamedTextColor.DARK_BLUE));
            side.line(3, net.kyori.adventure.text.Component.text(line3));
            sign.update();
        }
    }

    private void register(Shop shop) {
        shops.put(shop.id(), shop);
        bySign.put(shop.signKey(), shop);
        byChest.put(shop.chestKey(), shop);
    }

    // ── using a shop ───────────────────────────────────────────────────────

    /**
     * What happens when {@code player} uses the shop, whatever kind it is. {@code inventory} is the player's
     * own inventory; {@code preferSecond} (sneaking) tries a shop's second price first.
     */
    public Outcome use(UUID player, Inventory inventory, Shop shop, boolean preferSecond) {
        if (player.equals(shop.owner())) {
            return Outcome.of(Purchase.OWN_SHOP);
        }
        var world = Bukkit.getWorld(shop.world());
        if (world == null || !(world.getBlockAt(shop.chestX(), shop.chestY(), shop.chestZ()).getState() instanceof Container container)) {
            return Outcome.of(Purchase.BROKEN);
        }
        Inventory chest = container.getInventory();
        return switch (shop.type()) {
            case SELL -> sell(player, inventory, chest, shop, preferSecond);
            case BUY -> buy(player, inventory, chest, shop, preferSecond);
            case BARTER -> barter(player, inventory, chest, shop);
        };
    }

    /**
     * As {@link #use}, but money moves as banknotes: a customer of a {@code [Shop]} pays with the note they hold ({@code serial}; the
     * note's currency picks the price, change comes back as a new note), and a seller to a {@code [Buy]} shop is paid with a new note
     * made from the owner's wallet. The caller takes the spent note from the player's hand and hands over {@link Outcome#note()}.
     */
    public Outcome useWithNotes(UUID player, Inventory inventory, Shop shop, CashService cash, @Nullable String serial, boolean preferSecond) {
        if (shop.type() == ShopType.BARTER) {
            return use(player, inventory, shop, preferSecond);
        }
        if (player.equals(shop.owner())) {
            return Outcome.of(Purchase.OWN_SHOP);
        }
        var world = Bukkit.getWorld(shop.world());
        if (world == null || !(world.getBlockAt(shop.chestX(), shop.chestY(), shop.chestZ()).getState() instanceof Container container)) {
            return Outcome.of(Purchase.BROKEN);
        }
        Inventory chest = container.getInventory();
        return shop.type() == ShopType.SELL ? sellForNote(player, inventory, chest, shop, cash, serial) : buyForNote(player, inventory, chest, shop, cash, preferSecond);
    }

    private Outcome sellForNote(UUID customer, Inventory inventory, Inventory chest, Shop shop, CashService cash, @Nullable String serial) {
        if (count(chest, shop.item()) < shop.amount()) {
            return Outcome.of(Purchase.OUT_OF_STOCK);
        }
        if (!fits(inventory, shop.item(), shop.amount())) {
            return Outcome.of(Purchase.NO_ROOM);
        }
        if (serial == null) {
            return Outcome.of(Purchase.NEED_NOTE);
        }
        CashService.Entry entry = cash.peek(serial);
        if (entry == null) {
            return Outcome.of(Purchase.WORTHLESS);
        }
        if (entry.maturesAt() > 0) {
            return Outcome.of(Purchase.IS_A_BOND);
        }
        Shop.Price price = shop.prices().stream().filter(p -> p.currency().equals(entry.currency())).findFirst().orElse(null);
        if (price == null) {
            return Outcome.of(Purchase.WRONG_CURRENCY);
        }
        if (entry.amount() < price.amount()) {
            return new Outcome(Purchase.TOO_LITTLE, price, 0, null);
        }
        ItemStack take = shop.item().clone();
        take.setAmount(shop.amount());
        if (!chest.removeItem(take).isEmpty()) {
            return Outcome.of(Purchase.OUT_OF_STOCK);
        }
        CashService.ShopPayment paid = cash.payShop(shop.owner(), serial, price.currency(), price.amount());
        if (paid.result() != CashService.Result.OK) {
            chest.addItem(take); // nothing was paid, so the stock goes back
            return Outcome.of(paid.result() == CashService.Result.IS_A_BOND ? Purchase.IS_A_BOND : Purchase.WORTHLESS);
        }
        ItemStack give = shop.item().clone();
        give.setAmount(shop.amount());
        inventory.addItem(give);
        storage.audit("SHOP_SELL", customer.toString(), "shop " + shop.id() + " " + shop.amount() + " x " + shop.item().getType()
                + " for " + price.amount() + " " + price.currency() + " (banknote)");
        return new Outcome(Purchase.OK, price, paid.tax(), paid.note());
    }

    private Outcome buyForNote(UUID seller, Inventory inventory, Inventory chest, Shop shop, CashService cash, boolean preferSecond) {
        if (count(inventory, shop.item()) < shop.amount()) {
            return Outcome.of(Purchase.LACKS_ITEMS);
        }
        if (!fits(chest, shop.item(), shop.amount())) {
            return Outcome.of(Purchase.SHOP_FULL);
        }
        Shop.Price price = choose(shop, shop.owner(), preferSecond);
        if (price == null) {
            return Outcome.of(Purchase.OWNER_BROKE);
        }
        ItemStack take = shop.item().clone();
        take.setAmount(shop.amount());
        if (!inventory.removeItem(take).isEmpty()) {
            return Outcome.of(Purchase.LACKS_ITEMS);
        }
        chest.addItem(take.clone());
        CashService.ShopPayment paid = cash.payoutNote(shop.owner(), price.currency(), price.amount());
        if (paid.result() != CashService.Result.OK) {
            chest.removeItem(take);
            inventory.addItem(take);
            return Outcome.of(Purchase.OWNER_BROKE);
        }
        storage.audit("SHOP_BUY", seller.toString(), "shop " + shop.id() + " " + shop.amount() + " x " + shop.item().getType()
                + " for " + price.amount() + " " + price.currency() + " (banknote)");
        return new Outcome(Purchase.OK, price, paid.tax(), paid.note());
    }

    /** SELL shop: the customer pays the owner and receives items from the chest. */
    private Outcome sell(UUID customer, Inventory inventory, Inventory chest, Shop shop, boolean preferSecond) {
        if (count(chest, shop.item()) < shop.amount()) {
            return Outcome.of(Purchase.OUT_OF_STOCK);
        }
        if (!fits(inventory, shop.item(), shop.amount())) {
            return Outcome.of(Purchase.NO_ROOM);
        }
        Shop.Price price = choose(shop, customer, preferSecond);
        if (price == null) {
            return Outcome.of(Purchase.INSUFFICIENT);
        }
        Ledger.Sale sale = ledger.sale(customer, shop.owner(), price.currency(), price.amount());
        if (sale.result() != Ledger.TransferResult.OK) {
            return Outcome.of(Purchase.INSUFFICIENT);
        }
        ItemStack take = shop.item().clone();
        take.setAmount(shop.amount());
        if (!chest.removeItem(take).isEmpty()) {
            // Can't happen after the count above (everything runs on the server thread). If it ever does,
            // refuse rather than leave the customer short-changed; the payment is returned.
            ledger.transfer(shop.owner(), customer, price.currency(), price.amount() - sale.tax());
            return Outcome.of(Purchase.OUT_OF_STOCK);
        }
        ItemStack give = shop.item().clone();
        give.setAmount(shop.amount());
        inventory.addItem(give);
        storage.audit("SHOP_SELL", customer.toString(), "shop " + shop.id() + " " + shop.amount() + " x " + shop.item().getType()
                + " for " + price.amount() + " " + price.currency());
        return new Outcome(Purchase.OK, price, sale.tax());
    }

    /** BUY shop: the player hands over items, the chest keeps them, and the owner pays the player. */
    private Outcome buy(UUID seller, Inventory inventory, Inventory chest, Shop shop, boolean preferSecond) {
        if (count(inventory, shop.item()) < shop.amount()) {
            return Outcome.of(Purchase.LACKS_ITEMS);
        }
        if (!fits(chest, shop.item(), shop.amount())) {
            return Outcome.of(Purchase.SHOP_FULL);
        }
        Shop.Price price = choose(shop, shop.owner(), preferSecond);
        if (price == null) {
            return Outcome.of(Purchase.OWNER_BROKE);
        }
        Ledger.Sale sale = ledger.sale(shop.owner(), seller, price.currency(), price.amount());
        if (sale.result() != Ledger.TransferResult.OK) {
            return Outcome.of(Purchase.OWNER_BROKE);
        }
        ItemStack take = shop.item().clone();
        take.setAmount(shop.amount());
        if (!inventory.removeItem(take).isEmpty()) {
            ledger.transfer(seller, shop.owner(), price.currency(), price.amount() - sale.tax());
            return Outcome.of(Purchase.LACKS_ITEMS);
        }
        ItemStack give = shop.item().clone();
        give.setAmount(shop.amount());
        chest.addItem(give);
        storage.audit("SHOP_BUY", seller.toString(), "shop " + shop.id() + " " + shop.amount() + " x " + shop.item().getType()
                + " for " + price.amount() + " " + price.currency());
        return new Outcome(Purchase.OK, price, sale.tax());
    }

    /** BARTER shop: items swap both ways; if any step can't happen everything is put back. */
    private Outcome barter(UUID customer, Inventory inventory, Inventory chest, Shop shop) {
        ItemStack payItem = shop.payItem();
        if (payItem == null || shop.payAmount() <= 0) {
            return Outcome.of(Purchase.BROKEN);
        }
        if (count(chest, shop.item()) < shop.amount()) {
            return Outcome.of(Purchase.OUT_OF_STOCK);
        }
        if (count(inventory, payItem) < shop.payAmount()) {
            return Outcome.of(Purchase.LACKS_ITEMS);
        }
        ItemStack stockOut = shop.item().clone();
        stockOut.setAmount(shop.amount());
        ItemStack payOut = payItem.clone();
        payOut.setAmount(shop.payAmount());

        chest.removeItem(stockOut);
        if (!fits(chest, payItem, shop.payAmount())) {
            chest.addItem(stockOut);
            return Outcome.of(Purchase.SHOP_FULL);
        }
        inventory.removeItem(payOut);
        if (!fits(inventory, shop.item(), shop.amount())) {
            inventory.addItem(payOut);
            chest.addItem(stockOut);
            return Outcome.of(Purchase.NO_ROOM);
        }
        chest.addItem(payOut);
        inventory.addItem(stockOut);
        storage.audit("SHOP_BARTER", customer.toString(), "shop " + shop.id() + " " + shop.amount() + " x " + shop.item().getType()
                + " for " + shop.payAmount() + " x " + payItem.getType());
        return new Outcome(Purchase.OK, null, 0);
    }

    /** The first listed price {@code payer} can afford (reversed order if {@code preferSecond}), or null. */
    private Shop.@Nullable Price choose(Shop shop, UUID payer, boolean preferSecond) {
        List<Shop.Price> prices = new ArrayList<>(shop.prices());
        if (preferSecond && prices.size() > 1) {
            java.util.Collections.reverse(prices);
        }
        for (Shop.Price price : prices) {
            if (ledger.balance(payer, price.currency()) >= price.amount()) {
                return price;
            }
        }
        return null;
    }

    /** How many of {@code template} are in the inventory. */
    public static int count(Inventory inventory, ItemStack template) {
        int total = 0;
        for (ItemStack stack : inventory.getContents()) {
            if (stack != null && stack.isSimilar(template)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    /** True if {@code amount} of {@code template} would fit in the inventory's storage slots. */
    public static boolean fits(Inventory inventory, ItemStack template, int amount) {
        int room = 0;
        int max = template.getMaxStackSize();
        for (ItemStack stack : inventory.getStorageContents()) {
            if (stack == null || stack.getType().isAir()) {
                room += max;
            } else if (stack.isSimilar(template)) {
                room += Math.max(0, max - stack.getAmount());
            }
            if (room >= amount) {
                return true;
            }
        }
        return false;
    }
}
