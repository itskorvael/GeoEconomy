package io.github.itskorvael.geoeconomy.toll;

import org.bukkit.Location;
import org.bukkit.block.Block;

import java.util.UUID;

/** A toll sign and the gate (door, fence gate or trapdoor) it opens, in one world. */
public record Toll(String world, int sx, int sy, int sz, int gx, int gy, int gz, UUID owner, String currency, long amount, int seconds) {

    public static String key(String world, int x, int y, int z) {
        return world + ":" + x + "," + y + "," + z;
    }

    public static String key(Block block) {
        return key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    public String signKey() {
        return key(world, sx, sy, sz);
    }

    public String gateKey() {
        return key(world, gx, gy, gz);
    }

    public boolean isGate(Location at) {
        return at.getWorld() != null && at.getWorld().getName().equals(world) && at.getBlockX() == gx && at.getBlockY() == gy && at.getBlockZ() == gz;
    }
}
