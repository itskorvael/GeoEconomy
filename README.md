# GeoEconomy

An economy for a geopolitical Paper server with **no built-in currency**. Every currency is created by
a player, any two currencies can be traded for each other at a floating rate, and chest shops are
built in and work in **every** currency.

Built for **Paper 26.1.2** and **Paper 26.2** (Java 25). Requires the **Vault** plugin.

## How it works

The server sets only a few safety limits. Everything else is decided by the players involved.

* **Founding a currency.** `/currency create <name> <symbol> <supply>` creates one with a **fixed
  supply** that you choose (there is no default; it must be between `currencies.min-supply` and `max-supply`, 10,000 to 1,000,000,000 on a new server). The founder (the *issuer*) keeps a small share (10% by default) in their wallet; the rest
  goes into the currency's **bank**, which only the issuer controls. No fee, no approval. Anyone can found
  currencies, up to a limit each (3 by default). The **symbol** is the short tag shown after amounts
  (`12.50 GLD`): letters and digits, or a sign such as `$ € £ ¥ ₿ ★`, up to 5 characters. Spaces, invisible
  characters and lookalike letters from other alphabets are refused (see `currencies.symbols` in the
  config). In commands you can type either the name or the symbol.
* **The bank.** The issuer hands the currency out - `/currency bank <currency> pay <player> <amount>` - to pay
  salaries, fund projects, or sell it. The bank also **grows by itself** from trading fees and shop taxes paid in
  that currency. `/currency bank <currency> deposit <amount>` puts units back.
* **Issuers set their own terms.** `/currency set <currency> fee <percent>` sets the **trading fee** charged
  when *their* currency is paid into a pool, and `/currency set <currency> tax <percent>` sets a **tax on shop
  sales** priced in it. The server only caps them (5% and 10% by default). A currency with a high fee is costly to
  sell; one with a tax funds its issuer from the shops that use it. Players see both in `/currency info`.
* **Rates come from pools run by players.** `/pool open <A> <amountA> <B> <amountB>` opens the market for a pair
  and sets the opening rate (`/pool open gold 50 silver 150` means 1 GLD = 3 SLV). After that the rate **floats**:
  buying a currency raises its price. **Anyone can join**: `/pool add <currency> <amount> <other>` adds that amount
  plus whatever of the other keeps the rate unchanged, and gives you a **stake**. Half of every trade fee stays in
  the pool and grows every stake; `/pool remove <A> <B> <percent>` takes your share back out, earnings included.
  `/pool shares` shows what you own.
* **Exchange.** `/exchange <from> <to> <amount>` converts at the pool price. With no pool of their own it
  **routes through one other currency** connected to both, picking the better route. `/exchange` on its own opens the
  market menu (the same as `/market`), where you pick a pair and click or type the amount.
* **A public ledger.** `/currency ledger <currency> [page]` lists, newest first, what has been done with a currency:
  its founding, every bank payout, setting changes, pool openings and liquidity changes, and any payment or trade of
  1% of the supply or more. Anyone can read it, so players can judge an issuer before trusting their currency.
* **Pay and balances.** `/pay <player> <amount> [currency]`; `/balance [player]` lists everything held (with
  "worth about" figures if you set `display.reference-currency`).
* **Nothing is created or destroyed** by trading, liquidity, shops or taxes: every unit is in a wallet, a bank or a
  pool, and the tests check that after thousands of random operations. The only exceptions are plugins that talk
  classic Vault (see below).

Money is stored as whole hundredths (cents), so balances never drift. Amounts typed by players are
rounded down; nobody is ever charged more than they typed.

## Safety limits

Founding a currency is free for anyone, so its issuer holds millions of units that cost nothing. The server
limits what they can do with them (all in the `safety` section of `config.yml`):

* **The bank pays out slowly.** It may pay out (to players, or into a pool) at most 2% of the supply per day, saved up to
  3 days. `/currency bank <c>` shows the issuer what is available. Staff (`/eco give`) are not limited.
* **An issuer's pool stake is locked.** Money an issuer adds to a pool of their own currency cannot be taken out for 7
  days (each deposit restarts the lock). Everyone else can leave at any time. A removed currency still dissolves its pools.
* **A trade can't move a price too far.** One trade may move a pool's price by at most 20%; bigger ones are refused and
  the message says the most you can trade at once. Split them up.
* **Warnings.** Where an issuer still holds half or more of a currency (bank, wallet and pool stakes) the market list, the
  trade screen, the currency page and `/currency info` say so, and `/pool open` and `/pool add` ask for a confirmation
  (a clickable **[ADD ANYWAY]**, or add `confirm` to the command).

Set a limit to `0` to switch it off.

## What founding costs, and what keeps a currency alive

* **Cost.** Founding takes items from the founder's inventory (diamonds by default): a **deposit** (8) and a **price by symbol
  length** (a 1-character symbol 32, 2 characters 16, 3 characters 4, longer ones free), plus 8 extra for a symbol that isn't
  only letters and digits (`$ € ★`). `/currency cost [symbol]` shows what a symbol would cost.
* **The deposit comes back** (as items, handed over on join if the founder is offline) once the currency is in use: at
  least 5 players besides the issuer hold it, it has a market, and it is 7 days old.
* **Upkeep.** Each month 1% of what the issuer controls (the bank first, then their wallet) is burned, so the supply
  shrinks and the public ledger shows it.
* **Unused currencies are removed.** A currency that nobody but its issuer holds and that has no market for 30 days is
  removed (the issuer is warned 7 days before) and its deposit is not returned.

All of it is in the `founding` and `upkeep` sections of `config.yml`; set everything to `0` for free founding.

## Currency details, payment requests and paper cash

* **Details.** An issuer can choose the item shown for their currency in the menus (`/currency set <c> icon <item>`) and write a
  short description (`/currency set <c> description <text>`, up to 80 characters; `clear` removes it). Both show on the currency page.
* **Payment requests.** `/request <player> <amount> [currency] [note]` asks someone to pay you. They get clickable **[PAY]** and
  **[DECLINE]** buttons (or `/request accept|decline <id>`), see them with `/request list`, and are reminded on joining. Requests run out
  after 24 hours, and a player can have 5 open (2 with the same person). You can take one back with `/request cancel <id>`.
* **Paper cash.** `/currency withdraw <currency> <amount>` turns money into a banknote item; right-clicking it (or `/currency redeem`)
  turns it back into money for whoever holds it (with `cash.require-atm` on, both happen at an ATM, see below). The money sits in a system account while the note exists, so units stay accounted
  for. A note is real only if its serial is on file and unspent, so copies are worthless. If a note is lost, the money is gone, and a
  removed currency's notes are worthless. Notes can't be used in crafting.

### Cash is private, savings bonds and toll signs

* **Private.** Handing cash over leaves nothing in the currency's public ledger, unlike a big `/pay`. Staff can still look a player's
  notes up with `/eco notes <player>`.
* **Savings bonds.** The issuer of a currency turns bonds on with `/currency set <c> bond <percent>` (up to 5%). `/currency bond <c>
  <amount>` then turns money into a bond: a banknote that is worth its face value now and the face value plus interest after 7 days.
  The interest is set aside from the currency's bank when the bond is bought, so it can always be paid; cash the bond early and the
  interest goes back to the bank. Bonds can't pay tolls.
* **Toll signs.** Put a sign within two blocks of a door, fence gate or trapdoor and write `[Toll]` on line 1, the fare (`5 GLD`) on
  line 2 and, if you like, how many seconds the gate stays open on line 3. Anyone who right-clicks the sign holding a banknote in that
  currency worth at least the fare pays the owner (the change comes back as a new note) and the gate opens for a few seconds. The
  owner walks through free. Other players can't break the sign or the gate, and explosions leave them alone. Settings: `tolls` and
  `bonds` in `config.yml`.
* **Tip jars.** Put a sign on a chest and write `[Tip]` on line 1. Line 2 is either an amount and currency (`2 GLD`: it takes exactly
  that and gives the change back as a new note), just a currency (`GLD`: it takes the whole note) or `any` (a note of any
  currency). Players tip by right-clicking the sign holding a banknote; the money goes straight to the sign's owner, who is told, and
  the sign shows a running total (`Tips: 12.00 GLD`). The chest is only decoration: nobody can open it. Other players can't break the
  sign or the chest, and explosions leave them alone. Setting: `tips` in `config.yml`; permissions `geoeconomy.tip.create`,
  `geoeconomy.tip.admin`.
* **ATMs.** Write `[ATM]` on a sign on a **barrel** (line 2 is the fee you want to charge, like `1%`; empty uses
  `atms.default-fee-percent`, and `atms.max-fee-percent` caps it). Only players make ATMs; the barrel is decoration and nobody can open
  it. Right-clicking the sign opens the ATM menu: **check balance**, **withdraw** (pick a currency, then 10/25/50%, the most one note holds, or **Type an amount**: the screen closes, you type the amount in chat, and `all` or `cancel` work too), **combine banknotes** (turn several plain notes of one currency into one, free; notes that would pass the largest note are left alone), **deposit** (the
  note in your hand, or every note you carry), **buy a savings bond** (only currencies whose issuer pays interest) and **exchange a
  banknote**: turn a banknote you carry into a banknote in another currency at the market rate (through one other currency when the two
  have no pool of their own, under the usual price-impact limit and circuit breaker). Pick the note, then the currency; each choice shows
  what the new note would be worth. **Exchange only part of the note** lets you type how much of it to exchange, so a note too big for the market's price-impact limit can still be exchanged in pieces: the rest comes back as a new note in its own currency (refused if that rest would be under the smallest note). A note is worth `cash.min-amount` (0.10 by default) to `cash.max-amount`, and an ATM's fee is never less than 0.01 (the owner uses their own ATM free). The ATM's fee is taken out of the new note, savings bonds can't be exchanged (cash them after they
  mature first), and it happens all at once or not at all. It needs the `geoeconomy.exchange` permission, like `/exchange`. The owner earns the fee on every withdrawal, bond bought and note
  exchanged there; deposits are free and the owner uses their own ATM free. An ATM won't
  cash a savings bond before it matures. With `cash.require-atm: true` (the default) `/currency withdraw`, `/currency bond`,
  `/currency redeem` and right-click cashing are refused and point at ATMs, unless the player has `geoeconomy.atm.bypass`; it falls
  back to the commands if `atms.enabled` is false. Notes can still be handed over, used for tolls and tips anywhere. Permissions:
  `geoeconomy.atm.create`, `geoeconomy.atm.admin`, `geoeconomy.atm.bypass`. Settings: `atms` and `cash.require-atm` in `config.yml`.
* **Train fares.** With [AutomatedTrains](../AutomatedTrains) installed, a train's owner sets `/train fare 5 GLD 10 SLV` and riders pay
  with a banknote in any listed currency when they get into a cart (notes only, never wallet money). The price goes to the owner and
  the change comes back as a new note, in the currency the rider paid with. GeoEconomy only supplies the parsing and the paying
  (`GeoEconomyPlugin#fares()`, which AutomatedTrains calls by reflection); everything else is in AutomatedTrains.

## Circuit breaker

If a pool's price moves by more than 50% within an hour, trading in that pool pauses for 15 minutes (adding and removing liquidity
still works). The market list, trade screen and `/pool info` show the pause. See `safety.circuit-breaker-*` in `config.yml`.

## Backups

The database is copied into `plugins/GeoEconomy/backups` when the server starts and every 6 hours, keeping the newest 10
(`backups` in `config.yml`). `/eco backup` makes one now. To restore, stop the server and replace `geoeconomy.db` with a copy (and
restore ExileBounty's database from the same time, because bounty money is held in GeoEconomy's escrow).

## Chest shops

Built in, and every shop picks its own currency. Place a wall sign on a chest or barrel; **line 1 picks the kind**:

| Line 1 | What it does | Line 2 | Line 3 | Line 4 |
|---|---|---|---|---|
| `[Shop]` | **Sells** what is in the chest | how many per purchase | price, e.g. `10 GLD` | optional second price, e.g. `60 SLV` |
| `[Buy]` | **Buys** the item you are holding; you pay, the chest collects it | how many per sale | price | optional second price |
| `[Barter]` | **Swaps** the chest's item for another item | how many you give | what you want back, e.g. `2 iron_ingot` | |

The sign fills itself in. **Shops are paid in banknotes** (`shops.payment: notes`, the default): the customer holds a banknote
and **right-clicks the sign**. A shop with two prices takes whichever currency the note is in (a gold note pays the gold
price, a silver note the silver price); the note is used up and the **change comes back as a new note**. A `[Buy]` shop
pays the seller with a banknote made from the owner's wallet, so the owner needs money in the currency but never needs to
carry notes. Paying with a note leaves nothing in the public ledger. Barter shops involve no money at all. The owner is paid
even offline, and if anything can't happen (no stock, no room, a full chest, an owner who can't pay, a note that is
worthless, a savings bond, in the wrong currency or worth too little) nothing changes and the note stays valid.
Issuers' **taxes** apply: the customer pays the listed price and the seller gets it less the issuer's tax, which
goes into the currency's bank. `shops.payment: both` lets customers with no note pay from their wallet, and `wallet` is the
old behaviour; shops fall back to the wallet by themselves if `cash.enabled` is false, so they never stop working.

Only the owner can open the chest or break the shop, however the chest is opened; hoppers can't pull stock out, nobody can
place a chest beside it to join it into a double chest, and explosions skip shop blocks. `/shop` explains it in-game and
`/shop list` lists yours.

### Reinforced signs

Shops, toll signs and gates, tip jars and ATMs are all protected the same way, and the protection covers more than players
breaking blocks. Besides players and explosions, they also hold against **pistons** (a piston can't push a toll door, crush
it, or shove away the block under a toll sign), **fire**, **mobs** (a wither, or a zombie breaking a door), and **hoppers** on
a tip jar's chest or an ATM's barrel. Nobody can **edit** these signs once they exist (no editor, no dye, glow ink or honeycomb, in either hand), and they must be written on the front. A toll gate also **can't be opened for free**: by hand, by a mob, or by redstone. The
whole door counts (both halves), and so does the block under a toll door and the block a toll sign stands on or hangs from;
the owner breaking one of those takes the toll down with it so no stale toll is left behind.

## The menu

`/economy` (alias `/geo`) opens a chest menu; `/market` opens it on the markets.

* **Hub** - your wallet, the list of currencies, the markets, your loans, your liquidity, your shops, and
  shortcuts for paying and founding a currency (those two give you a clickable chat line, since they need
  typed text).
* **Wallet** - every currency you hold, biggest first, with your share of its supply and what it is worth.
  Click one for its page.
* **Currencies** - every currency, most-held first, with issuer, supply, bank, **fee and shop tax**, holders and
  what *you* hold. Click one for its page.
* **A currency's page** - who issued it and when, how much exists and where it is (wallets, markets, bank),
  your balance, its markets with their rates, and its **public ledger** (paged, newest first). The issuer also
  gets shortcuts for the bank, the fee, the shop tax and the savings-bond interest.
* **Your liquidity** - the pools you have a stake in, with your share and its value. Click one to trade in it.
* **Adding and taking out liquidity** - the trade screen shows your stake and has a button for the liquidity screen: add buttons that
  put in a share of the most you can add (the two currencies go in at the pool's ratio) and buttons that take out 25%, 50% or 100% of
  your stake, each showing what goes in or comes back. On a pool whose issuer still holds most of a currency, the first click only
  warns and a second click on the same button adds. An issuer's locked stake shows how long it stays locked.
* **Cash** - the currency page has a Withdraw cash button: buttons that take 10% / 25% / 50% / as much as one note holds out as a
  paper banknote, and one that cashes the banknote in your hand.
* **Payment requests** (`/request` with nothing after it, or *Payment requests* in the hub) - the requests other players sent you (click
  one to pay or decline) and the ones you sent (click one to take it back), with tabs between them. *Ask someone to pay you* walks
  through picking an online player, a currency and an amount with plus and minus buttons (shift-click for ten times as much). To ask
  someone who is offline, or to add a note, use the command.
* **Offer a loan** (`/loan offer` with nothing after it, or the book in the loans menu) - one screen for every term: the currency
  and amount you lend, the interest and number of days (click to step through the allowed values, right-click to go back), who may
  take it (anyone, or one online player) and optional collateral in any currency. The book shows exactly what the borrower would
  repay; clicking it makes the offer and holds the money.
* **Open a market** (`/pool open` with nothing after it, or *Open a new market* in your pools) - pick two currencies and how much of
  each you put in; the amounts set the opening rate, shown before you open. If the pair is risky (the issuer still holds most of a
  currency) the first click on Open only warns, like the command.
* **A currency's icon** - the issuer gets a button on the currency page that opens a grid of items to pick from, or uses the item
  in their hand.
* **Find an ATM** (hub) - every ATM on the server, nearest first, with its owner, fee and place; click one to point your compass at
  it. With `cash.require-atm` on, the currency page's cash button leads here instead of to the old cash screen (which is still the
  way to make notes when the commands are allowed).
* **Your shops** - every chest shop you own, with what it sells or buys, the price and where its sign is.
* **Markets** - every pool with both rates, depth and your holdings. Click one to trade it.
* **Trade** - for the two currencies of a pool, buttons that pay away 10% / 25% / 50% / everything of
  what you hold of one into the other, each showing what you would get *right now*, and a **Type an amount** button for each side:
  the screen closes, you type the amount in chat (`all` and `cancel` work), and it trades exactly that. The screen redraws
  after each click. The menu is read-only: items can't be taken out, dragged in, or shift-clicked.

## Vault, and plugins that only know one currency

Classic Vault can only carry **one** currency, and there is no default one. So plugins that only talk
Vault (like ExileBounty) see the single currency named in `vault.currency` in `config.yml`; until you set it,
GeoEconomy doesn't offer a Vault economy at all. Everything inside GeoEconomy - pay, exchange, shops, the menu -
works in every currency regardless.

Classic Vault can only add and remove money, so through it a **deposit mints** new units and a **withdrawal
burns** them, and the currency's supply follows. A shop plugin that charges a buyer and pays a seller nets
out to nothing; a reward plugin grows the supply, and a fee (such as ExileBounty's placement fee) shrinks it.

## For other plugins

Plugins that only know classic Vault see one currency (`vault.currency`). A plugin that wants to work in **every**
currency can call `GeoEconomyPlugin.ledger()` directly. ExileBounty does, as an optional dependency:

* `Ledger.escrowAccount(name)` and `registerSystemAccount(...)` give a plugin an account to hold money in trust. It still
  counts toward the currency's supply, so nothing is created or destroyed while it holds it, and the public ledger shows it
  as `system:<name>`.
* `Ledger.escrow(payer, escrow, currency, amount, fee, note)` takes `amount + fee` from a player in one step: the amount
  into the escrow account, the fee into the currency's bank. `Ledger.payIntoBank(reason, from, currency, amount)` moves a
  toll or penalty into the bank. Payouts and refunds are ordinary `Ledger.transfer(...)` calls out of the escrow account,
  which work for offline players too.

## Installing

1. Install **Vault** and put `GeoEconomy-1.0.0.jar` (Paper 26.1.2) or `GeoEconomy-1.0.0-paper-26.2.jar`
   (Paper 26.2) in `plugins/`.
2. Remove any other economy plugin.
3. Start the server. `config.yml` and `messages.yml` are created in `plugins/GeoEconomy/`.
4. If you use ExileBounty or any other Vault-only plugin, create the currency you want it to use and put its
   name in `vault.currency`, then `/eco reload`.

The SQLite driver is downloaded by Paper's library loader on first start, so the server needs internet
access once.

## Commands

Every part of every command completes with Tab: the subcommands, players, currencies, free symbols and supplies when founding one, fee, tax and bond percentages up to their caps, loan days, page numbers, and the ids of your own loans and requests. Names, amounts and icons are typed, not suggested. A symbol such as `€` or `$` no longer shows the command in red.

| Command | Permission (default) |
|---|---|
| `/balance [player]`, `/pay <player> <amount> [currency]` | `geoeconomy.balance`, `.balance.others`, `.pay` (everyone) |
| `/currency create <name> <symbol> <supply>`, `list`, `info <c>`, `quote <from> <to> <amount>`, `ledger <c> [page]` | `geoeconomy.currency`, `.currency.create` (everyone) |
| `/currency set <c> fee|tax|bond <percent>`, `set <c> icon <item>`, `set <c> description <text>` | the issuer only |
| `/currency bank <c>`, `bank <c> pay <player> <amount>`, `bank <c> deposit <amount>` | the issuer only |
| `/pool open <A> <amountA> <B> <amountB>`, `add <c> <amount> <other>`, `remove <A> <B> <percent>`, `shares`, `list`, `info <A> <B>` | `geoeconomy.pool` (everyone) |
| `/exchange [<from> <to> <amount>]` (no arguments opens the market menu) | `geoeconomy.exchange` (everyone) |
| `/economy`, `/market` | `geoeconomy.menu` (everyone) |
| `/loan ...` (see Loans below), `/loans` | `geoeconomy.loan` (everyone) |
| `/shop`, `/shop list` and the `[Shop]` / `[Buy]` / `[Barter]` signs | `geoeconomy.shop.create` (everyone) |
| `/eco give|take <player> <amount> <currency>`, `/eco delete <currency> [confirm]`, `/eco reload` | `geoeconomy.admin` (op) |

### Removing a currency

`/eco delete <currency>` shows what removing it would destroy (units in wallets and the bank, pools, shops). Only
`/eco delete <currency> confirm` does it, and **it cannot be undone**.

* Every balance, the bank, escrow held in it, and its public ledger disappear, and so does its supply.
* **No other currency loses a unit.** A pool with the removed currency is dissolved and the *other* side is paid out to the pool's
  liquidity providers in proportion to their shares (rounding dust goes to that currency's bank). The providers only lose the removed side.
* A chest shop with a second price in another currency keeps that price; a shop that only priced in the removed currency is closed
  (the chest and stock are untouched, the sign says `[Closed]`).
* If it was the `vault.currency`, the Vault economy is switched off until you set another one.
* Open menus are closed, the server is told, and other plugins get a `CurrencyDeletedEvent` (ExileBounty closes its bounties in it).
* The name and symbol can be used again, and start completely clean.

`/eco give` moves units **out of the currency's bank** to a player and `/eco take` moves them back, so
staff never create or destroy currency. `geoeconomy.shop.admin` (op) lets staff open and break any shop.

## Loans

Players lend to each other in **any currency**, on terms the lender chooses. `/loan` opens the menu (or press *Loans* in `/economy`).

```
/loan offer <amount> <currency> <interest%> <days> [to <player>] [collateral <amount> <currency>]
/loan list | mine | info <id>
/loan accept <id>
/loan repay <id> [amount]         (no amount = as much as you can)
/loan cancel <id>                 take back an offer nobody accepted
/loan forgive <id>                write off what you are still owed
```

* **The lender sets the terms:** the amount, a *flat* interest for the whole loan (not per day; capped by `loans.max-interest-percent`),
  the number of days, optionally one named borrower (`to`), and optionally a **collateral** in any currency the borrower must lock.
* **Offers are always real:** the principal leaves the lender's wallet when they make the offer and waits in an escrow account, so an offer
  can never be unpayable. Taking it back returns it.
* **Taking a loan:** the borrower receives the principal, locks any collateral, and owes principal + interest.
* **Repaying:** any time, in parts. Paying it all returns the collateral.
* **When it falls due** the debt is collected from the borrower's wallet (`loans.collect-on-due`). If that isn't enough the loan is **in default**:
  with collateral, the lender keeps the collateral and the debt is cleared; without collateral, the rest stays on record, the borrower can
  still pay it, and the lender can forgive it. Defaults are written to the currency's **public ledger**.
* **Currencies come and go:** if staff remove a currency, loans in it are voided, and collateral held in it is lost (the loan carries on without it).
* No currency is created or destroyed by loans: every unit is either in a wallet or in the loans escrow account.

Limits in `config.yml` under `loans:`; permission `geoeconomy.loan` (everyone by default).

## Building

```bash
./gradlew build                                   # Paper 26.1.2 -> build/libs/GeoEconomy-1.0.0.jar
./gradlew build -PpaperApi=26.2.build.135-stable -PapiVersion=26.2
                                                  # Paper 26.2   -> build/libs/GeoEconomy-1.0.0-paper-26.2.jar
```

Prebuilt copies of both jars are in `dist/`.

## Configuration

`config.yml` holds only the **server's limits**; the real terms are set by players in the game.

* `safety`, `founding`, `upkeep`: the limits and costs described above.
* `currencies`: supply bounds, the issuer's starting share, the per-player limit, and what a symbol may contain
  (`symbols.allow-special`, `max-length`, `allow-other-alphabets`).
* `exchange`: the fee a new currency starts with (`fee-percent`), the **cap** issuers may set (`max-fee-percent`),
  how much of each fee stays in the pool for liquidity providers (`liquidity-fee-share-percent`, default 50), and the
  smallest pool that may be opened.
* `shops`: on/off, per-player limit, the **cap** on an issuer's shop tax (`max-tax-percent`) and how customers pay
  (`payment`: `notes` (default), `wallet` or `both`).
* `ledger`: what counts as a big move for the public ledger (`big-move-percent`) and how many entries to keep.
* `vault.currency`, `display.reference-currency`, `pay`, `history`, and the menu's trade percentages.

`messages.yml` holds every message (MiniMessage). `/eco reload` re-reads both.

## Status

Compiles cleanly against both API lines (Paper 26.1.2 and 26.2) and has unit tests for the pool maths, the ledger
(founding, banks, direct and two-hop routing, fees and taxes, liquidity, the public ledger, persistence, and every unit
accounted for across wallets, banks and pools after thousands of random operations), loans, requests, fares, banknotes
and ATMs, symbols and the message keys.

Booted on real **Paper 26.1.2** and **Paper 26.2** servers with simulated players, the **real Vault 1.7.3 jar** and
ExileBounty, including a restart: over 900 checks pass on both, covering the real command trees and tab-completion,
fees and taxes, pools, shops (sell, buy and barter, with real chests and signs), tolls, tip jars, loans, requests,
banknotes and ATMs (typed and partial exchanges, combining, the 0.10 floor and the 0.01 minimum fee), the menus, the
Vault bridge and ExileBounty payments.

**Not covered by those checks:** how the menus and the type-it-in-chat prompt look and feel to a person in a real
client, wind-charge toll gates, and hoppers on shop chests. Those were checked by hand only.

## Not included (yet)

Shared or transferable banks (co-issuers, handing a currency to someone else), per-currency liquidity-fee splits,
taxes on plain `/pay`, and a leaderboard.
