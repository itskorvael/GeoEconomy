package io.github.itskorvael.geoeconomy.shop;

/** What a shop does. */
public enum ShopType {
    /** The owner sells the chest's stock for money. Sign: {@code [Shop]}. */
    SELL,
    /** The owner buys an item for money and keeps what they receive in the chest. Sign: {@code [Buy]}. */
    BUY,
    /** The owner swaps the chest's stock for a quantity of another item. Sign: {@code [Barter]}. */
    BARTER
}
