package io.github.itskorvael.geoeconomy.shop;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * A chest shop: a wall sign on a container.
 *
 * <ul>
 *   <li>SELL: the chest's stock is sold {@code amount} at a time for money.</li>
 *   <li>BUY: the owner pays money for {@code amount} of {@code item} and the chest collects them.</li>
 *   <li>BARTER: {@code amount} of {@code item} from the chest is swapped for {@code payAmount} of {@code payItem}.</li>
 * </ul>
 *
 * <p>A SELL or BUY shop can list two prices in two different currencies; the customer pays (or is paid) in
 * the first one they can afford, and sneaking prefers the second. {@code item} is a template: one of the item.
 */
public record Shop(long id, ShopType type, UUID owner, String world,
                   int signX, int signY, int signZ,
                   int chestX, int chestY, int chestZ,
                   ItemStack item, int amount,
                   long price, String currency, long price2, String currency2,
                   @Nullable ItemStack payItem, int payAmount) {

    /** An amount of one currency. */
    public record Price(String currency, long amount) {
    }

    /** The prices on offer, in the order the sign lists them (empty for a barter shop). */
    public List<Price> prices() {
        if (type == ShopType.BARTER || currency.isEmpty()) {
            return List.of();
        }
        return price2 > 0 && !currency2.isEmpty()
                ? List.of(new Price(currency, price), new Price(currency2, price2))
                : List.of(new Price(currency, price));
    }

    static String key(String world, int x, int y, int z) {
        return world + ":" + x + "," + y + "," + z;
    }

    String signKey() {
        return key(world, signX, signY, signZ);
    }

    String chestKey() {
        return key(world, chestX, chestY, chestZ);
    }
}
