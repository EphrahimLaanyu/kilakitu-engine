package com.nawiri.rentpesa.engine.dto.retailer;

import java.sql.Timestamp;
import java.util.List;

/**
 * Everything the retailer API sends and receives. Kept apart from the User and
 * Product entities on purpose: those are serialised by other endpoints, and the
 * wholesale price and credit details must only ever leave through these.
 */
public final class RetailerDtos {

    private RetailerDtos() {
    }

    /** The signed-in customer's own retailer standing. */
    public record Account(boolean enabled, String status, String business, String name, String phone,
                          int creditLimit, int outstanding, int pendingTotal, int available,
                          Timestamp appliedAt, Timestamp approvedAt, String note, int maxUnitsPerLine) {
    }

    /** One retailer, as staff see them. */
    public record RetailerRow(int userId, String name, String email, String phone, String business, String status,
                              int creditLimit, int outstanding, Timestamp appliedAt, Timestamp approvedAt,
                              String approvedBy, String note) {
    }

    /** A product in the retailer catalogue. */
    public record CatalogueItem(int id, String name, String brand, String category, String subcategory,
                                String coverimage, int wholesaleCost, int retailPrice, int stock) {
    }

    /** A live product, as staff see it when setting wholesale prices. */
    public record WholesaleRow(int id, String name, String category, int cost, int discount, int stock,
                               Integer wholesaleCost) {
    }

    public record OrderLine(int productId, String name, int quantity, int unitPrice, int lineTotal) {
    }

    public record RetailerRef(int userId, String business, String name, String phone) {
    }

    public record Order(int id, String reference, int status, String statusLabel, int total, int amountReceived,
                        int balance, Timestamp createdAt, String fulfilmentStatus, List<OrderLine> items,
                        RetailerRef retailer) {
    }

    // ---- requests ----

    public record ApplyRequest(String business) {
    }

    public record LineRequest(Integer productId, Integer quantity) {
    }

    public record PlaceOrderRequest(List<LineRequest> items) {
    }

    public record PayRequest(Integer amount, String phone) {
    }

    public record PayResponse(String message, int orderId) {
    }

    public record LimitRequest(Integer creditLimit) {
    }

    public record NoteRequest(String note) {
    }

    public record WholesaleRequest(Integer wholesaleCost) {
    }
}
