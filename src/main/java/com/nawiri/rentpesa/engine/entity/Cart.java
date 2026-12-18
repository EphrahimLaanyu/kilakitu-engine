package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * A shopper's basket.
 *
 * Either a guest cart, reachable only by its opaque token, or an account cart,
 * reachable only by that account's JWT. Never both: claiming a cart for an
 * account is what retires the token as a way in.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_cart")
public class Cart implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    /** Opaque and server-generated. A bearer credential for a guest cart. */
    private String carttoken;

    /** Null while the shopper is a guest. */
    private Integer userfk;

    private Timestamp createdat;
    private Timestamp updatedat;
}
