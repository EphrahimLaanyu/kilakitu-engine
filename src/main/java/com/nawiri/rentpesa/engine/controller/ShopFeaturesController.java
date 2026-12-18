package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.DealBook;
import com.nawiri.rentpesa.engine.serviceimpl.DealService;
import com.nawiri.rentpesa.engine.serviceimpl.PromoService;
import com.nawiri.rentpesa.engine.serviceimpl.ShopOverviewService;
import com.nawiri.rentpesa.engine.serviceimpl.WatchlistService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Timed deals, promo codes, the watchlist and the admin overview (V16).
 *
 * Access is decided in SecurityConfiguration:
 *  - GET /deal/active and POST /promo/quote are public (the storefront);
 *  - /watchlist/** needs a signed-in account and acts only on that account;
 *  - every /admin path, and /overview, is ADMIN or MANAGER.
 * The acting account always comes from the token, never from a parameter.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1")
public class ShopFeaturesController {

    private final DealBook dealBook;
    private final DealService dealService;
    private final PromoService promoService;
    private final WatchlistService watchlistService;
    private final ShopOverviewService overviewService;
    private final com.nawiri.rentpesa.engine.serviceimpl.SettingsService settingsService;

    // ---- checkout options -------------------------------------------------------

    /**
     * The shop-wide checkout switches a shopper's screen needs before they
     * choose how to pay: whether pay on delivery is open at all (staff close it
     * for a flash sale) and whether promo codes are accepted. Per-zone pay on
     * delivery is on each zone in GET /delivery/zones. Checkout enforces both
     * either way; this only lets the page stop offering what will be refused.
     */
    @GetMapping("/checkout/options")
    public ResponseEntity<java.util.Map<String, Boolean>> checkoutOptions() {
        return ResponseEntity.ok(java.util.Map.of(
                "payOnDeliveryEnabled", settingsService.flag("checkout.pay_on_delivery_enabled"),
                "promoCodesEnabled", settingsService.flag("promo.enabled")));
    }

    // ---- deals ------------------------------------------------------------------

    /** Live and upcoming deals with the server's clock. From memory: safe to poll during a sale. */
    @GetMapping("/deal/active")
    public ResponseEntity<ShopDtos.DealsPage> activeDeals() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(dealBook.page());
    }

    @GetMapping("/deal/admin")
    public ResponseEntity<List<ShopDtos.DealRow>> deals(@RequestParam(value = "state", required = false) String state) {
        return ResponseEntity.ok(dealService.list(state));
    }

    @PostMapping("/deal/admin")
    public ResponseEntity<ShopDtos.DealRow> createDeal(Authentication authentication,
                                                       @RequestBody ShopDtos.DealRequest request) {
        return ResponseEntity.ok(dealService.create(request, actor(authentication)));
    }

    @PutMapping("/deal/admin/{id}")
    public ResponseEntity<ShopDtos.DealRow> updateDeal(Authentication authentication, @PathVariable("id") int id,
                                                       @RequestBody ShopDtos.DealRequest request) {
        return ResponseEntity.ok(dealService.update(id, request, actor(authentication)));
    }

    @PostMapping("/deal/admin/{id}/end")
    public ResponseEntity<ShopDtos.DealRow> endDeal(Authentication authentication, @PathVariable("id") int id) {
        return ResponseEntity.ok(dealService.end(id, actor(authentication)));
    }

    // ---- promo codes ------------------------------------------------------------

    /** What a code would take off this cart. Checkout checks again for real. */
    @PostMapping("/promo/quote")
    public ResponseEntity<ShopDtos.PromoQuoteResponse> quote(Authentication authentication, HttpServletRequest http,
                                                             @RequestBody ShopDtos.PromoQuoteRequest request) {
        Integer userId = authentication != null && authentication.getPrincipal() instanceof User user ? user.getId() : null;
        return ResponseEntity.ok(promoService.check(request, userId, clientAddress(http)));
    }

    @GetMapping("/promo/admin")
    public ResponseEntity<List<ShopDtos.PromoRow>> promos() {
        return ResponseEntity.ok(promoService.list());
    }

    @PostMapping("/promo/admin")
    public ResponseEntity<ShopDtos.PromoRow> createPromo(Authentication authentication,
                                                         @RequestBody ShopDtos.PromoRequest request) {
        return ResponseEntity.ok(promoService.create(request, actor(authentication)));
    }

    @PutMapping("/promo/admin/{id}")
    public ResponseEntity<ShopDtos.PromoRow> updatePromo(Authentication authentication, @PathVariable("id") int id,
                                                         @RequestBody ShopDtos.PromoRequest request) {
        return ResponseEntity.ok(promoService.update(id, request, actor(authentication)));
    }

    @PostMapping("/promo/admin/{id}/enable")
    public ResponseEntity<ShopDtos.PromoRow> enablePromo(Authentication authentication, @PathVariable("id") int id) {
        return ResponseEntity.ok(promoService.setEnabled(id, true, actor(authentication)));
    }

    @PostMapping("/promo/admin/{id}/disable")
    public ResponseEntity<ShopDtos.PromoRow> disablePromo(Authentication authentication, @PathVariable("id") int id) {
        return ResponseEntity.ok(promoService.setEnabled(id, false, actor(authentication)));
    }

    @GetMapping("/promo/admin/{id}/redemptions")
    public ResponseEntity<List<ShopDtos.RedemptionRow>> redemptions(@PathVariable("id") int id) {
        return ResponseEntity.ok(promoService.redemptions(id));
    }

    // ---- watchlist --------------------------------------------------------------

    @GetMapping("/watchlist")
    public ResponseEntity<List<ShopDtos.WatchRow>> watchlist(Authentication authentication) {
        return ResponseEntity.ok(watchlistService.list(actor(authentication)));
    }

    @GetMapping("/watchlist/{productId}")
    public ResponseEntity<ShopDtos.WatchStatus> watchStatus(Authentication authentication,
                                                            @PathVariable("productId") int productId) {
        return ResponseEntity.ok(watchlistService.status(actor(authentication), productId));
    }

    @PostMapping("/watchlist")
    public ResponseEntity<ShopDtos.WatchStatus> watch(Authentication authentication,
                                                      @RequestBody ShopDtos.WatchRequest request) {
        return ResponseEntity.ok(watchlistService.watch(actor(authentication), request));
    }

    @DeleteMapping("/watchlist/{productId}")
    public ResponseEntity<ShopDtos.WatchStatus> unwatch(Authentication authentication,
                                                        @PathVariable("productId") int productId) {
        return ResponseEntity.ok(watchlistService.unwatch(actor(authentication), productId));
    }

    @GetMapping("/watchlist/admin/stats")
    public ResponseEntity<ShopDtos.WatchlistStats> watchlistStats() {
        return ResponseEntity.ok(watchlistService.stats());
    }

    /** Runs the alert check now instead of waiting for the next scheduled run. */
    @PostMapping("/watchlist/admin/run")
    public ResponseEntity<ShopDtos.AlertRun> runWatchlist() {
        return ResponseEntity.ok(watchlistService.runAlerts());
    }

    // ---- overview ---------------------------------------------------------------

    @GetMapping("/overview")
    public ResponseEntity<ShopDtos.Overview> overview() {
        return ResponseEntity.ok(overviewService.overview());
    }

    private static User actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }

    /** nginx passes the caller's address in X-Real-IP; direct calls use the socket's. */
    private static String clientAddress(HttpServletRequest http) {
        String real = http.getHeader("X-Real-IP");
        return real != null && !real.isBlank() ? real.trim() : http.getRemoteAddr();
    }
}
