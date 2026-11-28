package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.loan.Loan;
import io.github.itskorvael.geoeconomy.loan.LoanReport;
import io.github.itskorvael.geoeconomy.loan.LoanService;
import io.github.itskorvael.geoeconomy.loan.LoanView;
import io.github.itskorvael.geoeconomy.menu.LoansMenu;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * <pre>
 *   /loan                                   the loans menu
 *   /loan offer &lt;amount&gt; &lt;currency&gt; &lt;interest%&gt; &lt;days&gt; [to &lt;player&gt;] [collateral &lt;amount&gt; &lt;currency&gt;]
 *   /loan list [page]                       offers you can take
 *   /loan mine                              your loans and offers
 *   /loan info &lt;id&gt;
 *   /loan accept &lt;id&gt;                       take an offer
 *   /loan repay &lt;id&gt; [amount]               pay back (everything you can, if you give no amount)
 *   /loan cancel &lt;id&gt;                       take back an offer nobody accepted
 *   /loan forgive &lt;id&gt;                      write off what you are still owed
 * </pre>
 */
public final class LoanCommand {

    private static final String PERM = "geoeconomy.loan";
    private static final int PAGE_SIZE = 8;

    private LoanCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        ArgumentBuilder<CommandSourceStack, ?> days = Commands.argument("days", IntegerArgumentType.integer(1))
                .suggests((ctx, b) -> Cmd.suggestWhole(b, plugin.settings().loans().maxDays(), 1, 3, 7, 14, 30, 60, 90))
                .executes(ctx -> offer(ctx, plugin, false, false))
                .then(Commands.literal("to")
                        .then(Commands.argument("to", StringArgumentType.word()).suggests(Cmd::suggestPlayers)
                                .executes(ctx -> offer(ctx, plugin, true, false))
                                .then(Commands.literal("collateral")
                                        .then(Commands.argument("collateral-amount", DoubleArgumentType.doubleArg(0))
                                                .then(Commands.argument("collateral-currency", new CurrencyArgument())
                                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                                        .executes(ctx -> offer(ctx, plugin, true, true)))))))
                .then(Commands.literal("collateral")
                        .then(Commands.argument("collateral-amount", DoubleArgumentType.doubleArg(0))
                                .then(Commands.argument("collateral-currency", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .executes(ctx -> offer(ctx, plugin, false, true)))));

        return Commands.literal("loan")
                .requires(Cmd.perm(PERM))
                .executes(ctx -> menu(ctx, plugin))
                .then(Commands.literal("offer")
                        .executes(ctx -> offerMenu(ctx, plugin))
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                .then(Commands.argument("currency", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .then(Commands.argument("interest", DoubleArgumentType.doubleArg(0))
                                                .suggests((ctx, b) -> Cmd.suggestPercents(b, plugin.settings().loans().maxInterestBps(), 0, 1, 2, 5, 10, 20, 50, 100))
                                                .then(days)))))
                .then(Commands.literal("list").executes(ctx -> list(ctx, plugin, 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .suggests((ctx, b) -> {
                                    Player player = Cmd.player(ctx);
                                    return Cmd.suggestPages(b, player == null ? 0 : plugin.loans().offersFor(player.getUniqueId()).size(), PAGE_SIZE);
                                })
                                .executes(ctx -> list(ctx, plugin, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("mine").executes(ctx -> mine(ctx, plugin)))
                .then(Commands.literal("info").then(id(plugin, (loan, me) -> true).executes(ctx -> info(ctx, plugin))))
                .then(Commands.literal("accept").then(id(plugin, (loan, me) -> loan.status() == Loan.Status.OFFER && !loan.lender().equals(me))
                        .executes(ctx -> accept(ctx, plugin))))
                .then(Commands.literal("repay").then(id(plugin, (loan, me) -> loan.status() == Loan.Status.ACTIVE && me.equals(loan.borrower()))
                        .executes(ctx -> repay(ctx, plugin, false))
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                .executes(ctx -> repay(ctx, plugin, true)))))
                .then(Commands.literal("cancel").then(id(plugin, (loan, me) -> loan.status() == Loan.Status.OFFER && loan.lender().equals(me))
                        .executes(ctx -> cancel(ctx, plugin))))
                .then(Commands.literal("forgive").then(id(plugin, (loan, me) -> loan.status() == Loan.Status.ACTIVE && loan.lender().equals(me))
                        .executes(ctx -> forgive(ctx, plugin))))
                .build();
    }

    /** A loan id; the suggestions are the loans (or open offers) that the command could act on for this player. */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, Long> id(
            GeoEconomyPlugin plugin, java.util.function.BiPredicate<Loan, java.util.UUID> fits) {
        return Commands.<Long>argument("id", LongArgumentType.longArg(1)).suggests((ctx, builder) -> {
            Player player = Cmd.player(ctx);
            if (player == null) {
                return builder.buildFuture();
            }
            java.util.Set<Long> ids = new java.util.TreeSet<>();
            for (Loan loan : plugin.loans().offersFor(player.getUniqueId())) {
                if (fits.test(loan, player.getUniqueId())) {
                    ids.add(loan.id());
                }
            }
            for (Loan loan : plugin.loans().loansOf(player.getUniqueId())) {
                if (fits.test(loan, player.getUniqueId())) {
                    ids.add(loan.id());
                }
            }
            return Cmd.suggestIds(builder, ids);
        });
    }

    private static Player player(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = Cmd.player(ctx);
        if (player == null) {
            plugin.messages().send(ctx.getSource().getSender(), "generic.player-only");
        }
        return player;
    }

    private static int menu(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        new LoansMenu(plugin, player, 0).open();
        return Command.SINGLE_SUCCESS;
    }

    private static int offerMenu(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        new io.github.itskorvael.geoeconomy.menu.LoanOfferMenu(plugin, player).open();
        return Command.SINGLE_SUCCESS;
    }

    private static int offer(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean hasTo, boolean hasCollateral) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        Messages messages = plugin.messages();
        String currencyName = StringArgumentType.getString(ctx, "currency");
        var currency = plugin.ledger().resolve(currencyName);
        if (currency.isEmpty()) {
            messages.send(player, "generic.unknown-currency", Messages.p("currency", currencyName));
            return 0;
        }
        OfflinePlayer to = null;
        if (hasTo) {
            String toName = StringArgumentType.getString(ctx, "to");
            to = Cmd.resolve(toName);
            if (to == null) {
                messages.send(player, "generic.unknown-player", Messages.p("player", toName));
                return 0;
            }
        }
        String collateralCurrency = "";
        long collateralAmount = 0;
        if (hasCollateral) {
            String name = StringArgumentType.getString(ctx, "collateral-currency");
            var resolved = plugin.ledger().resolve(name);
            if (resolved.isEmpty()) {
                messages.send(player, "generic.unknown-currency", Messages.p("currency", name));
                return 0;
            }
            collateralCurrency = resolved.get();
            collateralAmount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "collateral-amount"));
            if (collateralAmount <= 0) {
                messages.send(player, "generic.bad-amount");
                return 0;
            }
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        if (amount <= 0) {
            messages.send(player, "generic.bad-amount");
            return 0;
        }
        int bps = (int) Math.round(DoubleArgumentType.getDouble(ctx, "interest") * 100);
        var outcome = plugin.loans().offer(player.getUniqueId(), currency.get(), amount, bps, IntegerArgumentType.getInteger(ctx, "days"),
                collateralCurrency, collateralAmount, to == null ? null : to.getUniqueId());
        if (outcome.ok() && to != null) {
            LoanReport.tell(plugin, to.getUniqueId(), "loan.offered-to-you", LoanView.placeholders(plugin, outcome.loan()));
        }
        return LoanReport.send(plugin, player, LoanReport.Kind.OFFER, outcome) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int list(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, int page) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        List<Loan> offers = plugin.loans().offersFor(player.getUniqueId());
        return show(plugin, player, offers, page, "loan.list-header", "loan.list-none", "/loan list");
    }

    private static int mine(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        return show(plugin, player, plugin.loans().loansOf(player.getUniqueId()), 1, "loan.mine-header", "loan.mine-none", null);
    }

    private static int show(GeoEconomyPlugin plugin, Player player, List<Loan> loans, int page, String header, String none, String pageCommand) {
        Messages messages = plugin.messages();
        if (loans.isEmpty()) {
            messages.send(player, none);
            return Command.SINGLE_SUCCESS;
        }
        int pages = (loans.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int shown = Math.min(Math.max(1, page), pages);
        messages.send(player, header, Messages.p("page", shown), Messages.p("pages", pages));
        for (Loan loan : loans.subList((shown - 1) * PAGE_SIZE, Math.min(loans.size(), shown * PAGE_SIZE))) {
            String role = loan.lender().equals(player.getUniqueId()) ? "lender" : "borrower";
            var terms = LoanView.placeholders(plugin, loan);
            var all = java.util.Arrays.copyOf(terms, terms.length + 1);
            all[terms.length] = Messages.p("role", role);
            messages.sendRaw(player, "loan.line", all);
        }
        if (pageCommand != null) {
            Cmd.pager(plugin, player, pageCommand, shown, pages);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int info(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        long id = LongArgumentType.getLong(ctx, "id");
        Loan loan = plugin.loans().byId(id).orElse(null);
        boolean visible = loan != null && (loan.lender().equals(player.getUniqueId()) || player.getUniqueId().equals(loan.borrower())
                || (loan.status() == Loan.Status.OFFER && (loan.offeredTo() == null || loan.offeredTo().equals(player.getUniqueId()))));
        if (!visible) {
            plugin.messages().send(player, "loan.err-not-found");
            return 0;
        }
        var terms = LoanView.placeholders(plugin, loan);
        plugin.messages().send(player, "loan.info-title", terms);
        for (String key : new String[]{"loan.info-parties", "loan.info-money", "loan.info-collateral", "loan.info-state"}) {
            plugin.messages().sendRaw(player, key, terms);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int accept(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        return player != null && LoanReport.send(plugin, player, LoanReport.Kind.ACCEPT,
                plugin.loans().accept(player.getUniqueId(), LongArgumentType.getLong(ctx, "id"))) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int repay(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean hasAmount) {
        Player player = player(ctx, plugin);
        if (player == null) {
            return 0;
        }
        long amount = Long.MAX_VALUE;
        if (hasAmount) {
            amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
            if (amount <= 0) {
                plugin.messages().send(player, "generic.bad-amount");
                return 0;
            }
        }
        return LoanReport.send(plugin, player, LoanReport.Kind.REPAY,
                plugin.loans().repay(player.getUniqueId(), LongArgumentType.getLong(ctx, "id"), amount)) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int cancel(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        return player != null && LoanReport.send(plugin, player, LoanReport.Kind.CANCEL,
                plugin.loans().cancelOffer(player.getUniqueId(), LongArgumentType.getLong(ctx, "id"))) ? Command.SINGLE_SUCCESS : 0;
    }

    private static int forgive(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Player player = player(ctx, plugin);
        return player != null && LoanReport.send(plugin, player, LoanReport.Kind.FORGIVE,
                plugin.loans().forgive(player.getUniqueId(), LongArgumentType.getLong(ctx, "id"))) ? Command.SINGLE_SUCCESS : 0;
    }
}
