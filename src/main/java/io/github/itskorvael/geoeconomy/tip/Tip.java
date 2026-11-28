package io.github.itskorvael.geoeconomy.tip;

import org.bukkit.block.Block;

import java.util.UUID;

/**
 * A tip jar: a sign on a decorative chest. {@code currency} is empty for "any currency"; {@code amount} is 0 when the tipper gives
 * the whole note. {@code total} and {@code count} are what it has taken in (the total only counts one currency, so with "any" the
 * sign shows the count).
 */
public record Tip(String world, int sx, int sy, int sz, int cx, int cy, int cz, UUID owner, String currency, long amount, long total, int count) {

    public static String key(String world, int x, int y, int z) {
        return world + ":" + x + "," + y + "," + z;
    }

    public static String key(Block block) {
        return key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    public String signKey() {
        return key(world, sx, sy, sz);
    }

    public String chestKey() {
        return key(world, cx, cy, cz);
    }

    public Tip with(long newTotal, int newCount) {
        return new Tip(world, sx, sy, sz, cx, cy, cz, owner, currency, amount, newTotal, newCount);
    }

    public boolean anyCurrency() {
        return currency.isEmpty();
    }
}
