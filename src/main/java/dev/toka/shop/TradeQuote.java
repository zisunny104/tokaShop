package dev.toka.shop;

/** The item and price accepted in a confirmation, independent of display names. */
record TradeQuote(Product product, boolean buying, int taxPercent) {
    boolean matches(Product current, int tax) {
        if (current == null || !product.key().equals(current.key()) || !product.id().equals(current.id())
                || product.damage() != current.damage() || product.pack() != current.pack()) return false;
        return buying ? current.canBuy() && product.buy() == current.buy() && taxPercent == tax
                : current.canSell() && product.sell() == current.sell();
    }
}
