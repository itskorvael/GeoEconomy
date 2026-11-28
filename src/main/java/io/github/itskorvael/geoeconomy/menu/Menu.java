package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.NullMarked;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A chest GUI. It is its own {@link InventoryHolder}, which is how
 * {@link MenuListener} recognises our inventories and keeps players from taking
 * anything out of them. Each screen builds itself in {@link #render()}; a click
 * runs whatever action was registered on that slot.
 */
@NullMarked
public abstract class Menu implements InventoryHolder {

    protected final GeoEconomyPlugin plugin;
    protected final Player viewer;
    private final Inventory inventory;
    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
    private boolean dismissed;

    @SuppressWarnings("this-escape") // the inventory needs its holder, and the holder is this menu
    protected Menu(GeoEconomyPlugin plugin, Player viewer, int rows, Component title) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.inventory = Bukkit.createInventory(this, rows * 9, title);
    }

    /** Fills the inventory and registers click actions. Called again whenever the screen changes. */
    protected abstract void render();

    public final void open() {
        dismissed = false;
        refresh();
        if (!dismissed) {
            viewer.openInventory(inventory);
        }
    }

    /** Closes the screen from inside {@link #render()} (the thing it shows is gone); {@link #open()} then doesn't open it. */
    protected final void dismiss() {
        dismissed = true;
        viewer.closeInventory();
    }

    /** Rebuilds the screen in place (after a trade, say) so prices and balances are current. */
    protected final void refresh() {
        actions.clear();
        inventory.clear();
        render();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (inventory.getItem(slot) == null) {
                inventory.setItem(slot, Icons.filler(plugin));
            }
        }
    }

    /** Runs the action on a slot, if it has one. */
    public final void click(int slot, ClickType click) {
        Consumer<ClickType> action = actions.get(slot);
        if (action != null) {
            action.accept(click);
        }
    }

    protected final void set(int slot, ItemStack item, Consumer<ClickType> action) {
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    /** A display-only item. */
    protected final void set(int slot, ItemStack item) {
        inventory.setItem(slot, item);
    }

    public final Player viewer() {
        return viewer;
    }

    @Override
    public final Inventory getInventory() {
        return inventory;
    }
}
