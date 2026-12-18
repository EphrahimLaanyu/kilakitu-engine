package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_paybill")
public class Paybill implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private String firstname;
    private String msisdn;
    private String transactiontype;
    private String transid;
    private String transtime;
    private int transamount;
    private String businessshortcode;
    private String billrefnumber;
    private int orgaccountbalance;
    @JsonFormat(pattern = "dd MMMM yyyy")
    private Timestamp datecreated;
}
