package com.nawiri.rentpesa.engine.dto;

import java.util.List;

/**
 * A whole cart.
 *
 * {@code cartToken} is echoed back ONLY for a guest cart, and it is the only
 * time the server ever hands it out - the browser keeps it and sends it back.
 * For a signed-in shopper it is null: their cart is reached with their JWT,
 * and handing them a token would recreate exactly the bearer credential this
 * change exists to remove.
 */
public record CartView(
        String cartToken,
        List<CartLineView> lines,
        int itemCount,
        int subtotal,
        boolean hasUnavailableLines) {
}
