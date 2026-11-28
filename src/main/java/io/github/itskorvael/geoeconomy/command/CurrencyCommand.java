package io.github.itskorvael.geoeconomy.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.github.itskorvael.geoeconomy.GeoEconomyPlugin;
import io.github.itskorvael.geoeconomy.config.Messages;
import io.github.itskorvael.geoeconomy.config.Settings;
import io.github.itskorvael.geoeconomy.ledger.Currency;
import io.github.itskorvael.geoeconomy.ledger.Ledger;
import io.github.itskorvael.geoeconomy.ledger.MarketPool;
import io.github.itskorvael.geoeconomy.ledger.Money;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.List;

/**
 * <pre>
 *   /currency create &lt;name&gt; &lt;symbol&gt; &lt;supply&gt;
 *   /currency list [page]
 *   /currency info &lt;currency&gt;
 *   /currency quote &lt;from&gt; &lt;to&gt; &lt;amount&gt;
 *   /currency set &lt;currency&gt; fee|tax &lt;percent&gt;    (issuer) set your own trading fee / shop tax
 *   /currency ledger &lt;currency&gt; [page]                the public record of what the issuer has done
 *   /currency bank &lt;currency&gt;                          the bank's balance
 *   /currency bank &lt;currency&gt; pay &lt;player&gt; &lt;amount&gt;     (issuer) hand currency out of the bank
 *   /currency bank &lt;currency&gt; deposit &lt;amount&gt;          (issuer) put some of yours back
 * </pre>
 *
 * <p>A new currency has a fixed supply. You keep a small share and the rest goes into its bank,
 * which only you control and which grows from the trading fees paid in that currency. You give
 * the currency out from the bank, or open pools so people can trade for it.
 */
public final class CurrencyCommand {

    private static final int PAGE_SIZE = 8;

    private CurrencyCommand() {
    }

    public static LiteralCommandNode<CommandSourceStack> build(GeoEconomyPlugin plugin) {
        return Commands.literal("currency")
                .requires(Cmd.perm("geoeconomy.currency"))
                .then(Commands.literal("create").requires(Cmd.perm("geoeconomy.currency.create"))
                        .then(Commands.argument("name", StringArgumentType.word())
                                .then(Commands.argument("symbol", new CurrencyArgument())
                                        .suggests((ctx, b) -> suggestSymbols(plugin, b))
                                        .executes(ctx -> supplyRequired(ctx, plugin))
                                        .then(Commands.argument("supply", DoubleArgumentType.doubleArg(0))
                                                .suggests((ctx, b) -> suggestSupplies(plugin, b))
                                                .executes(ctx -> create(ctx, plugin))))))
                .then(Commands.literal("cost")
                        .executes(ctx -> cost(ctx, plugin, false))
                        .then(Commands.argument("symbol", new CurrencyArgument())
                                .suggests((ctx, b) -> suggestSymbols(plugin, b))
                                .executes(ctx -> cost(ctx, plugin, true))))
                .then(Commands.literal("withdraw").requires(Cmd.perm("geoeconomy.cash"))
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> withdraw(ctx, plugin)))))
                .then(Commands.literal("redeem").requires(Cmd.perm("geoeconomy.cash")).executes(ctx -> redeem(ctx, plugin)))
                .then(Commands.literal("bond").requires(Cmd.perm("geoeconomy.cash"))
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                        .executes(ctx -> bond(ctx, plugin)))))
                .then(Commands.literal("list")
                        .executes(ctx -> list(ctx, plugin, 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .suggests((ctx, b) -> Cmd.suggestPages(b, plugin.ledger().currencies().size(), PAGE_SIZE))
                                .executes(ctx -> list(ctx, plugin, IntegerArgumentType.getInteger(ctx, "page")))))
                .then(Commands.literal("info")
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .executes(ctx -> info(ctx, plugin))))
                .then(Commands.literal("quote")
                        .then(Commands.argument("from", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.argument("to", new CurrencyArgument())
                                        .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                                .executes(ctx -> quote(ctx, plugin))))))
                .then(Commands.literal("set")
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .then(Commands.literal("fee")
                                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0))
                                                .suggests((ctx, b) -> Cmd.suggestPercents(b, plugin.settings().exchange().maxFeeBps(), 0, 0.1, 0.3, 0.5, 1, 2, 3, 5))
                                                .executes(ctx -> setTerm(ctx, plugin, true))))
                                .then(Commands.literal("tax")
                                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0))
                                                .suggests((ctx, b) -> Cmd.suggestPercents(b, plugin.settings().shops().maxTaxBps(), 0, 1, 2, 5, 10))
                                                .executes(ctx -> setTerm(ctx, plugin, false))))
                                .then(Commands.literal("bond")
                                        .then(Commands.argument("percent", DoubleArgumentType.doubleArg(0))
                                                .suggests((ctx, b) -> Cmd.suggestPercents(b, plugin.settings().bonds().maxBps(), 0, 1, 2, 3, 5))
                                                .executes(ctx -> setBond(ctx, plugin))))
                                .then(Commands.literal("icon")
                                        .then(Commands.argument("item", StringArgumentType.word())
                                                .executes(ctx -> setIcon(ctx, plugin))))
                                .then(Commands.literal("description")
                                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                                .suggests((ctx, b) -> suggestDescription(plugin, ctx, b))
                                                .executes(ctx -> setDescription(ctx, plugin))))))
                .then(Commands.literal("ledger")
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .executes(ctx -> ledger(ctx, plugin, 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .suggests((ctx, b) -> {
                                            Currency typed = Cmd.typedCurrency(plugin, ctx, "currency");
                                            return Cmd.suggestPages(b, typed == null ? 0 : plugin.ledger().eventCount(typed.id()), PAGE_SIZE);
                                        })
                                        .executes(ctx -> ledger(ctx, plugin, IntegerArgumentType.getInteger(ctx, "page"))))))
                .then(Commands.literal("bank")
                        .then(Commands.argument("currency", new CurrencyArgument())
                                .suggests((ctx, b) -> Cmd.suggestCurrencies(plugin, b))
                                .executes(ctx -> bankInfo(ctx, plugin))
                                .then(Commands.literal("pay")
                                        .then(Commands.argument("player", StringArgumentType.word())
                                                .suggests(Cmd::suggestPlayers)
                                                .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                                        .executes(ctx -> bankPay(ctx, plugin)))))
                                .then(Commands.literal("deposit")
                                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0))
                                                .executes(ctx -> bankDeposit(ctx, plugin))))))
                .build();
    }

    // ── suggestions ────────────────────────────────────────────────────────

    /** Symbols that would be accepted: signs when the server allows them, short letter codes otherwise. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestSymbols(
            GeoEconomyPlugin plugin, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        var rules = plugin.settings().currencies().symbols();
        java.util.List<String> options = new java.util.ArrayList<>();
        if (rules.special()) {
            options.addAll(java.util.List.of("$", "€", "£", "¥", "₿", "★"));
        }
        options.addAll(java.util.List.of("GLD", "SLV", "CRN", "DCT"));
        options.removeIf(symbol -> symbol.codePointCount(0, symbol.length()) > rules.maxLength() || plugin.ledger().resolve(symbol).isPresent());
        return Cmd.suggestEach(builder, options);
    }

    /** Supplies a player might pick: the smallest allowed and round multiples up to the largest. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestSupplies(
            GeoEconomyPlugin plugin, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        var rules = plugin.settings().currencies();
        java.util.LinkedHashSet<Long> options = new java.util.LinkedHashSet<>();
        for (long supply : new long[]{rules.minSupply(), rules.minSupply() * 5, rules.minSupply() * 10, rules.minSupply() * 100,
                100_000, 1_000_000, 10_000_000}) {
            if (supply >= rules.minSupply() && supply <= rules.maxSupply()) {
                options.add(supply);
            }
        }
        return Cmd.suggestEach(builder, options.stream().map(String::valueOf).toList());
    }

    /** Offers the current description, so it can be edited, and "clear" to remove it. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestDescription(
            GeoEconomyPlugin plugin, CommandContext<CommandSourceStack> ctx, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        java.util.List<String> options = new java.util.ArrayList<>();
        Currency typed = Cmd.typedCurrency(plugin, ctx, "currency");
        if (typed != null && !typed.description().isBlank()) {
            options.add(typed.description());
        }
        options.add("clear");
        return Cmd.suggestEach(builder, options);
    }

    // ── paper cash ─────────────────────────────────────────────────────────

    private static int withdraw(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        if (plugin.cash().needsAtm(player)) {
            messages.send(player, "atm.required");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        if (player.getInventory().firstEmpty() == -1) {
            messages.send(player, "cash.no-room");
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        var result = plugin.cash().withdraw(player.getUniqueId(), currency.id(), Math.max(0, amount));
        switch (result.result()) {
            case OK -> {
                player.getInventory().addItem(plugin.cash().item(result.note(), player.getName()));
                messages.send(player, "cash.made", Messages.p("amount", plugin.format(currency.id(), amount)));
                return Command.SINGLE_SUCCESS;
            }
            case DISABLED -> messages.send(player, "cash.disabled");
            case TOO_SMALL -> messages.send(player, "cash.too-small", Messages.p("min", plugin.format(currency.id(), plugin.settings().cash().minAmount())));
            case TOO_BIG -> messages.send(player, "cash.too-big", Messages.p("max", plugin.format(currency.id(), plugin.settings().cash().maxAmount())));
            case INSUFFICIENT -> messages.send(player, "pay.insufficient", Messages.p("amount", plugin.format(currency.id(), amount)));
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int setBond(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        int bps = (int) Math.round(DoubleArgumentType.getDouble(ctx, "percent") * 100);
        Ledger.SettingResult result = plugin.ledger().setBond(player.getUniqueId(), currency.id(), bps);
        switch (result) {
            case OK -> {
                messages.send(player, bps == 0 ? "bond.turned-off" : "bond.set", Messages.p("name", currency.name()), Messages.p("percent", percent(bps)),
                        Messages.p("days", plugin.settings().bonds().days()));
                return Command.SINGLE_SUCCESS;
            }
            case NOT_ISSUER -> messages.send(player, "currency.set-not-issuer", Messages.p("name", currency.name()));
            case OUT_OF_RANGE -> messages.send(player, "bond.range", Messages.p("max", percent(plugin.settings().bonds().maxBps())));
            default -> messages.send(player, "generic.unknown-currency", Messages.p("currency", currency.name()));
        }
        return 0;
    }

    private static int bond(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        if (plugin.cash().needsAtm(player)) {
            messages.send(player, "atm.required");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        if (player.getInventory().firstEmpty() == -1) {
            messages.send(player, "cash.no-room");
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        var result = plugin.cash().withdrawBond(player.getUniqueId(), currency.id(), Math.max(0, amount));
        switch (result.result()) {
            case OK -> {
                var note = result.note();
                player.getInventory().addItem(plugin.cash().item(note, player.getName()));
                messages.send(player, "bond.bought", Messages.p("amount", plugin.format(currency.id(), amount)),
                        Messages.p("full", plugin.format(currency.id(), note.amount() + note.bonus())),
                        Messages.p("days", plugin.settings().bonds().days()));
                return Command.SINGLE_SUCCESS;
            }
            case NO_BONDS -> messages.send(player, "bond.none", Messages.p("name", currency.name()));
            case BANK_SHORT -> messages.send(player, "bond.bank-short", Messages.p("name", currency.name()));
            case TOO_SMALL -> messages.send(player, "cash.too-small", Messages.p("min", plugin.format(currency.id(), plugin.settings().cash().minAmount())));
            case TOO_BIG -> messages.send(player, "cash.too-big", Messages.p("max", plugin.format(currency.id(), plugin.settings().cash().maxAmount())));
            case INSUFFICIENT -> messages.send(player, "pay.insufficient", Messages.p("amount", plugin.format(currency.id(), amount)));
            case DISABLED -> messages.send(player, "cash.disabled");
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int redeem(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        if (plugin.cash().needsAtm(player)) {
            messages.send(player, "atm.required");
            return 0;
        }
        return io.github.itskorvael.geoeconomy.cash.CashListener.redeemHeld(plugin, player) ? Command.SINGLE_SUCCESS : 0;
    }

    // ── details: icon and description ──────────────────────────────────────

    private static int setIcon(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        String typed = StringArgumentType.getString(ctx, "item");
        org.bukkit.Material material = org.bukkit.Material.matchMaterial(typed);
        if (material == null || !material.isItem() || material.isAir()) {
            messages.send(player, "currency.icon-bad", Messages.p("item", typed));
            return 0;
        }
        return detailResult(plugin, player, currency, plugin.ledger().setIcon(player.getUniqueId(), currency.id(), material.name()),
                "currency.icon-set", Messages.p("item", material.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ')));
    }

    private static int setDescription(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        String text = StringArgumentType.getString(ctx, "text");
        boolean clear = text.trim().equalsIgnoreCase("clear");
        return detailResult(plugin, player, currency,
                plugin.ledger().setDescription(player.getUniqueId(), currency.id(), clear ? "" : text),
                clear ? "currency.desc-cleared" : "currency.desc-set", Messages.p("text", text));
    }

    private static int detailResult(GeoEconomyPlugin plugin, Player player, Currency currency, Ledger.SettingResult result,
                                    String okKey, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver extra) {
        Messages messages = plugin.messages();
        switch (result) {
            case OK -> {
                messages.send(player, okKey, Messages.p("name", currency.name()), extra);
                return Command.SINGLE_SUCCESS;
            }
            case NOT_ISSUER -> messages.send(player, "currency.set-not-issuer", Messages.p("name", currency.name()));
            case OUT_OF_RANGE -> messages.send(player, "currency.desc-too-long", Messages.p("max", Ledger.MAX_DESCRIPTION));
            default -> messages.send(player, "generic.unknown-currency", Messages.p("currency", currency.name()));
        }
        return 0;
    }

    // ── create ─────────────────────────────────────────────────────────────

    /** Founding needs a supply typed out: no default, so nobody ends up with a pile of money by accident. */
    private static int supplyRequired(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Settings.Currencies rules = plugin.settings().currencies();
        plugin.messages().send(ctx.getSource().getSender(), "currency.supply-required",
                Messages.p("min", rules.minSupply()), Messages.p("max", rules.maxSupply()));
        return 0;
    }

    /** When the deposit comes back, in words. */
    static String refundText(GeoEconomyPlugin plugin) {
        var rules = plugin.settings().founding();
        return rules.refundHolders() + " other players hold it" + (rules.refundNeedsMarket() ? ", it has a market" : "")
                + " and it is " + rules.refundDays() + " days old";
    }

    private static int cost(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean withSymbol) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String symbol = withSymbol ? StringArgumentType.getString(ctx, "symbol") : "ABCDE";
        var founding = plugin.founding();
        var price = founding.cost(symbol);
        if (price.total() == 0) {
            messages.send(sender, "currency.cost-free");
            return Command.SINGLE_SUCCESS;
        }
        messages.send(sender, "currency.cost-info", Messages.p("symbol", symbol), Messages.p("total", price.total()),
                Messages.p("fee", price.fee()), Messages.p("deposit", price.deposit()), Messages.p("item", founding.itemName()),
                Messages.p("refund", refundText(plugin)));
        return Command.SINGLE_SUCCESS;
    }

    private static int create(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Settings.Currencies rules = plugin.settings().currencies();
        String name = StringArgumentType.getString(ctx, "name");
        String symbol = StringArgumentType.getString(ctx, "symbol");
        long supply = Cmd.amount(DoubleArgumentType.getDouble(ctx, "supply"));
        if (supply < 0) {
            messages.send(player, "generic.bad-amount");
            return 0;
        }

        var founding = plugin.founding();
        var price = founding.cost(symbol);
        int carried = founding.count(player.getInventory());
        if (price.total() > 0 && carried < price.total()) {
            messages.send(player, "currency.cost-short", Messages.p("total", price.total()), Messages.p("fee", price.fee()),
                    Messages.p("deposit", price.deposit()), Messages.p("item", founding.itemName()), Messages.p("have", carried));
            return 0;
        }
        Ledger.Created created = plugin.ledger().create(player.getUniqueId(), name, symbol, supply);
        switch (created.result()) {
            case OK -> {
                Currency currency = created.currency();
                long kept = plugin.ledger().balance(player.getUniqueId(), currency.id());
                messages.send(player, "currency.created", Messages.p("name", currency.name()),
                        Messages.p("symbol", currency.symbol()), Messages.p("supply", plugin.format(currency.id(), currency.supply())),
                        Messages.p("kept", plugin.format(currency.id(), kept)),
                        Messages.p("bank", plugin.format(currency.id(), currency.bank())));
                if (price.total() > 0) {
                    founding.charge(player, currency, price);
                    messages.send(player, "currency.paid", Messages.p("fee", price.fee()), Messages.p("deposit", price.deposit()),
                            Messages.p("item", founding.itemName()), Messages.p("refund", refundText(plugin)));
                }
                Bukkit.broadcast(messages.prefixed("currency.announce", Messages.p("name", currency.name()),
                        Messages.p("symbol", currency.symbol()), Messages.p("player", player.getName())));
                return Command.SINGLE_SUCCESS;
            }
            case BAD_NAME -> messages.send(player, "currency.bad-name");
            case BAD_SYMBOL -> messages.send(player, "currency.bad-symbol", Messages.p("max", rules.symbols().maxLength()));
            case NAME_TAKEN -> messages.send(player, "currency.name-taken");
            case SYMBOL_TAKEN -> messages.send(player, "currency.symbol-taken");
            case SUPPLY_RANGE -> messages.send(player, "currency.supply-range",
                    Messages.p("min", rules.minSupply()), Messages.p("max", rules.maxSupply()));
            case LIMIT_REACHED -> messages.send(player, "currency.limit", Messages.p("max", rules.maxPerPlayer()));
        }
        return 0;
    }

    // ── list / info / quote ────────────────────────────────────────────────

    private static int list(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, int page) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        List<Currency> all = plugin.ledger().currencies().stream()
                .sorted(Comparator.comparingInt((Currency c) -> plugin.ledger().holders(c.id())).reversed()
                        .thenComparing(Currency::name))
                .toList();
        if (all.isEmpty()) {
            messages.send(sender, "currency.list-none");
            return Command.SINGLE_SUCCESS;
        }
        int pages = (all.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int shown = Math.min(page, pages);
        messages.send(sender, "currency.list-header", Messages.p("page", shown), Messages.p("pages", pages));
        for (Currency currency : all.subList((shown - 1) * PAGE_SIZE, Math.min(all.size(), shown * PAGE_SIZE))) {
            messages.sendRaw(sender, "currency.list-line", Messages.p("name", currency.name()),
                    Messages.p("symbol", currency.symbol()), Messages.p("holders", plugin.ledger().holders(currency.id())),
                    Messages.p("supply", plugin.format(currency.id(), currency.supply())),
                    Messages.p("issuer", GeoEconomyPlugin.playerName(currency.issuer())));
        }
        Cmd.pager(plugin, sender, "/currency list", shown, pages);
        return Command.SINGLE_SUCCESS;
    }

    private static Currency find(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, CommandSender to) {
        String input = StringArgumentType.getString(ctx, "currency");
        Currency currency = plugin.ledger().resolve(input).flatMap(id -> plugin.ledger().currency(id)).orElse(null);
        if (currency == null) {
            plugin.messages().send(to, "generic.unknown-currency", Messages.p("currency", input));
        }
        return currency;
    }

    private static int info(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        Currency currency = find(ctx, plugin, sender);
        if (currency == null) {
            return 0;
        }
        Ledger ledger = plugin.ledger();
        String id = currency.id();
        messages.send(sender, "currency.info-title", Messages.p("name", currency.name()), Messages.p("symbol", currency.symbol()));
        messages.sendRaw(sender, "currency.info-issuer", Messages.p("player", GeoEconomyPlugin.playerName(currency.issuer())));
        if (!currency.description().isEmpty()) {
            messages.sendRaw(sender, "currency.info-description", Messages.p("text", currency.description()));
        }
        messages.sendRaw(sender, "currency.info-supply", Messages.p("supply", plugin.format(id, currency.supply())),
                Messages.p("bank", plugin.format(id, currency.bank())),
                Messages.p("wallets", plugin.format(id, ledger.inWallets(id))), Messages.p("holders", ledger.holders(id)),
                Messages.p("pools", plugin.format(id, ledger.inPools(id))));
        messages.sendRaw(sender, "currency.info-terms", Messages.p("fee", percent(currency.feeBps())),
                Messages.p("tax", percent(currency.taxBps())));
        if (currency.bondBps() > 0) {
            messages.sendRaw(sender, "currency.info-bond", Messages.p("percent", percent(currency.bondBps())), Messages.p("days", plugin.settings().bonds().days()));
        }
        messages.sendRaw(sender, "currency.info-control", Messages.p("percent", Math.round(ledger.issuerControlPercent(id)) + "%"));
        List<MarketPool> pools = ledger.poolsOf(id);
        if (pools.isEmpty()) {
            messages.sendRaw(sender, "currency.info-nomarkets");
        }
        for (MarketPool pool : pools.subList(0, Math.min(5, pools.size()))) {
            String other = pool.other(id);
            messages.sendRaw(sender, "currency.info-market", Messages.p("one", plugin.format(id, 100)),
                    Messages.p("worth", plugin.format(other, (long) (pool.price(id, other) * 100))),
                    Messages.c("change", Cmd.change(plugin.history().change24h(pool, id))));
        }
        return Command.SINGLE_SUCCESS;
    }

    private static int quote(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        String fromName = StringArgumentType.getString(ctx, "from");
        String toName = StringArgumentType.getString(ctx, "to");
        var from = plugin.ledger().resolve(fromName);
        var to = plugin.ledger().resolve(toName);
        if (from.isEmpty() || to.isEmpty()) {
            messages.send(sender, "generic.unknown-currency", Messages.p("currency", from.isEmpty() ? fromName : toName));
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        Ledger.Swap swap = plugin.ledger().quote(from.get(), to.get(), amount);
        if (swap.result() == Ledger.SwapResult.OK) {
            ExchangeCommand.send(plugin, sender, swap, from.get(), to.get(), "exchange.quote");
            return Command.SINGLE_SUCCESS;
        }
        ExchangeCommand.failure(plugin, sender, swap, from.get(), to.get(), amount);
        return 0;
    }

    // ── issuer-set terms ───────────────────────────────────────────────────

    static String percent(int bps) {
        return String.format(java.util.Locale.ROOT, "%.2f%%", bps / 100.0);
    }

    private static int setTerm(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, boolean fee) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        double typed = DoubleArgumentType.getDouble(ctx, "percent");
        int bps = (int) Math.round(Math.min(typed, 1000) * 100);
        Ledger.SettingResult result = fee
                ? plugin.ledger().setFee(player.getUniqueId(), currency.id(), bps)
                : plugin.ledger().setTax(player.getUniqueId(), currency.id(), bps);
        switch (result) {
            case OK -> {
                messages.send(player, fee ? "currency.fee-set" : "currency.tax-set", Messages.p("name", currency.name()),
                        Messages.p("percent", percent(bps)));
                return Command.SINGLE_SUCCESS;
            }
            case NOT_ISSUER -> messages.send(player, "currency.bank-not-issuer", Messages.p("name", currency.name()));
            case OUT_OF_RANGE -> messages.send(player, fee ? "currency.fee-range" : "currency.tax-range",
                    Messages.p("max", percent(fee ? plugin.settings().exchange().maxFeeBps() : plugin.settings().shops().maxTaxBps())));
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    // ── the public ledger ──────────────────────────────────────────────────

    private static int ledger(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin, int page) {
        CommandSender sender = ctx.getSource().getSender();
        Messages messages = plugin.messages();
        Currency currency = find(ctx, plugin, sender);
        if (currency == null) {
            return 0;
        }
        int total = plugin.ledger().eventCount(currency.id());
        if (total == 0) {
            messages.send(sender, "ledger.none", Messages.p("name", currency.name()));
            return Command.SINGLE_SUCCESS;
        }
        int pages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
        int shown = Math.min(page, pages);
        messages.send(sender, "ledger.header", Messages.p("name", currency.name()), Messages.p("page", shown),
                Messages.p("pages", pages));
        long now = System.currentTimeMillis();
        for (var event : plugin.ledger().events(currency.id(), PAGE_SIZE, (shown - 1) * PAGE_SIZE)) {
            messages.sendRaw(sender, "ledger.line", Messages.p("age", io.github.itskorvael.geoeconomy.util.TimeFormat.format(now - event.timestamp())),
                    Messages.c("text", messages.get("ledger.events." + event.type(),
                            Messages.p("actor", who(event.actor())), Messages.p("target", who(event.target())),
                            Messages.p("amount", plugin.format(currency.id(), event.amount())),
                            Messages.p("note", event.note() == null ? "" : event.note()))));
        }
        Cmd.pager(plugin, sender, "/currency ledger " + currency.id(), shown, pages);
        return Command.SINGLE_SUCCESS;
    }

    /** A ledger actor/target: a player UUID, "staff:Name", "vault", or empty. */
    private static String who(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        try {
            return GeoEconomyPlugin.playerName(java.util.UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    // ── bank ───────────────────────────────────────────────────────────────

    private static int bankInfo(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        CommandSender sender = ctx.getSource().getSender();
        Currency currency = find(ctx, plugin, sender);
        if (currency == null) {
            return 0;
        }
        plugin.messages().send(sender, "currency.bank-info", Messages.p("name", currency.name()),
                Messages.p("bank", plugin.format(currency.id(), currency.bank())),
                Messages.p("issuer", GeoEconomyPlugin.playerName(currency.issuer())));
        if (sender instanceof Player viewer && currency.issuer().equals(viewer.getUniqueId()) && plugin.ledger().vestingOn()) {
            plugin.messages().sendRaw(sender, "currency.bank-allowance", vestingTags(plugin, currency.id()));
        }
        return Command.SINGLE_SUCCESS;
    }

    /** The placeholders the bank-payout messages share: what may be paid out now, per day, and at most. */
    static net.kyori.adventure.text.minimessage.tag.resolver.TagResolver vestingTags(GeoEconomyPlugin plugin, String id) {
        return net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.resolver(
                Messages.p("name", plugin.nameOf(id)),
                Messages.p("available", plugin.format(id, plugin.ledger().payoutAvailable(id))),
                Messages.p("perday", plugin.format(id, plugin.ledger().payoutPerDay(id))),
                Messages.p("cap", plugin.format(id, plugin.ledger().payoutCap(id))));
    }

    private static int bankPay(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        String targetName = StringArgumentType.getString(ctx, "player");
        OfflinePlayer target = Cmd.resolve(targetName);
        if (target == null) {
            messages.send(player, "generic.unknown-player", Messages.p("player", targetName));
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        Ledger.BankResult result = amount <= 0 ? Ledger.BankResult.INVALID
                : plugin.ledger().bankPay(player.getUniqueId(), currency.id(), target.getUniqueId(), amount);
        String shown = plugin.format(currency.id(), amount);
        switch (result) {
            case OK -> {
                messages.send(player, "currency.bank-paid", Messages.p("amount", shown),
                        Messages.p("player", target.getName() != null ? target.getName() : targetName),
                        Messages.p("bank", plugin.format(currency.id(), currency.bank())));
                Player online = target.getPlayer();
                if (online != null) {
                    messages.send(online, "currency.bank-received", Messages.p("amount", shown), Messages.p("name", currency.name()));
                }
                return Command.SINGLE_SUCCESS;
            }
            case NOT_ISSUER -> messages.send(player, "currency.bank-not-issuer", Messages.p("name", currency.name()));
            case INSUFFICIENT -> messages.send(player, "currency.bank-insufficient",
                    Messages.p("bank", plugin.format(currency.id(), currency.bank())));
            case VESTING -> messages.send(player, "currency.bank-vesting", vestingTags(plugin, currency.id()));
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    private static int bankDeposit(CommandContext<CommandSourceStack> ctx, GeoEconomyPlugin plugin) {
        Messages messages = plugin.messages();
        Player player = Cmd.player(ctx);
        if (player == null) {
            messages.send(ctx.getSource().getSender(), "generic.player-only");
            return 0;
        }
        Currency currency = find(ctx, plugin, player);
        if (currency == null) {
            return 0;
        }
        long amount = Cmd.amount(DoubleArgumentType.getDouble(ctx, "amount"));
        Ledger.BankResult result = amount <= 0 ? Ledger.BankResult.INVALID
                : plugin.ledger().bankDeposit(player.getUniqueId(), currency.id(), amount);
        switch (result) {
            case OK -> {
                messages.send(player, "currency.bank-deposited", Messages.p("amount", plugin.format(currency.id(), amount)),
                        Messages.p("bank", plugin.format(currency.id(), currency.bank())));
                return Command.SINGLE_SUCCESS;
            }
            case NOT_ISSUER -> messages.send(player, "currency.bank-not-issuer", Messages.p("name", currency.name()));
            case INSUFFICIENT -> messages.send(player, "pay.insufficient",
                    Messages.p("amount", plugin.format(currency.id(), amount)));
            default -> messages.send(player, "generic.bad-amount");
        }
        return 0;
    }

    /** Used by the menus: the price text of one unit, e.g. {@code 1 GLD = 3.20 SLV}. */
    static String rateText(GeoEconomyPlugin plugin, MarketPool pool, String of) {
        String other = pool.other(of);
        return plugin.format(of, 100) + " = " + Money.price(pool.price(of, other)) + " " + plugin.ledger().currency(other).map(Currency::symbol).orElse(other);
    }
}
