package com.nawiri.rentpesa.engine.dto.shop;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.nawiri.rentpesa.engine.entity.Product;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Request and response shapes for timed deals, promo codes, the watchlist,
 * catalogue browsing and the admin overview (V16).
 *
 * Every time is an ISO-8601 instant ("2026-11-20T09:00:00Z"). Every response
 * that drives a countdown carries the server's own clock as {@code now}, so a
 * phone whose clock is wrong still counts down to the right moment.
 */
public final class ShopDtos {

    private ShopDtos() {}

    // ---- deals ------------------------------------------------------------------

    /** What a product carries in its JSON while it has a live or upcoming deal. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DealView(int id, String title, int price, int regularPrice, int percentOff,
                           Instant startsAt, Instant endsAt, boolean live, Integer left, Integer maxUnits) {}

    /** A deal as the storefront's deals page shows it. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DealCard(int dealId, int productId, String name, String coverimage, String category,
                           String brand, String title, int regularPrice, int dealPrice, int percentOff,
                           Instant startsAt, Instant endsAt, Integer maxUnits, int soldUnits, int left,
                           int stock, boolean soldOut) {}

    public record DealsPage(Instant now, List<DealCard> live, List<DealCard> upcoming) {}

    /** A deal as staff see it, with what it has sold. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DealRow(int id, int productId, String productName, String title, int regularPrice,
                          int dealPrice, int percentOff, Instant startsAt, Instant endsAt, Integer maxUnits,
                          int soldUnits, int left, int stock, String state, String createdBy, Instant createdAt,
                          List<String> warnings) {}

    /** startsAt may be omitted (starts now). maxUnits null for no cap. */
    public record DealRequest(Integer productId, Integer dealPrice, Instant startsAt, Instant endsAt,
                              Integer maxUnits, String title) {}

    // ---- promo codes ------------------------------------------------------------

    public record PromoItem(Integer productId, Integer quantity) {}

    public record PromoQuoteRequest(String code, List<PromoItem> items, String phone) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PromoQuoteResponse(boolean valid, String code, int discount, int itemsTotal,
                                     int itemsAfterDiscount, String message, String description) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PromoRow(int id, String code, String description, String kind, int amount, int minSpend,
                           Integer maxDiscount, Instant startsAt, Instant endsAt, Integer maxUses, int uses,
                           int perPhoneLimit, boolean includeDeals, boolean enabled, String state,
                           long totalDiscount, String createdBy, Instant createdAt) {}

    public record PromoRequest(String code, String description, String kind, Integer amount, Integer minSpend,
                               Integer maxDiscount, Instant startsAt, Instant endsAt, Integer maxUses,
                               Integer perPhoneLimit, Boolean includeDeals) {}

    public record RedemptionRow(int orderId, String orderReference, String customer, int discount,
                                boolean released, Instant at) {}

    // ---- watchlist --------------------------------------------------------------

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WatchRow(int productId, String name, String coverimage, int price, int regularPrice,
                           int stock, boolean inStock, boolean notifyRestock, boolean notifyPriceDrop,
                           int baselinePrice, Instant createdAt, DealView deal) {}

    public record WatchRequest(Integer productId, Boolean notifyRestock, Boolean notifyPriceDrop) {}

    public record WatchStatus(boolean watching, boolean notifyRestock, boolean notifyPriceDrop) {}

    public record WatchedProduct(int productId, String name, long watchers, int stock, int price) {}

    public record WatchlistStats(long watches, long customers, long alertsLast24h, long restockAlertsLast24h,
                                 long priceDropAlertsLast24h, boolean smsEnabled, List<WatchedProduct> mostWatched) {}

    public record AlertRun(int checked, int sent, int restock, int priceDrop, int throttled, boolean capped) {}

    // ---- catalogue browsing -----------------------------------------------------

    public record FacetValue(String value, int count) {}

    public record Facets(List<FacetValue> brands, List<FacetValue> storage, List<FacetValue> colors,
                         List<FacetValue> memory, List<FacetValue> conditions, List<FacetValue> categories,
                         int priceMin, int priceMax, int liveDeals) {}

    public record BrowsePage(List<Product> items, int total, int page, int size, int pages, Facets facets) {}

    // ---- admin overview ---------------------------------------------------------

    /** level: "ok", "info", "warning" or "problem". link: the admin route that fixes it. */
    public record Check(String level, String area, String message, String link) {}

    public record Overview(Instant now, List<Check> checks, Map<String, Object> orders,
                           Map<String, Object> stock, Map<String, Object> deals, Map<String, Object> promos,
                           Map<String, Object> payOnDelivery, Map<String, Object> retailers,
                           Map<String, Object> watchlist) {}
}
