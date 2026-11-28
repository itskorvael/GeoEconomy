# GeoEconomy

An economy plugin for Paper servers with no built-in currency. Players create the currencies, any two currencies can be traded at a floating rate, and chest shops work in every currency.

Needs Paper 26.1.2 or 26.2, Java 25 and [Vault](https://www.spigotmc.org/resources/vault.34315/).

## Install

1. Install Vault and put `GeoEconomy-1.0.0.jar` (Paper 26.1.2) or `GeoEconomy-1.0.0-paper-26.2.jar` (Paper 26.2) in `plugins/`.
2. Remove any other economy plugin.
3. Start the server. `config.yml` and `messages.yml` appear in `plugins/GeoEconomy/`.
4. If you use ExileBounty or another plugin that only talks to Vault, create the currency it should use and put its name in `vault.currency`, then run `/eco reload`.

Paper downloads the SQLite driver on first start, so the server needs internet access once.

## The basics

The server only sets a few safety limits. Everything else is decided by the players involved.

**Founding a currency.** `/currency create <name> <symbol> <supply>` creates one with a fixed supply you choose, between `currencies.min-supply` and `max-supply` (10,000 to 1,000,000,000 by default). The founder, called the issuer, keeps a share in their wallet (10% by default). The rest goes into the currency's bank, which only the issuer controls. Each player can found a few (3 by default). The symbol is the short tag after amounts (`12.50 GLD`). It can be letters and digits or a sign such as `$ € £ ¥ ₿ ★`, up to 5 characters. Spaces, invisible characters and lookalike letters from other alphabets are refused (see `currencies.symbols`). In commands you can type either the name or the symbol.

**The bank.** The issuer hands the currency out with `/currency bank <currency> pay <player> <amount>`, for salaries, projects or sales. The bank also grows from trading fees and shop taxes paid in that currency. `/currency bank <currency> deposit <amount>` puts units back.

**Issuers set their own terms.** `/currency set <currency> fee <percent>` sets the trading fee charged when their currency is paid into a pool, and `/currency set <currency> tax <percent>` sets a tax on shop sales priced in it. The server only caps them (5% and 10% by default). A currency with a high fee is costly to sell, and one with a tax funds its issuer from the shops that use it. Both show in `/currency info`.

**Pools set the rates.** `/pool open <A> <amountA> <B> <amountB>` opens a market for a pair and sets the opening rate (`/pool open gold 50 silver 150` means 1 GLD = 3 SLV). After that the rate floats, and buying a currency raises its price. Anyone can join with `/pool add <currency> <amount> <other>`, which adds that amount plus whatever of the other keeps the rate unchanged, and gives you a stake. Half of every trade fee stays in the pool and grows every stake. `/pool remove <A> <B> <percent>` takes your share back out, earnings included, and `/pool shares` shows what you own.

**Exchange.** `/exchange <from> <to> <amount>` converts at the pool price. If the pair has no pool, it routes through one other currency connected to both and picks the better route. `/exchange` on its own opens the market menu, the same as `/market`.

**Public ledger.** `/currency ledger <currency> [page]` lists, newest first, what's been done with a currency: its founding, every bank payout, setting changes, pool openings and liquidity changes, and any payment or trade of 1% of the supply or more. Anyone can read it, so players can judge an issuer before trusting their currency.

**Paying.** `/pay <player> <amount> [currency]`, and `/balance [player]` lists everything held, with "worth about" figures if you set `display.reference-currency`.

Nothing is created or destroyed by trading, liquidity, shops or taxes. Every unit is in a wallet, a bank or a pool, and the tests check that after thousands of random operations. The exceptions are plugins that talk classic Vault (see below).

Money is stored as whole hundredths, so balances never drift. Amounts typed by players are rounded down, so nobody is charged more than they typed.

## Safety limits

Founding is free for anyone, so an issuer holds millions of units that cost nothing. The server limits what they can do with them (the `safety` section of `config.yml`, and `0` switches a limit off):

- The bank pays out slowly: at most 2% of the supply per day, saved up to 3 days. `/currency bank <c>` shows what's available. Staff using `/eco give` aren't limited.
- An issuer's pool stake is locked. Money an issuer puts into a pool of their own currency can't be taken out for 7 days, and each deposit restarts the lock. Everyone else can leave at any time.
- One trade can move a pool's price by at most 20%. Bigger ones are refused and the message says the most you can trade at once.
- Where an issuer still holds half or more of a currency (bank, wallet and pool stakes), the market list, trade screen, currency page and `/currency info` say so. `/pool open` and `/pool add` ask for confirmation, with a clickable `[ADD ANYWAY]` or a `confirm` argument.
- Circuit breaker: if a pool's price moves more than 50% in an hour, trading in that pool pauses for 15 minutes. Adding and removing liquidity still works. See `safety.circuit-breaker-*`.

## What founding costs

Founding takes items from the founder's inventory (diamonds by default): a deposit of 8, plus a price by symbol length (1 character 32, 2 characters 16, 3 characters 4, longer free), plus 8 more for a symbol that isn't only letters and digits. `/currency cost [symbol]` shows what a symbol would cost.

The deposit comes back as items (handed over on join if the founder is offline) once the currency is in use: at least 5 players besides the issuer hold it, it has a market, and it's 7 days old.

Each month, 1% of what the issuer controls (the bank first, then their wallet) is burned, and the ledger shows it. A currency that nobody but its issuer holds, with no market for 30 days, is removed after a 7-day warning and its deposit isn't returned.

It's all in the `founding` and `upkeep` sections of `config.yml`. Set everything to `0` for free founding.

## Currency details and payment requests

An issuer can choose the item shown for their currency in menus (`/currency set <c> icon <item>`) and write a description of up to 80 characters (`/currency set <c> description <text>`, `clear` removes it).

`/request <player> <amount> [currency] [note]` asks someone to pay you. They get clickable `[PAY]` and `[DECLINE]` buttons (or `/request accept|decline <id>`), can list requests with `/request list`, and are reminded when they join. Requests expire after 24 hours. A player can have 5 open, 2 with the same person, and can withdraw one with `/request cancel <id>`.

## Paper cash

`/currency withdraw <currency> <amount>` turns money into a banknote item. Right-clicking it (or `/currency redeem`) turns it back into money for whoever holds it. With `cash.require-atm` on, both happen at an ATM. While a note exists, the money sits in a system account, so units stay accounted for. A note is real only if its serial is on file and unspent, so copies are worthless. If a note is lost, the money is gone, and the notes of a removed currency are worthless. Notes can't be used in crafting.

Handing cash over leaves nothing in the public ledger, unlike a big `/pay`. Staff can look up a player's notes with `/eco notes <player>`.

**Savings bonds.** The issuer turns bonds on with `/currency set <c> bond <percent>` (up to 5%). `/currency bond <c> <amount>` then turns money into a bond: a banknote worth its face value now and the face value plus interest after 7 days. The interest is set aside from the currency's bank when the bond is bought, so it can always be paid. Cash a bond early and the interest goes back to the bank. Bonds can't pay tolls. Settings are under `bonds` in `config.yml`.

**Toll signs.** Put a sign within two blocks of a door, fence gate or trapdoor. Write `[Toll]` on line 1, the fare (`5 GLD`) on line 2 and, if you like, how many seconds the gate stays open on line 3. Anyone who right-clicks the sign holding a banknote in that currency worth at least the fare pays the owner, gets the change back as a new note, and the gate opens for a few seconds. The owner walks through free. Settings are under `tolls`.

**Tip jars.** Put a sign on a chest and write `[Tip]` on line 1. Line 2 is an amount and currency (`2 GLD`, which takes exactly that and gives change), just a currency (`GLD`, which takes the whole note) or `any`. Players tip by right-clicking the sign with a banknote. The money goes straight to the sign's owner, who is told, and the sign shows a running total (`Tips: 12.00 GLD`). The chest is only decoration and nobody can open it. Settings are under `tips`, with permissions `geoeconomy.tip.create` and `geoeconomy.tip.admin`.

**ATMs.** Write `[ATM]` on a sign on a barrel. Line 2 is the fee you want to charge, like `1%`. Empty uses `atms.default-fee-percent`, and `atms.max-fee-percent` caps it. The barrel is decoration and nobody can open it. Right-clicking the sign opens the ATM menu:

- check balance
- withdraw: pick a currency, then 10, 25 or 50%, the most one note holds, or type an amount in chat (`all` and `cancel` work too)
- combine banknotes: turn several plain notes of one currency into one, free
- deposit the note in your hand, or every note you carry
- buy a savings bond, for currencies whose issuer pays interest
- exchange a banknote for a banknote in another currency at the market rate, through one other currency if the pair has no pool, under the usual price-impact limit and circuit breaker. You can exchange only part of a note by typing how much, and the rest comes back as a new note.

A note is worth `cash.min-amount` (0.10 by default) up to `cash.max-amount`. An ATM's fee is never less than 0.01, and the owner uses their own ATM free. The fee is taken out of the new note. Exchanges need the `geoeconomy.exchange` permission. The owner earns the fee on every withdrawal, bond bought and note exchanged there. An ATM won't cash a savings bond before it matures. With `cash.require-atm: true` (the default), `/currency withdraw`, `bond` and `redeem` and right-click cashing are refused and point to ATMs, unless the player has `geoeconomy.atm.bypass`. They fall back to the commands if `atms.enabled` is false. Notes can still be handed over and used for tolls and tips anywhere. Permissions: `geoeconomy.atm.create`, `geoeconomy.atm.admin`, `geoeconomy.atm.bypass`.

**Train fares.** With [AutomatedTrains](https://github.com/itskorvael/AutomatedTrains) installed, a train's owner sets `/train fare 5 GLD 10 SLV` and riders pay with a banknote in any listed currency when they get into a cart (notes only, never wallet money). The owner is paid and the change comes back as a new note in the currency the rider paid with. GeoEconomy only supplies the parsing and paying (`GeoEconomyPlugin#fares()`, which AutomatedTrains calls by reflection).

## Chest shops

Shops are built in, and each picks its own currency. Place a wall sign on a chest or barrel. Line 1 picks the kind:

| Line 1 | What it does | Line 2 | Line 3 | Line 4 |
|---|---|---|---|---|
| `[Shop]` | Sells what's in the chest | how many per purchase | price, like `10 GLD` | optional second price, like `60 SLV` |
| `[Buy]` | Buys the item you're holding. You pay, the chest collects it | how many per sale | price | optional second price |
| `[Barter]` | Swaps the chest's item for another item | how many you give | what you want back, like `2 iron_ingot` | |

The sign fills itself in. By default (`shops.payment: notes`) shops are paid in banknotes: the customer holds a banknote and right-clicks the sign. A shop with two prices takes whichever currency the note is in. The note is used up and the change comes back as a new note. A `[Buy]` shop pays the seller with a banknote made from the owner's wallet, so the owner needs money in the currency but never has to carry notes. Paying with a note leaves nothing in the public ledger. Barter shops involve no money. The owner is paid even when offline. If anything can't happen (no stock, no room, a full chest, an owner who can't pay, a worthless note, a savings bond, the wrong currency or too little), nothing changes and the note stays valid.

Issuers' taxes apply. The customer pays the listed price, and the seller gets it less the issuer's tax, which goes into the currency's bank. `shops.payment: both` lets customers without a note pay from their wallet, and `wallet` is the old behaviour. Shops fall back to the wallet by themselves if `cash.enabled` is false.

Only the owner can open the chest or break the shop, however the chest is opened. Hoppers can't pull stock out, nobody can place a chest beside it to make a double chest, and explosions skip shop blocks. `/shop` explains it in game and `/shop list` lists yours.

### Protected signs

Shops, toll signs and gates, tip jars and ATMs are protected the same way, and it covers more than players breaking blocks. They also hold against explosions, pistons (a piston can't push a toll door, crush it, or shove away the block under a toll sign), fire, mobs (a wither, or a zombie breaking a door), and hoppers on a tip jar's chest or an ATM's barrel. Nobody can edit these signs once they exist (no editor, dye, glow ink or honeycomb, in either hand), and they must be written on the front. A toll gate can't be opened for free, by hand, by a mob or by redstone. The whole door counts, both halves, and so does the block under a toll door and the block a toll sign stands on or hangs from. If the owner breaks one of those, the toll goes with it, so no stale toll is left behind.

## Loans

Players lend to each other in any currency, on terms the lender chooses. `/loan` opens the menu, or press Loans in `/economy`.

```
/loan offer <amount> <currency> <interest%> <days> [to <player>] [collateral <amount> <currency>]
/loan list | mine | info <id>
/loan accept <id>
/loan repay <id> [amount]         (no amount = as much as you can)
/loan cancel <id>                 take back an offer nobody accepted
/loan forgive <id>                write off what you're still owed
```

- The lender sets the amount, a flat interest for the whole loan (not per day, capped by `loans.max-interest-percent`), the number of days, optionally one named borrower, and optionally collateral in any currency that the borrower must lock.
- The principal leaves the lender's wallet when they make the offer and waits in an escrow account, so an offer is always payable. Taking it back returns it.
- The borrower receives the principal, locks any collateral, and owes principal plus interest. They can repay at any time, in parts. Paying it all returns the collateral.
- When a loan falls due, the debt is collected from the borrower's wallet (`loans.collect-on-due`). If that isn't enough, the loan is in default. With collateral, the lender keeps it and the debt is cleared. Without collateral, the rest stays on record, the borrower can still pay it and the lender can forgive it. Defaults go in the currency's public ledger.
- If staff remove a currency, loans in it are voided, and collateral held in it is lost (the loan carries on without it).
- Loans never create or destroy currency. Every unit is in a wallet or the loans escrow account.

Limits are under `loans:` in `config.yml`. The permission is `geoeconomy.loan` (everyone by default).

## The menu

`/economy` (alias `/geo`) opens a chest menu, and `/market` opens it on the markets. It's read-only: items can't be taken out, dragged in or shift-clicked. From it you can:

- see your wallet and every currency (with issuer, supply, bank, fee, shop tax, holders and what you hold), and open a currency's page with its markets and paged public ledger
- trade in any pool, with buttons for 10, 25, 50% or everything of one side, each showing what you'd get right now, and a button to type an exact amount in chat
- add or take out liquidity: a stake view with buttons to add a share of the most you can add, or take out 25, 50 or 100%, each showing what goes in or comes back
- open a new market by picking two currencies and amounts, which set the opening rate
- offer a loan on one screen: currency, amount, interest, days, who can take it and optional collateral
- send and answer payment requests
- withdraw cash, and find the nearest ATM (it points your compass at it)
- list your shops and your loans
- for an issuer: shortcuts for the bank, fee, shop tax and bond interest, and an icon picker

## Vault and other plugins

Classic Vault can only carry one currency, so plugins that only talk to Vault (like ExileBounty without GeoEconomy support) see the single currency named in `vault.currency`. Until you set it, GeoEconomy doesn't offer a Vault economy at all. Everything inside GeoEconomy works in every currency regardless.

Because classic Vault can only add and remove money, a deposit through it mints new units and a withdrawal burns them, and the currency's supply follows. A shop plugin that charges a buyer and pays a seller nets out to nothing. A reward plugin grows the supply, and a fee shrinks it.

A plugin that wants every currency can call `GeoEconomyPlugin.ledger()` directly. ExileBounty does this as an optional dependency:

- `Ledger.escrowAccount(name)` and `registerSystemAccount(...)` give a plugin an account to hold money in trust. It still counts toward the supply, so nothing is created or destroyed while it holds it, and the public ledger shows it as `system:<name>`.
- `Ledger.escrow(payer, escrow, currency, amount, fee, note)` takes `amount + fee` from a player in one step: the amount into the escrow account and the fee into the currency's bank. `Ledger.payIntoBank(reason, from, currency, amount)` moves a toll or penalty into the bank. Payouts and refunds are ordinary `Ledger.transfer(...)` calls out of the escrow account, and they work for offline players.

## Commands

Everything completes with Tab: subcommands, players, currencies, free symbols and supplies when founding one, percentages up to their caps, loan days, page numbers and the ids of your own loans and requests. Names, amounts and icons are typed, not suggested.

| Command | Permission (default) |
|---|---|
| `/balance [player]`, `/pay <player> <amount> [currency]` | `geoeconomy.balance`, `.balance.others`, `.pay` (everyone) |
| `/currency create <name> <symbol> <supply>`, `list`, `info <c>`, `quote <from> <to> <amount>`, `ledger <c> [page]` | `geoeconomy.currency`, `.currency.create` (everyone) |
| `/currency set <c> fee\|tax\|bond <percent>`, `set <c> icon <item>`, `set <c> description <text>` | the issuer only |
| `/currency bank <c>`, `bank <c> pay <player> <amount>`, `bank <c> deposit <amount>` | the issuer only |
| `/pool open <A> <amountA> <B> <amountB>`, `add <c> <amount> <other>`, `remove <A> <B> <percent>`, `shares`, `list`, `info <A> <B>` | `geoeconomy.pool` (everyone) |
| `/exchange [<from> <to> <amount>]` | `geoeconomy.exchange` (everyone) |
| `/economy`, `/market` | `geoeconomy.menu` (everyone) |
| `/loan ...`, `/loans` | `geoeconomy.loan` (everyone) |
| `/shop`, `/shop list`, and the `[Shop]`, `[Buy]` and `[Barter]` signs | `geoeconomy.shop.create` (everyone) |
| `/eco give\|take <player> <amount> <currency>`, `/eco delete <currency> [confirm]`, `/eco reload`, `/eco backup`, `/eco notes <player>` | `geoeconomy.admin` (op) |

`/eco give` moves units out of the currency's bank to a player and `/eco take` moves them back, so staff never create or destroy currency. `geoeconomy.shop.admin` (op) lets staff open and break any shop.

### Removing a currency

`/eco delete <currency>` shows what removing it would destroy (units in wallets and the bank, pools, shops). Only `/eco delete <currency> confirm` does it, and it can't be undone.

- Every balance, the bank, escrow held in it, its public ledger and its supply disappear.
- No other currency loses a unit. A pool with the removed currency is dissolved, and the other side is paid out to the liquidity providers in proportion to their shares (rounding dust goes to that currency's bank). Providers only lose the removed side.
- A chest shop with a second price in another currency keeps that price. A shop priced only in the removed currency is closed. Its chest and stock are untouched and the sign says `[Closed]`.
- If it was the `vault.currency`, the Vault economy is switched off until you set another.
- Open menus are closed, and other plugins get a `CurrencyDeletedEvent` (ExileBounty closes its bounties on it).
- The name and symbol can be used again and start completely clean.

## Configuration

`config.yml` holds the server's limits. The real terms are set by players in game.

- `safety`, `founding`, `upkeep`: the limits and costs described above.
- `currencies`: supply bounds, the issuer's starting share, the per-player limit, and what a symbol may contain (`symbols.allow-special`, `max-length`, `allow-other-alphabets`).
- `exchange`: the fee a new currency starts with (`fee-percent`), the cap issuers may set (`max-fee-percent`), how much of each fee stays in the pool for liquidity providers (`liquidity-fee-share-percent`, 50 by default), and the smallest pool that may be opened.
- `shops`: on or off, per-player limit, the cap on an issuer's shop tax (`max-tax-percent`), and how customers pay (`payment`: `notes`, `wallet` or `both`).
- `ledger`: what counts as a big move for the public ledger (`big-move-percent`) and how many entries to keep.
- `vault.currency`, `display.reference-currency`, `pay`, `history`, and the menu's trade percentages.

`messages.yml` holds every message in MiniMessage format. `/eco reload` re-reads both.

## Backups

The database is copied into `plugins/GeoEconomy/backups` when the server starts and every 6 hours, keeping the newest 10 (`backups` in `config.yml`). `/eco backup` makes one now. To restore, stop the server and replace `geoeconomy.db` with a copy. Restore ExileBounty's database from the same time too, because bounty money is held in GeoEconomy's escrow.

## Building

```bash
./gradlew build                                   # Paper 26.1.2: build/libs/GeoEconomy-1.0.0.jar
./gradlew build -PpaperApi=26.2.build.135-stable -PapiVersion=26.2
                                                  # Paper 26.2: build/libs/GeoEconomy-1.0.0-paper-26.2.jar
```

## Testing

There are unit tests for the pool maths, the ledger (founding, banks, routing, fees and taxes, liquidity, persistence, and every unit accounted for after thousands of random operations), loans, requests, fares, banknotes, ATMs, symbols and the message keys.

I've also run it on real Paper 26.1.2 and 26.2 servers with simulated players, the real Vault jar and ExileBounty, including a restart. Over 900 checks passed on both, covering commands and tab completion, fees and taxes, pools, shops with real chests and signs, tolls, tip jars, loans, requests, banknotes and ATMs, the menus, the Vault bridge and ExileBounty payments.

Not covered by those checks: how the menus and the type-in-chat prompts feel to a person in a real client, wind-charge toll gates, and hoppers on shop chests. Those I only checked by hand.

## Not included yet

Shared or transferable banks (co-issuers, handing a currency to someone else), per-currency liquidity-fee splits, taxes on plain `/pay`, and a leaderboard.

## Licence

All rights reserved. GeoEconomy is free to use: you can download it and run it on your own server, including one that takes donations. You can't redistribute it, publish modified versions or sell it. See [LICENSE](LICENSE) for the full terms.
