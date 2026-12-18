package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * What a person running this shop needs to know when they open the admin.
 *
 * The screen it replaced showed three counts and two pie charts: a pie of
 * individual customers labelled with their phone numbers, and a pie of payment
 * statuses labelled "Orders Overview". None of it said what to do next, and the
 * one tile that should have - "Stock Levels Below 5 Units" - read 0 while 195
 * products were low.
 *
 * Every field here answers a question somebody actually asks:
 *   how is trade today, what is waiting for me, what must I reorder,
 *   and is anything quietly going wrong.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShopMetrics {

    // ---- trade ----------------------------------------------------------
    private long ordersToday;
    private long ordersThisWeek;
    private long ordersThisMonth;

    /** Money Safaricom has actually confirmed, not what was asked for. */
    private long revenueToday;
    private long revenueThisWeek;
    private long revenueThisMonth;

    // ---- waiting for someone -------------------------------------------
    /** Placed or confirmed but not yet packed, dispatched or delivered. */
    private long ordersAwaitingAction;
    /** Paid for but not yet sent. */
    private long ordersPaidNotDispatched;
    /** Payments Safaricom has not resolved either way. */
    private long paymentsPending;

    // ---- the catalogue --------------------------------------------------
    private long productsVisible;
    private long productsOutOfStock;
    /** Visible, in stock, but down to the last few. The tile that read 0. */
    private long productsLowStock;

    /**
     * The threshold behind productsLowStock, so the dashboard can say what
     * "low" currently means instead of printing a number that was true when
     * the screen was written. Changed by the shop in Settings.
     */
    private int lowStockThreshold;
    /** Visible with no usable photograph - these look broken to a shopper. */
    private long productsWithoutImage;

    // ---- the customers --------------------------------------------------
    private long customersTotal;
    private long customersVerified;
    /**
     * People who filled in the sign-up form and never completed verification.
     * They wanted to buy and could not. On the live data this was 85 of 112,
     * and nothing in the admin said so.
     */
    private long customersStalledAtVerification;

    /**
     * How customers are choosing to pay. On the live data 24 orders were
     * M-Pesa, 10 Cash and 6 Pay on delivery - which is why 19 orders show
     * nothing received. That is not a fault, and the screen should say so
     * rather than let the shop look unpaid.
     */
    private long ordersByMpesa;
    private long ordersByCash;
    private long ordersByPayOnDelivery;

    // ---- what just happened ---------------------------------------------
    private List<RecentOrder> recentOrders;

    /** Who spends the most, by money actually received. */
    private List<Customer> topCustomers;
    /** Who joined most recently, and whether they ever got through. */
    private List<Customer> newCustomers;
    /**
     * People stuck at verification, by name. Not a number to worry about - a
     * list to act on: each one can be rung or sent a fresh code.
     */
    private List<Customer> stalledCustomers;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Customer {
        private int id;
        private String name;
        private String phone;
        private String email;
        private boolean verified;
        private long orders;
        /** Money confirmed from this customer. */
        private long received;
        /** What their orders came to, confirmed or not. */
        private long owed;
        private String joined;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RecentOrder {
        private String orderid;
        private String customer;
        private long total;
        private long received;
        private String paymentTag;
        private String fulfilment;
        private String placedAt;
    }
}
