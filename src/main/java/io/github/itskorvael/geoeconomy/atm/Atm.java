package io.github.itskorvael.geoeconomy.atm;

import org.bukkit.block.Block;

import java.util.Locale;
import java.util.UUID;

/** A player-owned ATM: a sign on a decorative barrel. The owner earns {@code feeBps} on every withdrawal and bond bought there. */
public record Atm(String world, int sx, int sy, int sz, int bx, int by, int bz, UUID owner, int feeBps, int uses) {

    public static String key(String world, int x, int y, int z) {
        return world + ":" + x + "," + y + "," + z;
    }

    public static String key(Block block) {
        return key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    public String signKey() {
        return key(world, sx, sy, sz);
    }

    public String barrelKey() {
        return key(world, bx, by, bz);
    }

    public Atm withUses(int newUses) {
        return new Atm(world, sx, sy, sz, bx, by, bz, owner, feeBps, newUses);
    }

    public static String percent(int bps) {
        return bps % 100 == 0 ? bps / 100 + "%" : String.format(Locale.ROOT, "%.2f%%", bps / 100.0);
    }

    /** What this ATM charges for {@code amount}; the owner uses their own ATM free. */
    public long feeFor(UUID player, long amount) {
        if (feeBps <= 0 || owner.equals(player) || amount <= 0) {
            return 0;
        }
        return Math.max(1, amount * feeBps / 10_000); // never rounds down to nothing: even the smallest note pays 0.01
    }
}
