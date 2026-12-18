package com.nawiri.rentpesa.engine.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/** One shop setting. Text in, parsed by the service on the way out. */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_setting")
public class Setting implements Serializable {

    @Id
    @Column(name = "skey", length = 60)
    private String skey;

    @Column(name = "svalue", length = 500)
    private String svalue;

    private Timestamp updatedat;

    /** Who changed it. A setting that alters what customers are told should
     *  not change without a name against it. */
    private String updatedby;
}
