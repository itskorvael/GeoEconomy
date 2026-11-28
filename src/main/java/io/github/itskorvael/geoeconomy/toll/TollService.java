package io.github.itskorvael.geoeconomy.toll;

import io.github.itskorvael.geoeconomy.storage.Storage;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.HangingSign;
import org.bukkit.block.data.type.WallHangingSign;
import org.bukkit.block.data.type.WallSign;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** The toll signs on the server, kept in memory and saved to the database. */
public final class TollService {

    private final Storage storage;
    private final Logger logger;
    private final Map<String, Toll> bySign = new HashMap<>();
    private final Map<String, Toll> byGate = new HashMap<>();

    public TollService(Storage storage, Logger logger) {
        this.storage = storage;
        this.logger = logger;
    }

    public void load() {
        bySign.clear();
        byGate.clear();
        for (Toll toll : storage.query("SELECT world, sx, sy, sz, gx, gy, gz, owner, currency, amount, seconds FROM tolls",
                rs -> new Toll(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7),
                        UUID.fromString(rs.getString(8)), rs.getString(9), rs.getLong(10), rs.getInt(11)))) {
            index(toll);
        }
        logger.info(() -> "Loaded " + bySign.size() + " toll sign(s).");
    }

    private void index(Toll toll) {
        bySign.put(toll.signKey(), toll);
        byGate.put(toll.gateKey(), toll);
    }

    public @Nullable Toll atSign(Block block) {
        return bySign.get(Toll.key(block));
    }

    public @Nullable Toll atGate(Block block) {
        return byGate.get(Toll.key(block));
    }

    /** The toll whose gate is this block. A door is two blocks tall, so either half counts. */
    public @Nullable Toll gateAt(Block block) {
        Toll direct = atGate(block);
        if (direct != null) {
            return direct;
        }
        if (block.getBlockData() instanceof Door door) {
            Block other = block.getRelative(door.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN);
            if (other.getBlockData() instanceof Door) {
                return atGate(other);
            }
        }
        return null;
    }

    /** The block a sign hangs on (behind a wall sign, under a standing sign, above a ceiling sign), or null if it has none to protect. */
    static @Nullable Block supportOf(Block sign) {
        var data = sign.getBlockData();
        if (data instanceof WallSign wall) {
            return sign.getRelative(wall.getFacing().getOppositeFace());
        }
        if (data instanceof WallHangingSign) {
            return null;
        }
        return sign.getRelative(data instanceof HangingSign ? BlockFace.UP : BlockFace.DOWN);
    }

    /** The toll that would be undone if this block went: it holds up the toll's sign, or stands under the toll's door. */
    public @Nullable Toll supporting(Block block) {
        for (BlockFace face : new BlockFace[]{BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block next = block.getRelative(face);
            Toll sign = atSign(next);
            if (sign != null && block.equals(supportOf(next))) {
                return sign;
            }
            if (face == BlockFace.UP && next.getBlockData() instanceof Door door && door.getHalf() == Bisected.Half.BOTTOM) {
                Toll gate = gateAt(next);
                if (gate != null) {
                    return gate;
                }
            }
        }
        return null;
    }

    /** Everything that belongs to a toll: its sign, its gate (both halves of a door) and the blocks holding them up. */
    public @Nullable Toll covering(Block block) {
        Toll toll = atSign(block);
        if (toll == null) {
            toll = gateAt(block);
        }
        return toll != null ? toll : supporting(block);
    }

    public int countOf(UUID owner) {
        return (int) bySign.values().stream().filter(t -> t.owner().equals(owner)).count();
    }

    public Collection<Toll> all() {
        return List.copyOf(bySign.values());
    }

    public Toll add(Toll toll) {
        index(toll);
        storage.update("INSERT OR REPLACE INTO tolls(world, sx, sy, sz, gx, gy, gz, owner, currency, amount, seconds) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                toll.world(), toll.sx(), toll.sy(), toll.sz(), toll.gx(), toll.gy(), toll.gz(), toll.owner().toString(), toll.currency(), toll.amount(), toll.seconds());
        return toll;
    }

    public void remove(Toll toll) {
        bySign.remove(toll.signKey());
        byGate.remove(toll.gateKey());
        storage.update("DELETE FROM tolls WHERE world = ? AND sx = ? AND sy = ? AND sz = ?", toll.world(), toll.sx(), toll.sy(), toll.sz());
    }

    /** A removed currency closes the tolls that charged in it. Returns the removed tolls. */
    public List<Toll> currencyRemoved(String currency) {
        List<Toll> gone = new ArrayList<>();
        for (Toll toll : List.copyOf(bySign.values())) {
            if (toll.currency().equals(currency)) {
                remove(toll);
                gone.add(toll);
            }
        }
        return gone;
    }
}
