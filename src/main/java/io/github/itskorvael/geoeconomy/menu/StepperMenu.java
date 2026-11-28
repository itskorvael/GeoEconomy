package io.github.itskorvael.geoeconomy.menu;

import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;

/**
 * Choose an amount of a currency with plus and minus buttons (0.10, 1, 10, 100 and 1,000; shift-click for ten times as much),
 * then confirm. The forms use it wherever a number has to be typed otherwise.
 */
public final class StepperMenu extends Menu {

    private static final long[] STEPS = {10, 100, 1_000, 10_000, 100_000};
    private static final int[] PLUS_SLOTS = {11, 12, 13, 14, 15};
    private static final int[] MINUS_SLOTS = {20, 21, 22, 23, 24};

    private final String currencyId;
    private final long min;
    private final long max;
    private final LongConsumer confirmed;
    private final LongFunction<List<Component>> detail;
    private final Runnable back;
    private long value;

    public StepperMenu(GeoEconomyPlugin plugin, Player viewer, Component title, String currencyId, long start, long min, long max,
                       LongFunction<List<Component>> detail, LongConsumer confirmed, Runnable back) {
        super(plugin, viewer, 4, title);
        this.currencyId = currencyId;
        this.min = Math.max(0, min);
        this.max = Math.max(this.min, max);
        this.value = Math.max(this.min, Math.min(this.max, start));
        this.detail = detail;
        this.confirmed = confirmed;
        this.back = back;
    }

    @Override
    protected void render() {
        Messages messages = plugin.messages();
        List<Component> lore = new ArrayList<>(detail.apply(value));
        set(4, Icons.item(Icons.forCurrency(plugin, currencyId), messages.get("menu.step-value-name", Messages.p("amount", plugin.format(currencyId, value))), lore));
        for (int i = 0; i < STEPS.length; i++) {
            long step = STEPS[i];
            set(PLUS_SLOTS[i], Icons.item(Material.LIME_STAINED_GLASS_PANE, messages.get("menu.step-plus", Messages.p("amount", plugin.format(currencyId, step))),
                    messages.getList("menu.step-shift-hint")), click -> move(step * (shift(click) ? 10 : 1)));
            set(MINUS_SLOTS[i], Icons.item(Material.RED_STAINED_GLASS_PANE, messages.get("menu.step-minus", Messages.p("amount", plugin.format(currencyId, step))),
                    messages.getList("menu.step-shift-hint")), click -> move(-step * (shift(click) ? 10 : 1)));
        }
        set(17, Icons.item(Material.GOLD_BLOCK, messages.get("menu.step-max", Messages.p("amount", plugin.format(currencyId, max)))), click -> {
            value = max;
            refresh();
        });
        set(26, Icons.item(Material.IRON_BLOCK, messages.get("menu.step-min", Messages.p("amount", plugin.format(currencyId, min)))), click -> {
            value = min;
            refresh();
        });
        if (value >= Math.max(1, min) && value <= max) {
            set(31, Icons.item(Material.EMERALD_BLOCK, messages.get("menu.step-confirm")), click -> confirmed.accept(value));
        } else {
            set(31, Icons.item(Material.GRAY_STAINED_GLASS_PANE, messages.get("menu.step-confirm-bad"),
                    List.of(messages.get("menu.step-confirm-range", Messages.p("min", plugin.format(currencyId, Math.max(1, min))), Messages.p("max", plugin.format(currencyId, max))))));
        }
        set(35, Icons.item(Material.BARRIER, messages.get("menu.back")), click -> back.run());
    }

    private static boolean shift(ClickType click) {
        return click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;
    }

    private void move(long delta) {
        value = Math.max(min, Math.min(max, value + delta));
        refresh();
    }
}
