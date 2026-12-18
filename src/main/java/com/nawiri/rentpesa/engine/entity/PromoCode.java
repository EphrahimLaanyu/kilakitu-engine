package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * A code that takes money off a checkout (V16). Checked and applied only by
 * PromoService on the server: the storefront shows the discount, it never
 * decides it.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_promo_code")
public class PromoCode implements Serializable {

    public static final String PERCENT = "PERCENT";
    public static final String FIXED = "FIXED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    /** Always stored upper-case; customers type it any way they like. */
    @Column(unique = true, length = 40)
    private String code;
    private String description;
    private String kind;

    /** Percent (1-90) for PERCENT, shillings for FIXED. */
    private int amount;

    /** Smallest qualifying spend, in shillings, before the discount. */
    private int minspend;

    /** Most a PERCENT code takes off, in shillings. Null for no cap. */
    private Integer maxdiscount;
    private Timestamp startsat;
    private Timestamp endsat;

    /** Most redemptions in total. Null for no limit. */
    private Integer maxuses;

    /** Live redemptions. Written only by PromoCodeRepository's single-statement updates. */
    @org.hibernate.annotations.ColumnDefault("0")
    @Column(name = "uses", insertable = false, updatable = false)
    private int uses;
    private int perphonelimit;

    /** False: items already on a deal are not discounted again. */
    private boolean includedeals;
    private int status;
    private String createdby;
    private Timestamp createdat;
}
