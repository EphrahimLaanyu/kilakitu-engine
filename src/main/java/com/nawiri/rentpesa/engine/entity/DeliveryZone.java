package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * A delivery destination and what it costs to get there. Fees are held here
 * rather than in the clients so a shopper can never choose their own.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_delivery_zone")
public class DeliveryZone implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    /** Stable key the clients send back, e.g. "nairobi-cbd". */
    @Column(unique = true)
    private String code;

    private String name;

    /** What the customer pays for delivery to this zone, in whole shillings. */
    private int fee;

    /** Plain-language delivery time, e.g. "Same day if ordered before 2pm". */
    private String estimate;

    /** Order totals at or above this get free delivery. Zero disables it. */
    private int freedeliveryabove;

    /** 1 for selectable, 0 for retired. */
    private int status;

    private int priority;

    /**
     * Whether customers in this zone may pay on delivery (V16). Cash is only as
     * safe as the rider who collects it, so staff can keep it to nearby zones
     * and ask everyone further away to pay by M-Pesa. The shop-wide switch
     * (checkout.pay_on_delivery_enabled) still overrides it for a flash sale.
     */
    @Builder.Default
    private boolean payondelivery = true;
}
