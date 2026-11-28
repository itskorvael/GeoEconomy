package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Money;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/** Small helpers shared by the command trees. */
final class Cmd {

    private Cmd() {
    }

    /**
     * The line under a paged chat list: "« Previous  page 2/5  Next »", each arrow a click that runs the same command for the next page.
     * {@code command} is everything before the page number (for example {@code /currency ledger gold}). Nothing is sent for a single page.
     */
    static void pager(GeoEconomyPlugin plugin, org.bukkit.command.CommandSender to, String command, int shown, int pages) {
        if (pages <= 1) {
            return;
        }
        var messages = plugin.messages();
        Component prev = shown > 1
                ? messages.get("generic.page-prev").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand(command + " " + (shown - 1)))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(messages.get("generic.page-prev-hover", io.github.itskorvael.geoeconomy.config.Messages.p("page", shown - 1))))
                : messages.get("generic.page-prev-off");
        Component next = shown < pages
                ? messages.get("generic.page-next").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand(command + " " + (shown + 1)))
                        .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(messages.get("generic.page-next-hover", io.github.itskorvael.geoeconomy.config.Messages.p("page", shown + 1))))
                : messages.get("generic.page-next-off");
        to.sendMessage(Component.empty().append(prev)
                .append(messages.get("generic.page-of", io.github.itskorvael.geoeconomy.config.Messages.p("page", shown), io.github.itskorvael.geoeconomy.config.Messages.p("pages", pages)))
                .append(next));
    }

    static Predicate<CommandSourceStack> perm(String permission) {
        return source -> source.getSender().hasPermission(permission);
    }

    static @Nullable Player player(CommandContext<CommandSourceStack> ctx) {
        return ctx.getSource().getSender() instanceof Player player ? player : null;
    }

    /** An online player, or an offline one the server has seen before. Never does a network lookup. */
    static @Nullable OfflinePlayer resolve(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return online;
        }
        return Bukkit.getOfflinePlayerIfCached(name);
    }

    /** The typed amount in minor units (rounded down), or -1 if it isn't a usable amount. */
    static long amount(double typed) {
        if (!Money.isUsable(typed)) {
            return -1;
        }
        return Money.toMinorDown(typed);
    }

    static CompletableFuture<Suggestions> suggestPlayers(CommandContext<CommandSourceStack> ctx,
                                                         SuggestionsBuilder builder) {
        List<String> names = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            names.add(player.getName());
        }
        return suggestEach(builder, names);
    }

    static CompletableFuture<Suggestions> suggestCurrencies(GeoEconomyPlugin plugin, SuggestionsBuilder builder) {
        List<String> names = new ArrayList<>();
        for (Currency currency : plugin.ledger().currencies()) {
            names.add(currency.name());
        }
        return suggestEach(builder, names);
    }

    static CompletableFuture<Suggestions> suggestEach(SuggestionsBuilder builder, Collection<String> options) {
        String prefix = builder.getRemainingLowerCase();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                builder.suggest(option);
            }
        }
        return builder.buildFuture();
    }

    // ── suggestions for the arguments that are not a player or a currency ──

    /** The currency typed so far in an argument of this name, or null if it is not typed yet or not a currency. */
    static @Nullable Currency typedCurrency(GeoEconomyPlugin plugin, CommandContext<?> ctx, String argument) {
        try {
            String input = ctx.getArgument(argument, String.class);
            return plugin.ledger().resolve(input).flatMap(id -> plugin.ledger().currency(id)).orElse(null);
        } catch (IllegalArgumentException notTypedYet) {
            return null;
        }
    }

    /** Percent values up to a cap given in hundredths of a percent (basis points). */
    static CompletableFuture<Suggestions> suggestPercents(SuggestionsBuilder builder, int maxBps, double... candidates) {
        List<String> options = new ArrayList<>();
        for (double candidate : candidates) {
            if (candidate * 100 <= maxBps) {
                options.add(percentText(candidate));
            }
        }
        String cap = percentText(maxBps / 100.0);
        if (!options.contains(cap)) {
            options.add(cap);
        }
        return suggestEach(builder, options);
    }

    private static String percentText(double percent) {
        return new java.math.BigDecimal(percent).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** Whole numbers, for days and the like, up to a limit. */
    static CompletableFuture<Suggestions> suggestWhole(SuggestionsBuilder builder, int max, int... candidates) {
        List<String> options = new ArrayList<>();
        for (int candidate : candidates) {
            if (candidate <= max) {
                options.add(Integer.toString(candidate));
            }
        }
        if (options.isEmpty()) {
            options.add(Integer.toString(max));
        }
        return suggestEach(builder, options);
    }

    /** Page numbers 1..last for a list with {@code items} entries of {@code perPage} to a page; always at least page 1. */
    static CompletableFuture<Suggestions> suggestPages(SuggestionsBuilder builder, int items, int perPage) {
        int pages = Math.max(1, (items + perPage - 1) / perPage);
        List<String> options = new ArrayList<>();
        for (int page = 1; page <= Math.min(pages, 50); page++) {
            options.add(Integer.toString(page));
        }
        return suggestEach(builder, options);
    }

    /** Ids (of loans, requests) as numbers. */
    static CompletableFuture<Suggestions> suggestIds(SuggestionsBuilder builder, Collection<Long> ids) {
        List<String> options = new ArrayList<>();
        for (long id : ids) {
            options.add(Long.toString(id));
        }
        return suggestEach(builder, options);
    }

    /** {@code +3.2%} in green, {@code -1.0%} in red, {@code --} when there is nothing to compare with. */
    static Component change(OptionalDouble change) {
        if (change.isEmpty()) {
            return Component.text("--", NamedTextColor.GRAY);
        }
        double value = change.getAsDouble();
        String text = String.format(Locale.ROOT, "%+.1f%%", value);
        return Component.text(text, value >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED);
    }
}
