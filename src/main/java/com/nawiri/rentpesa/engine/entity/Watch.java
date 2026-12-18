package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * A signed-in customer watching a product (V16): they get an SMS when it comes
 * back in stock or its price drops below the lowest price they were told about.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_watch", uniqueConstraints = @UniqueConstraint(columnNames = {"userfk", "productfk"}))
public class Watch implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int userfk;
    private int productfk;
    private boolean notifyrestock;
    private boolean notifyprice;
    private int baselineprice;
    private boolean wasinstock;
    private Timestamp lastnotifiedat;
    private Timestamp createdat;
}
