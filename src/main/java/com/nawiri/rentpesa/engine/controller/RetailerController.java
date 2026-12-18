package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.retailer.RetailerDtos;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.RetailerServiceImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The retailer (wholesale on credit) API.
 *
 * Access is decided in SecurityConfiguration: everything here needs a signed-in
 * account, and /admin/** needs ADMIN or MANAGER. The caller always comes from
 * the token, never from a parameter, so no request can act for another account.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/retailer")
public class RetailerController {

    private final RetailerServiceImpl retailerService;

    // ---- the signed-in customer ----

    @GetMapping("/me")
    public ResponseEntity<RetailerDtos.Account> me(Authentication authentication) {
        return ResponseEntity.ok(retailerService.account(actor(authentication)));
    }

    @PostMapping("/apply")
    public ResponseEntity<RetailerDtos.Account> apply(Authentication authentication,
                                                      @RequestBody RetailerDtos.ApplyRequest request) {
        return ResponseEntity.ok(retailerService.apply(actor(authentication), request));
    }

    @GetMapping("/products")
    public ResponseEntity<List<RetailerDtos.CatalogueItem>> products(Authentication authentication) {
        return ResponseEntity.ok(retailerService.catalogue(actor(authentication)));
    }

    @PostMapping("/orders")
    public ResponseEntity<RetailerDtos.Order> placeOrder(Authentication authentication,
                                                         @RequestBody RetailerDtos.PlaceOrderRequest request) {
        return ResponseEntity.ok(retailerService.placeOrder(actor(authentication), request));
    }

    @GetMapping("/orders")
    public ResponseEntity<List<RetailerDtos.Order>> myOrders(Authentication authentication) {
        return ResponseEntity.ok(retailerService.myOrders(actor(authentication)));
    }

    @PostMapping("/orders/{id}/pay")
    public ResponseEntity<RetailerDtos.PayResponse> pay(Authentication authentication, @PathVariable("id") int id,
                                                        @RequestBody RetailerDtos.PayRequest request) {
        return ResponseEntity.ok(retailerService.pay(actor(authentication), id, request));
    }

    // ---- staff ----

    @GetMapping("/admin/retailers")
    public ResponseEntity<List<RetailerDtos.RetailerRow>> retailers(
            @RequestParam(value = "status", required = false) String status) {
        return ResponseEntity.ok(retailerService.listRetailers(status));
    }

    @PostMapping("/admin/retailers/{userId}/approve")
    public ResponseEntity<RetailerDtos.RetailerRow> approveRetailer(Authentication authentication,
            @PathVariable("userId") int userId,
            @RequestBody(required = false) RetailerDtos.LimitRequest request) {
        return ResponseEntity.ok(retailerService.approveRetailer(userId, request, actor(authentication)));
    }

    @PostMapping("/admin/retailers/{userId}/reject")
    public ResponseEntity<RetailerDtos.RetailerRow> rejectRetailer(Authentication authentication,
            @PathVariable("userId") int userId,
            @RequestBody(required = false) RetailerDtos.NoteRequest request) {
        return ResponseEntity.ok(retailerService.rejectRetailer(userId, request, actor(authentication)));
    }

    @PostMapping("/admin/retailers/{userId}/suspend")
    public ResponseEntity<RetailerDtos.RetailerRow> suspendRetailer(Authentication authentication,
            @PathVariable("userId") int userId,
            @RequestBody(required = false) RetailerDtos.NoteRequest request) {
        return ResponseEntity.ok(retailerService.suspendRetailer(userId, request, actor(authentication)));
    }

    @PutMapping("/admin/retailers/{userId}/limit")
    public ResponseEntity<RetailerDtos.RetailerRow> setLimit(Authentication authentication,
            @PathVariable("userId") int userId,
            @RequestBody RetailerDtos.LimitRequest request) {
        return ResponseEntity.ok(retailerService.setLimit(userId, request, actor(authentication)));
    }

    @GetMapping("/admin/orders")
    public ResponseEntity<List<RetailerDtos.Order>> orders(
            @RequestParam(value = "status", required = false) Integer status) {
        return ResponseEntity.ok(retailerService.listOrders(status));
    }

    @PostMapping("/admin/orders/{id}/approve")
    public ResponseEntity<RetailerDtos.Order> approveOrder(Authentication authentication,
                                                           @PathVariable("id") int id) {
        return ResponseEntity.ok(retailerService.approveOrder(id, actor(authentication)));
    }

    @PostMapping("/admin/orders/{id}/reject")
    public ResponseEntity<RetailerDtos.Order> rejectOrder(Authentication authentication,
            @PathVariable("id") int id,
            @RequestBody(required = false) RetailerDtos.NoteRequest request) {
        return ResponseEntity.ok(retailerService.rejectOrder(id, request, actor(authentication)));
    }

    @PostMapping("/admin/orders/{id}/cancel")
    public ResponseEntity<RetailerDtos.Order> cancelOrder(Authentication authentication,
            @PathVariable("id") int id,
            @RequestBody(required = false) RetailerDtos.NoteRequest request) {
        return ResponseEntity.ok(retailerService.cancelApprovedOrder(id, request, actor(authentication)));
    }

    @GetMapping("/admin/products")
    public ResponseEntity<List<RetailerDtos.WholesaleRow>> wholesaleProducts() {
        return ResponseEntity.ok(retailerService.wholesaleProducts());
    }

    @PutMapping("/admin/products/{id}/wholesale")
    public ResponseEntity<RetailerDtos.WholesaleRow> setWholesale(Authentication authentication,
            @PathVariable("id") int id,
            @RequestBody RetailerDtos.WholesaleRequest request) {
        return ResponseEntity.ok(retailerService.setWholesale(id, request, actor(authentication)));
    }

    private static User actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }
}
