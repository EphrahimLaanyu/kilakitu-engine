package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;

import java.io.Serializable;
import java.sql.Timestamp;
import java.util.List;

import static jakarta.persistence.FetchType.EAGER;

@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_order")
public class Order implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private int userfk;
    private String productid;
    private String quantities;
    private String paybillref;
    private String orderid;
    private int totalcost;
    private int status;
    private int amountpaid;
    private int balance;
    private String paymenttag;
    private String saleagent;
    private int offer;
    private String deliveryaddress;
    private String platform;

    /**
     * Where the order has reached on its way to the customer, held as the name
     * of a {@code FulfilmentStatus}. Separate from {@code status}, which records
     * what happened to the money.
     */
    private String fulfilmentstatus;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp fulfilmentupdatedat;

    /** Why the order was cancelled or returned, shown to the customer. */
    @Column(length = 500)
    private String fulfilmentnote;

    /** Set once, when stock for this order has been put back on the shelf. */
    private Boolean stockreleased;

    /**
     * True when this order took stock off the shelf. Every order placed by
     * this version reserves at checkout, prepaid ones included, so the same
     * last unit cannot be paid for twice. Null on orders placed before the
     * upgrade; see PaymentSettlement#stockWasTaken for how those are read.
     * Cancelling only ever puts back stock that was actually taken.
     */
    private Boolean stockreserved;

    /**
     * Money actually received and verified with Safaricom (STK query or paybill
     * confirmation). Separate from {@code amountpaid}, which is what the
     * customer was asked to pay at checkout. {@code balance} is always
     * {@code totalcost - amountreceived}. Null on orders placed before the
     * upgrade until the V4 migration backfills it.
     */
    private Integer amountreceived;

    /** The delivery zone the customer chose, held as its stable code. */
    private String deliveryzone;

    /** What this order paid for delivery, priced by the server at checkout. */
    private int deliveryfee;

    /** The promo code this order used (V16), upper-case, or null. */
    private String promocode;

    /** Shillings the promo code took off the goods; null or 0 for none. */
    private Integer promodiscount;
    //private int tag;
    /**
     * When we asked this customer to review what they bought. Stamped once and
     * never cleared, so a restart or a re-run can never text them twice.
     */
    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp reviewrequestedat;

    @JsonFormat(pattern = "dd MMMM yyyy")
    private Timestamp orderdate;
    // ---- delivery confirmation (V20) -------------------------------------
    // The six-digit code the customer reads out to the rider. Only the hash is
    // kept: the code itself exists on the customer's phone and nowhere else, so
    // that nobody inside the business can confirm a delivery without them.

    // Never sent to any app. A bcrypt hash of a six-digit code can be cracked
    // offline by anyone who sees it (staff screens, the live admin feed), which
    // would let a delivery be confirmed without the customer.
    @JsonIgnore
    private String deliverycodehash;

    private Timestamp deliverycodeissuedat;

    /** Wrong codes tried against this order. Five locks it. */
    private Integer deliverycodeattempts;

    /** Set when the attempt limit is hit; a manager override clears the lock. */
    private Timestamp deliverycodelockeduntil;

    /** Re-sends of the text, capped so the code cannot be used to spam a phone. */
    private Integer deliverycodesentcount;

    private Timestamp deliverycodelastsentat;

    /** When the customer's code was accepted. Null means unproven delivery. */
    private Timestamp deliveryconfirmedat;

    /** Who typed the code, or who overrode it. */
    private String deliveryconfirmedby;

    /** Required when delivery is confirmed without a code. */
    private String deliveryoverridereason;

    @OneToOne(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "userfk", referencedColumnName = "id", insertable = false, updatable = false)
    private User user;
    @OneToMany(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "orderfk", referencedColumnName = "id", insertable = false, updatable = false)
    private List<OrderDetail> orderDetails;
}
