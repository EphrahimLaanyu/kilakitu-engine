package com.nawiri.rentpesa.engine.dto;

/**
 * One line of a cart as the shopper sees it.
 *
 * Every field except {@code quantity} is read from the catalogue at the moment
 * the cart is opened. Nothing here is stored against the cart, so a price
 * cannot be carried forward from when the item was added, and an item that has
 * since sold out or been unpublished says so rather than quietly failing at
 * checkout.
 */
public record CartLineView(
        int productId,
        String name,
        String coverImage,
        int unitPrice,
        int discount,
        int quantity,
        int lineTotal,
        int available,
        boolean inStock,
        boolean stillSold,
        // When the deal this line is priced at ends (V16); null when not on a deal.
        java.time.Instant dealEndsAt) {
}
