package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.Product;

/**
 * One checkout line as the server priced it: the product's everyday price and
 * the price actually charged, which is lower only while a deal is live.
 *
 * @param dealId the live deal the line is sold under, or null
 */
public record PricedLine(Product product, int quantity, int regularPrice, int unitPrice, Integer dealId) {

    public int lineTotal() {
        return Math.multiplyExact(unitPrice, quantity);
    }

    public boolean onDeal() {
        return dealId != null;
    }
}
