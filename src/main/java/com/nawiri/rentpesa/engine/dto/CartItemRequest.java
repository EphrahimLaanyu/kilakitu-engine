package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Add a product to the cart, or set how many of it are in there.
 *
 * {@code quantity} is the new absolute quantity, not a delta. A delta needs the
 * client and the server to agree on what the quantity was, and they do not when
 * the same account has the shop open on a phone and a laptop.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CartItemRequest {
    private int productId;
    private int quantity;
}
