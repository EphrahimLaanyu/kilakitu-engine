package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.CartItemRequest;
import com.nawiri.rentpesa.engine.dto.CartLineView;
import com.nawiri.rentpesa.engine.dto.CartView;
import com.nawiri.rentpesa.engine.entity.Cart;
import com.nawiri.rentpesa.engine.entity.CartItem;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.CartItemRepository;
import com.nawiri.rentpesa.engine.repository.CartRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * The shopping cart.
 *
 * <h2>What this replaced, and why</h2>
 * The cart used to live in a Firebase Realtime Database under
 * {@code /cart/{cartId}}. The storefront never authenticated to Firebase, so
 * the database rules had to be open for the cart to work at all - and after
 * sign-in the cart id was {@code String(user.id)}, a sequential integer. The
 * database URL ships in the JavaScript bundle. Between them, that meant any
 * shopper's basket could be read by anyone willing to count upwards.
 *
 * <h2>The two rules that replace it</h2>
 * A <strong>guest cart</strong> is reachable only by an opaque token: 32 random
 * bytes from {@link SecureRandom}, which is not guessable and is not derived
 * from anything about the shopper.
 * <p>
 * An <strong>account cart</strong> is reachable only by presenting that
 * account's JWT. Not by a token - not even the token the cart was created with.
 * {@link CartRepository#findGuestCart} enforces that with its
 * {@code userfk is null} clause, so claiming a cart retires its token. Without
 * that, someone who saw the token while the shopper was a guest would keep
 * access for as long as the account existed.
 *
 * <h2>What a cart stores</h2>
 * Product ids and quantities. No prices, no names. Everything shown is read
 * from the catalogue at the moment of looking, so a cart cannot carry a stale
 * price into checkout and cannot be edited into a discount. The engine already
 * re-prices at checkout; this keeps the cart honest about what it is showing in
 * the meantime.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CartServiceImpl {

    /** Nobody sensibly buys this many of one thing; it is a guard, not a policy. */
    private static final int MAX_QUANTITY_PER_LINE = 99;

    /** A cart with more distinct products than this is a script, not a shopper. */
    private static final int MAX_LINES = 60;

    /** Guest carts nobody has touched for this long are swept. */
    public static final Duration GUEST_CART_TTL = Duration.ofDays(30);

    private static final SecureRandom RANDOM = new SecureRandom();

    private final CartRepository cartRepository;
    private final CartItemRepository cartItemRepository;
    private final ProductRepository productRepository;
    private final DealService dealService;

    // ---------------------------------------------------------------- reading

    /**
     * The caller's cart.
     *
     * @param userId  the signed-in account, or null for a guest
     * @param token   the guest cart token the browser is holding, or null
     */
    @Transactional
    public CartView view(Integer userId, String token) {
        Cart cart = resolve(userId, token, false);
        return render(cart, userId);
    }

    // ---------------------------------------------------------------- writing

    /** Adds a product, or sets how many of it are in the cart. */
    @Transactional
    public CartView setQuantity(Integer userId, String token, CartItemRequest request) {
        if (request == null || request.getProductId() <= 0) {
            throw new BadRequestException("Choose a product first");
        }
        int quantity = request.getQuantity();
        if (quantity < 0 || quantity > MAX_QUANTITY_PER_LINE) {
            throw new BadRequestException("Choose between 1 and " + MAX_QUANTITY_PER_LINE);
        }

        Product product = productRepository.findById(request.getProductId());
        if (product == null || product.getStatus() != 1) {
            // Same message either way. Whether an unpublished product exists is
            // not something the cart should confirm.
            throw new BadRequestException("That product is not available");
        }

        Cart cart = resolve(userId, token, true);

        if (quantity == 0) {
            cartItemRepository.removeLine(cart.getId(), product.getId());
            touch(cart);
            return render(cart, userId);
        }

        Optional<CartItem> existing =
                cartItemRepository.findByCartfkAndProductfk(cart.getId(), product.getId());

        if (existing.isPresent()) {
            CartItem line = existing.get();
            line.setQuantity(quantity);
            cartItemRepository.save(line);
        } else {
            if (cartItemRepository.findAllByCartfkOrderByIdAsc(cart.getId()).size() >= MAX_LINES) {
                throw new BadRequestException("That is as much as one cart will hold");
            }
            cartItemRepository.save(CartItem.builder()
                    .cartfk(cart.getId())
                    .productfk(product.getId())
                    .quantity(quantity)
                    .addedat(now())
                    .build());
        }

        touch(cart);
        return render(cart, userId);
    }

    /** Takes a product out of the cart. */
    @Transactional
    public CartView remove(Integer userId, String token, int productId) {
        Cart cart = resolve(userId, token, false);
        cartItemRepository.removeLine(cart.getId(), productId);
        touch(cart);
        return render(cart, userId);
    }

    /** Empties the cart, keeping the cart itself. */
    @Transactional
    public CartView clear(Integer userId, String token) {
        Cart cart = resolve(userId, token, false);
        cartItemRepository.clearCart(cart.getId());
        touch(cart);
        return render(cart, userId);
    }

    /**
     * Moves a guest cart onto the account that just signed in.
     *
     * Called once, straight after sign-in. Without it, everything added while
     * browsing anonymously is stranded under the old key and vanishes from the
     * shopper's point of view - which is what the Firebase version's
     * {@code mergeGuestCart} was for.
     *
     * Quantities are merged by taking the larger of the two rather than adding
     * them: a shopper who put one of something in as a guest and one in on
     * their phone means one, not two.
     */
    @Transactional
    public CartView claim(int userId, String token) {
        Cart accountCart = cartRepository.findByUserfk(userId).orElseGet(() -> create(userId));

        if (token == null || token.isBlank()) {
            return render(accountCart, userId);
        }

        Optional<Cart> guest = cartRepository.findGuestCart(token.trim());
        if (guest.isEmpty() || guest.get().getId() == accountCart.getId()) {
            return render(accountCart, userId);
        }

        Cart guestCart = guest.get();
        for (CartItem guestLine : cartItemRepository.findAllByCartfkOrderByIdAsc(guestCart.getId())) {
            Optional<CartItem> mine = cartItemRepository
                    .findByCartfkAndProductfk(accountCart.getId(), guestLine.getProductfk());
            if (mine.isPresent()) {
                CartItem line = mine.get();
                if (guestLine.getQuantity() > line.getQuantity()) {
                    line.setQuantity(Math.min(guestLine.getQuantity(), MAX_QUANTITY_PER_LINE));
                    cartItemRepository.save(line);
                }
            } else {
                cartItemRepository.save(CartItem.builder()
                        .cartfk(accountCart.getId())
                        .productfk(guestLine.getProductfk())
                        .quantity(Math.min(guestLine.getQuantity(), MAX_QUANTITY_PER_LINE))
                        .addedat(now())
                        .build());
            }
        }

        // The guest cart goes, which also retires its token. Leaving it behind
        // would leave a readable copy of the basket keyed by a token that may
        // have been seen.
        cartRepository.delete(guestCart);
        touch(accountCart);
        log.info("Merged a guest cart into account {}", userId);
        return render(accountCart, userId);
    }

    /** Called after an order is placed. */
    @Transactional
    public void emptyAfterCheckout(Integer userId, String token) {
        try {
            Cart cart = resolve(userId, token, false);
            cartItemRepository.clearCart(cart.getId());
            touch(cart);
        } catch (RuntimeException exception) {
            // The order is already placed. Failing to tidy the cart afterwards
            // is not worth turning a successful checkout into an error.
            log.warn("Could not empty the cart after checkout", exception);
        }
    }

    /**
     * Takes the products of a paid order out of that account's cart.
     *
     * The storefront and the app empty the cart themselves once they see the
     * payment confirmed, but only while the checkout screen is still open.
     * Close it, pay late, or have the app killed, and the paid items stayed in
     * the cart, easy to buy twice. Only the ordered products are removed, so
     * anything added since is kept.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public void removePaidItems(int userId, java.util.Collection<Integer> productIds) {
        if (userId <= 0 || productIds == null || productIds.isEmpty()) {
            return;
        }
        try {
            cartRepository.findByUserfk(userId).ifPresent(cart -> {
                int removed = 0;
                for (Integer productId : productIds) {
                    if (productId != null) {
                        removed += cartItemRepository.removeLine(cart.getId(), productId);
                    }
                }
                if (removed > 0) {
                    touch(cart);
                }
            });
        } catch (RuntimeException exception) {
            log.warn("Could not take paid items out of account {}'s cart", userId, exception);
        }
    }

    /** Sweeps abandoned guest carts. Called by the maintenance job. */
    @Transactional
    public int purgeAbandonedCarts() {
        return cartRepository.deleteAbandonedGuestCarts(
                Timestamp.from(Instant.now().minus(GUEST_CART_TTL)));
    }

    // ----------------------------------------------------------------- internals

    /**
     * Finds the caller's cart, creating one only when asked to.
     *
     * A signed-in shopper always gets their account cart and never a token
     * cart, however good the token they present - that is the whole point.
     */
    private Cart resolve(Integer userId, String token, boolean createIfMissing) {
        if (userId != null) {
            Optional<Cart> mine = cartRepository.findByUserfk(userId);
            if (mine.isPresent()) {
                return mine.get();
            }
            return create(userId);
        }

        if (token != null && !token.isBlank()) {
            Optional<Cart> guest = cartRepository.findGuestCart(token.trim());
            if (guest.isPresent()) {
                return guest.get();
            }
            // A token we do not recognise - expired, swept, or already claimed.
            // A fresh cart is handed back rather than an error, because the
            // shopper has done nothing wrong and an error here is a dead end.
        }

        if (!createIfMissing) {
            // Nothing to show yet, and nothing was asked to be created. Hand
            // back an empty, unsaved cart instead of writing a throwaway row
            // for every anonymous view/remove/clear that never ends up
            // holding anything - touch() below knows to leave an unsaved
            // cart alone, so this never reaches the database.
            return Cart.builder().createdat(now()).updatedat(now()).build();
        }
        return create(null);
    }

    private Cart create(Integer userId) {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return cartRepository.save(Cart.builder()
                .carttoken(Base64.getUrlEncoder().withoutPadding().encodeToString(raw))
                .userfk(userId)
                .createdat(now())
                .updatedat(now())
                .build());
    }

    private void touch(Cart cart) {
        if (cart.getId() == 0) {
            // Never persisted (an empty guest cart resolved without
            // createIfMissing) - nothing in the database to update.
            return;
        }
        cart.setUpdatedat(now());
        cartRepository.save(cart);
    }

    private CartView render(Cart cart, Integer userId) {
        List<CartLineView> lines = new ArrayList<>();
        int subtotal = 0;
        int itemCount = 0;
        boolean unavailable = false;

        List<CartItem> items = cartItemRepository.findAllByCartfkOrderByIdAsc(cart.getId());
        // Deals live this second, from the database, so the cart shows exactly
        // what checkout will charge (V16).
        java.util.Map<Integer, com.nawiri.rentpesa.engine.entity.Deal> deals = dealService.liveDeals(
                items.stream().map(CartItem::getProductfk).toList(), new Timestamp(System.currentTimeMillis()));
        for (CartItem item : items) {
            Product product = productRepository.findById(item.getProductfk());
            if (product == null) {
                unavailable = true;
                continue;
            }

            boolean stillSold = product.getStatus() == 1;
            // Same rule as checkout, so the cart never shows a price it will not charge.
            int regular = com.nawiri.rentpesa.engine.service.CheckoutPricing.unitPrice(
                    product.getCost(), product.getDiscount());
            com.nawiri.rentpesa.engine.entity.Deal deal = deals.get(product.getId());
            int unitPrice = deal == null ? regular : Math.min(deal.getDealprice(), regular);
            int lineTotal = unitPrice * item.getQuantity();
            boolean inStock = product.getQuantity() >= item.getQuantity();

            if (!stillSold || !inStock) {
                unavailable = true;
            } else {
                subtotal += lineTotal;
                itemCount += item.getQuantity();
            }

            lines.add(new CartLineView(
                    product.getId(),
                    product.getName(),
                    product.getCoverimage(),
                    unitPrice,
                    // The discount actually applied, not the raw column: the
                    // storefront rebuilds the full price as unitPrice + discount,
                    // and a raw -17,100 would show a "was" price below the price.
                    product.getCost() - unitPrice,
                    item.getQuantity(),
                    lineTotal,
                    product.getQuantity(),
                    inStock,
                    stillSold,
                    deal == null ? null : deal.getEndsat().toInstant()));
        }

        // The token goes back only to a guest. Handing a signed-in shopper a
        // bearer token would rebuild the thing this change removed.
        String token = userId == null ? cart.getCarttoken() : null;
        return new CartView(token, lines, itemCount, subtotal, unavailable);
    }

    private Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }
}
