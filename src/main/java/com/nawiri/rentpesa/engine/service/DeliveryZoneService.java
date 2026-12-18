package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.DeliveryZone;

import com.nawiri.rentpesa.engine.dto.DeliveryZoneRequest;

import java.util.List;

public interface DeliveryZoneService {
    /** Every zone a customer may choose, cheapest first within priority. */
    List<DeliveryZone> findAllActive();

    /**
     * The zone matching this code, or the cheapest active zone when the code is
     * missing or unknown, so an older client can never block a checkout.
     */
    DeliveryZone resolve(String code);

    /** What this order actually pays for delivery, after any free-delivery threshold. */
    int feeFor(DeliveryZone zone, int itemsTotal);

    /** Every zone including retired ones, for the admin screen. */
    List<DeliveryZone> findAllForAdmin();

    /** Adds a zone. The code must be new and the fee must not be negative. */
    DeliveryZone create(DeliveryZoneRequest request);

    /**
     * Changes a zone. The code is not editable: the clients and every existing
     * order refer to zones by code, so changing it would orphan both.
     */
    DeliveryZone update(int id, DeliveryZoneRequest request);

    /**
     * Retires a zone so customers stop being offered it. Never deletes the row -
     * past orders name the zone they were delivered to, and a deleted zone turns
     * those records into a dangling reference.
     */
    DeliveryZone retire(int id);
}
