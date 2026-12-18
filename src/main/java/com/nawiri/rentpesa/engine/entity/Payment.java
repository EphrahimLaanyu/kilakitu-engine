package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.io.Serializable;
import java.sql.Timestamp;

import static jakarta.persistence.FetchType.EAGER;

@Data
@NoArgsConstructor
@Entity
@Table(name = "tbl_payment")
public class Payment implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int userfk;
    private int orderfk;
    private int amount;
    private String transactionid;
    private String paymenttag;
    private String paymentreceipt;
    private String mpesaexpressresponsecode;
    private String mpesaexpressresponsedescription;
    private String mpesaexpressmerchantrequestid;
    private String mpesaexpresscheckoutrequestid;
    private String mpesaexpressreceiptnumber;
    private String mpesaexpresstransactiondate;
    private String mpesaexpressamount;
    private String paymentstatus;
    private String status;
    private String customerfirebasetoken;
    private String hostfirebasetoken;
    private String platform;
    /**
     * The phone the STK prompt was sent to (V15). When Safaricom pays a prompt
     * whose reply we never got, the callback is matched to its order by amount;
     * with many same-priced orders in a flash sale this tells them apart.
     */
    private String payerphone;

    /** When the STK prompt was requested. Drives reconciliation of silent payments. */
    private Timestamp createdat;

    /** How many times the reconciler has asked Safaricom about this payment. */
    private Integer checkattempts;

    /** When the reconciler last asked Safaricom about this payment. */
    private Timestamp lastcheckedat;
    @Column(insertable=false, updatable=false)
    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp processingdate;
    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "userfk", referencedColumnName = "id", insertable = false, updatable = false)
    private User user;
    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "orderfk", referencedColumnName = "id", insertable = false, updatable = false)
    private Order product;
}
