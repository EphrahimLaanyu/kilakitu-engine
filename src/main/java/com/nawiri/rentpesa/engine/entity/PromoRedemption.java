package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/** One order that used a promo code. released: the order gave its stock (and its use) back. */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_promo_redemption")
public class PromoRedemption implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int promofk;
    @Column(unique = true)
    private int orderfk;
    private int userfk;
    private int discount;
    private boolean released;
    private Timestamp createdat;
}
