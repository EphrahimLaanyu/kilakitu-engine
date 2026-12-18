package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.CartItemRequest;
import com.nawiri.rentpesa.engine.dto.CartView;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.CartServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The shopping cart.
 *
 * Every endpoint serves both a signed-in shopper and a guest, and which one it
 * is decides everything: a JWT reaches that account's cart, and a
 * {@code X-Cart-Token} header reaches the guest cart it names. The token is
 * ignored entirely when a JWT is present, so a signed-in shopper cannot be
 * steered onto somebody else's basket by a header.
 *
 * Open to unauthenticated callers on purpose - a shopper fills a basket before
 * they sign in, and requiring an account first is how carts get abandoned.
 * The protection is that a guest cart's token is 32 random bytes, not that the
 * endpoint is closed.
 */
@RestController
@RequestMapping("/api/kilakitu/v1/cart")
@RequiredArgsConstructor
@Slf4j
public class CartController {

    private static final String TOKEN_HEADER = "X-Cart-Token";

    private final CartServiceImpl cartService;

    /** The caller's cart. Creates an empty one, with a token, if they have none. */
    @GetMapping
    public ResponseEntity<CartView> view(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            Authentication authentication) {
        return ResponseEntity.ok(cartService.view(signedInUserId(authentication), token));
    }

    /** Adds a product, or sets how many of it there are. Quantity 0 removes it. */
    @PostMapping("/items")
    public ResponseEntity<CartView> setQuantity(
            @RequestBody CartItemRequest request,
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            Authentication authentication) {
        return ResponseEntity.ok(cartService.setQuantity(signedInUserId(authentication), token, request));
    }

    /** Takes one product out. */
    @DeleteMapping("/items/{productId}")
    public ResponseEntity<CartView> remove(
            @PathVariable("productId") int productId,
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            Authentication authentication) {
        return ResponseEntity.ok(cartService.remove(signedInUserId(authentication), token, productId));
    }

    /** Empties the cart. */
    @DeleteMapping
    public ResponseEntity<CartView> clear(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            Authentication authentication) {
        return ResponseEntity.ok(cartService.clear(signedInUserId(authentication), token));
    }

    /**
     * Moves the guest cart named by the header onto the account that just
     * signed in. Called once, immediately after sign-in.
     *
     * Requires a JWT: without one there is no account to claim the cart for,
     * and a caller who could claim carts without signing in would simply be
     * stealing them.
     */
    @PostMapping("/claim")
    public ResponseEntity<CartView> claim(
            @RequestHeader(value = TOKEN_HEADER, required = false) String token,
            Authentication authentication) {
        Integer userId = signedInUserId(authentication);
        if (userId == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(cartService.claim(userId, token));
    }

    private Integer signedInUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            return null;
        }
        return user.getId();
    }
}
