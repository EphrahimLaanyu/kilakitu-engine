package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/** One watchlist SMS that was sent: kind is RESTOCK or PRICE_DROP. */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_watch_alert")
public class WatchAlert implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int watchfk;
    private int userfk;
    private int productfk;
    private String kind;
    private int price;
    private Timestamp sentat;
}
