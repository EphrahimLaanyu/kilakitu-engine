package com.nawiri.rentpesa.engine.dto;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Where an order has reached on its way to the customer.
 *
 * This is deliberately separate from {@code Order.status}, which records what
 * happened to the money. An order can be paid and still be sitting in the
 * warehouse, and a pay-on-delivery order is dispatched long before it is paid.
 */
public enum FulfilmentStatus {

    /** Created by the customer. Nobody has looked at it yet. */
    PLACED("Order placed", "We have received your order and will confirm it shortly."),

    /** Someone has checked stock and accepted the order. */
    CONFIRMED("Confirmed", "Your order is confirmed and is being prepared."),

    /** Picked and packed, waiting for a rider. */
    PACKED("Packed", "Your order is packed and ready to leave our store."),

    /** With the rider, on its way. */
    DISPATCHED("Out for delivery", "Your order is on its way to you."),

    /** Handed to the customer. */
    DELIVERED("Delivered", "Your order has been delivered. Thank you for shopping with KilaKitu."),

    /** Called off before delivery. Stock goes back on the shelf. */
    CANCELLED("Cancelled", "Your order has been cancelled."),

    /** Came back after delivery. Stock goes back on the shelf. */
    RETURNED("Returned", "Your return has been received.");

    private final String label;
    private final String customerMessage;

    FulfilmentStatus(String label, String customerMessage) {
        this.label = label;
        this.customerMessage = customerMessage;
    }

    public String label() {
        return label;
    }

    public String customerMessage() {
        return customerMessage;
    }

    /** Statuses that end the order's journey; nothing follows them. */
    public boolean isFinal() {
        return this == DELIVERED || this == CANCELLED || this == RETURNED;
    }

    /** True once the goods have physically left us. */
    public boolean hasLeftTheStore() {
        return this == DISPATCHED || this == DELIVERED || this == RETURNED;
    }

    /** True when reaching this status should put reserved stock back. */
    public boolean releasesStock() {
        return this == CANCELLED || this == RETURNED;
    }

    /**
     * Which statuses may follow this one. Orders move forward, or are cancelled
     * before they ship; they never quietly step backwards, because doing so
     * would make the customer's tracking history a lie.
     */
    public Set<FulfilmentStatus> allowedNext() {
        return switch (this) {
            case PLACED -> Set.of(CONFIRMED, CANCELLED);
            case CONFIRMED -> Set.of(PACKED, CANCELLED);
            case PACKED -> Set.of(DISPATCHED, CANCELLED);
            case DISPATCHED -> Set.of(DELIVERED, CANCELLED);
            case DELIVERED -> Set.of(RETURNED);
            case CANCELLED, RETURNED -> Set.of();
        };
    }

    public boolean canMoveTo(FulfilmentStatus next) {
        return allowedNext().contains(next);
    }

    public static FulfilmentStatus fromValue(String value) {
        return parse(value).orElseThrow(() ->
                new IllegalArgumentException("Unknown fulfilment status: " + value));
    }

    public static Optional<FulfilmentStatus> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String key = value.trim().toUpperCase(Locale.ROOT);
        return Arrays.stream(values()).filter(status -> status.name().equals(key)).findFirst();
    }

    /** The status an order starts at when it is created. */
    public static FulfilmentStatus initial() {
        return PLACED;
    }

    public static List<FulfilmentStatus> all() {
        return List.of(values());
    }
}
