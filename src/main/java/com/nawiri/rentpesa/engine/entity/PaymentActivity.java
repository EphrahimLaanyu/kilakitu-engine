package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.io.Serializable;
import java.sql.Timestamp;

import static jakarta.persistence.FetchType.EAGER;


@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_payment_activity")
public class PaymentActivity implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int userfk;
    private int orderfk;
    private String title;
    private String description;
    private String platform;
    private double amount;
    private int status;
    @JsonFormat(pattern="dd MMMM yyyy")
    private Timestamp datecreated;
    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "userfk", referencedColumnName = "id", insertable = false, updatable = false)
    private User user;
    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "orderfk", referencedColumnName = "id", insertable = false, updatable = false)
    private Order product;
}
