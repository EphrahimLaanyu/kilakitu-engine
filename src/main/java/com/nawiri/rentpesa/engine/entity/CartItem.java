package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * One line of a cart: a product and how many.
 *
 * Deliberately no price and no name. Everything the shopper sees is read from
 * the catalogue when they look, so a cart left for a week shows this week's
 * price and a tampered cart cannot carry a discount into checkout.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_cart_item")
public class CartItem implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int cartfk;
    private int productfk;
    private int quantity;
    private Timestamp addedat;
}
