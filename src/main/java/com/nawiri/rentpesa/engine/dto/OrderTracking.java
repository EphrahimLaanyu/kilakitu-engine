package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Builder;
import lombok.Data;

import java.sql.Timestamp;
import java.util.List;

/**
 * What a customer is shown when they track an order. Deliberately a narrow
 * projection: the order entity carries the full user record and every product
 * row, none of which belongs in a publicly reachable response.
 */
@Data
@Builder
public class OrderTracking {
    private String orderid;
    private String status;
    private String statusLabel;
    private String statusMessage;
    private boolean complete;
    private String note;
    private String deliveryaddress;
    private String paymenttag;
    private int totalcost;
    private int deliveryfee;
    private String deliveryzone;
    private int amountpaid;
    private int balance;

    @JsonFormat(pattern = "dd MMMM yyyy")
    private Timestamp orderdate;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp updatedat;

    /**
     * True while the order is out for delivery and waiting for the customer's
     * six-digit code, so the tracking page can remind them to have it ready.
     */
    private boolean awaitingDeliveryCode;

    private List<Step> steps;
    private List<Item> items;

    /** One stage of the journey, in order, with the ones already reached marked. */
    @Data
    @Builder
    public static class Step {
        private String status;
        private String label;
        private boolean reached;
        private boolean current;

        @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
        private Timestamp reachedat;
    }

    @Data
    @Builder
    public static class Item {
        private int productid;
        private String name;
        private String coverimage;
        private int quantity;
        private int unitprice;
    }
}
