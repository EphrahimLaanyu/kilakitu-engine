package com.nawiri.rentpesa.engine.dto;

import com.nawiri.rentpesa.engine.entity.Order;

/**
 * Payload sent on {@link com.nawiri.rentpesa.engine.serviceimpl.OrderEventPublisher#ADMIN_TOPIC}.
 *
 * CREATED means a new order just landed and needs packing - worth an alert.
 * STATUS_CHANGED covers everything else; staff usually triggered those
 * themselves from another tab, so a refreshed view is enough, no alert needed.
 */
public record AdminOrderEvent(String type, Order order) {
    public static final String CREATED = "CREATED";
    public static final String STATUS_CHANGED = "STATUS_CHANGED";
}
