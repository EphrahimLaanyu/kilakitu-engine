package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * One product sold at a special price for a fixed window (V16).
 *
 * Live when status is 1 and startsat <= now < endsat. maxunits, when set,
 * caps how many units go at the deal price; soldunits counts them and is only
 * ever changed by DealRepository's single-statement updates, so two buyers
 * cannot both take the last deal unit.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_deal")
public class Deal implements Serializable {

    public static final int ACTIVE = 1;
    public static final int CANCELLED = 0;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int productfk;
    private String title;
    private int dealprice;
    private Timestamp startsat;
    private Timestamp endsat;
    private Integer maxunits;

    /** Written only by DealRepository#claim / #giveBack, never by saving the row. */
    @JsonIgnore
    @org.hibernate.annotations.ColumnDefault("0")
    @Column(name = "soldunits", insertable = false, updatable = false)
    private int soldunits;

    private int status;
    private String createdby;
    private Timestamp createdat;

    public boolean isLiveAt(long nowMillis) {
        return status == ACTIVE && startsat.getTime() <= nowMillis && nowMillis < endsat.getTime();
    }
}
