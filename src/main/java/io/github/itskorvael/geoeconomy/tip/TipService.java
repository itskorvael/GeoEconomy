package io.github.itskorvael.geoeconomy.tip;

import io.github.itskorvael.geoeconomy.storage.Storage;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** The tip jars on the server, kept in memory and saved to the database. */
public final class TipService {

    private final Storage storage;
    private final Logger logger;
    private final Map<String, Tip> bySign = new HashMap<>();
    private final Map<String, Tip> byChest = new HashMap<>();

    public TipService(Storage storage, Logger logger) {
        this.storage = storage;
        this.logger = logger;
    }

    public void load() {
        bySign.clear();
        byChest.clear();
        for (Tip tip : storage.query("SELECT world, sx, sy, sz, cx, cy, cz, owner, currency, amount, total, count FROM tips",
                rs -> new Tip(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7),
                        UUID.fromString(rs.getString(8)), rs.getString(9), rs.getLong(10), rs.getLong(11), rs.getInt(12)))) {
            index(tip);
        }
        logger.info(() -> "Loaded " + bySign.size() + " tip jar(s).");
    }

    private void index(Tip tip) {
        bySign.put(tip.signKey(), tip);
        byChest.put(tip.chestKey(), tip);
    }

    public @Nullable Tip atSign(Block block) {
        return bySign.get(Tip.key(block));
    }

    public @Nullable Tip atChest(Block block) {
        return byChest.get(Tip.key(block));
    }

    public int countOf(UUID owner) {
        return (int) bySign.values().stream().filter(t -> t.owner().equals(owner)).count();
    }

    public Collection<Tip> all() {
        return List.copyOf(bySign.values());
    }

    public Tip add(Tip tip) {
        index(tip);
        storage.update("INSERT OR REPLACE INTO tips(world, sx, sy, sz, cx, cy, cz, owner, currency, amount, total, count) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                tip.world(), tip.sx(), tip.sy(), tip.sz(), tip.cx(), tip.cy(), tip.cz(), tip.owner().toString(), tip.currency(), tip.amount(), tip.total(), tip.count());
        return tip;
    }

    /** Adds a tip to the running total and saves it. Returns the jar as it is now. */
    public Tip tipped(Tip tip, long amount) {
        Tip now = tip.with(tip.total() + (tip.anyCurrency() ? 0 : amount), tip.count() + 1);
        index(now);
        storage.update("UPDATE tips SET total = ?, count = ? WHERE world = ? AND sx = ? AND sy = ? AND sz = ?",
                now.total(), now.count(), now.world(), now.sx(), now.sy(), now.sz());
        return now;
    }

    public void remove(Tip tip) {
        bySign.remove(tip.signKey());
        byChest.remove(tip.chestKey());
        storage.update("DELETE FROM tips WHERE world = ? AND sx = ? AND sy = ? AND sz = ?", tip.world(), tip.sx(), tip.sy(), tip.sz());
    }

    /** A removed currency closes the jars that took it. */
    public List<Tip> currencyRemoved(String currency) {
        List<Tip> gone = new ArrayList<>();
        for (Tip tip : List.copyOf(bySign.values())) {
            if (tip.currency().equals(currency)) {
                remove(tip);
                gone.add(tip);
            }
        }
        return gone;
    }
}
