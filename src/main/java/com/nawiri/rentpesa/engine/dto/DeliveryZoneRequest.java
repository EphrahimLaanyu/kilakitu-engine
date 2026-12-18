package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What an administrator sends when creating or changing a delivery zone.
 *
 * Deliberately not the entity itself: accepting DeliveryZone directly would let
 * a request set the id and overwrite whichever row it named, and would silently
 * accept fields that are not the caller's to set.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeliveryZoneRequest {
    /** Stable key the clients send back, e.g. "nairobi". Immutable once created. */
    private String code;
    private String name;
    /** Whole shillings. Zero means free delivery to this zone. */
    private Integer fee;
    private String estimate;
    /** Order totals at or above this get free delivery. Zero disables it. */
    private Integer freedeliveryabove;
    /** 1 selectable, 0 retired. */
    private Integer status;
    /** Lower sorts first in the customer's list. */
    private Integer priority;

    /** Whether customers in this zone may pay on delivery (V16). Null leaves it unchanged (true on create). */
    private Boolean payondelivery;
}
