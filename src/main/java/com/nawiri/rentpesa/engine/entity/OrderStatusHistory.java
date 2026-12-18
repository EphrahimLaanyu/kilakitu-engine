package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * One row per fulfilment transition, so an order's history can always answer
 * who moved it, when, and why. Written on every change and never updated.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_order_status_history")
public class OrderStatusHistory implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    private int orderfk;

    /** Null for the row that records the order being created. */
    private String fromstatus;

    private String tostatus;

    /** Free text from whoever made the change: a courier name, a cancel reason. */
    @Column(length = 500)
    private String note;

    /** The admin account that made the change, or "system" for automatic ones. */
    private String changedby;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp changedat;
}
