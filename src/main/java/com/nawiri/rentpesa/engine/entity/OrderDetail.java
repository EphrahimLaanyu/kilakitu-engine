package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.io.Serializable;

import static jakarta.persistence.FetchType.EAGER;

@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_order_details")
public class OrderDetail implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int orderfk;
    private int productfk;
    private int quantity;

    /**
     * Unit price this line was sold at, when the order recorded one (retailer
     * credit orders, V14). Null on ordinary orders, which price from the
     * product. Kept on the line because a wholesale price changed next week
     * must not change what a retailer already owes for this order.
     */
    private Integer unitprice;

    /** The timed deal this line was sold under (V16), so a released order gives its units back. */
    private Integer dealfk;
    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "productfk", referencedColumnName = "id", insertable = false, updatable = false)
    private Product product;
}
