package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.dto.retailer.RetailerDtos;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.RetailerProductRepository;
import com.nawiri.rentpesa.engine.repository.RetailerRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The retailer credit rules, end to end on real repositories (H2). Nothing is
 * mocked except that no SMS or M-Pesa call can succeed in a test.
 */
@SpringBootTest(properties = "app.payments.reconcile-enabled=false")
class RetailerFlowIntegrationTest {

    @Autowired RetailerServiceImpl retailers;
    @Autowired RetailerRepository retailerRepository;
    @Autowired RetailerProductRepository retailerProducts;
    @Autowired PaymentSettlement settlement;
    @Autowired OrderRepository orders;
    @Autowired OrderDetailRepository details;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;
    @Autowired OrderService orderService;
    @Autowired ObjectMapper objectMapper;
    @Autowired TransactionTemplate tx;

    private User staff;

    @BeforeEach
    void staff() {
        if (staff == null) {
            staff = user(Role.ADMIN);
        }
    }

    private User user(Role role) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        return users.save(User.builder().name("Retail " + tag).email("r" + tag + "@example.com")
                .phone("2547" + (10000000 + Math.abs(tag.hashCode() % 89999999)))
                .password("x").role(role).roles(role.name()).status(1)
                .datecreated(new Timestamp(System.currentTimeMillis())).build());
    }

    private User approvedRetailer(int limit) {
        User u = user(Role.USER);
        retailers.apply(u, new RetailerDtos.ApplyRequest("Shop " + u.getId()));
        retailers.approveRetailer(u.getId(), new RetailerDtos.LimitRequest(limit), staff);
        return users.findById(u.getId()).orElseThrow();
    }

    private Product product(int cost, int stock, Integer wholesale) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Product p = products.save(Product.builder().name("Item " + tag).category("Phones").subcategory("Phones")
                .cost(cost).discount(0).quantity(stock).rating(4).status(1).latitude(0.1).longitude(0.1)
                .weight(0).datecreated(new Timestamp(System.currentTimeMillis())).build());
        if (wholesale != null) {
            retailers.setWholesale(p.getId(), new RetailerDtos.WholesaleRequest(wholesale), staff);
        }
        return p;
    }

    private int stock(Product p) {
        return products.findById(p.getId()).getQuantity();
    }

    private RetailerDtos.PlaceOrderRequest lines(Object... pairs) {
        List<RetailerDtos.LineRequest> items = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            items.add(new RetailerDtos.LineRequest(((Product) pairs[i]).getId(), (Integer) pairs[i + 1]));
        }
        return new RetailerDtos.PlaceOrderRequest(items);
    }

    @Test
    @DisplayName("an order is priced from the wholesale price on the server, holds stock and records the line price")
    void placementPricedServerSide() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 20, 3_600);
        Product b = product(2_000, 20, 1_500);

        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 5, b, 2));

        assertThat(placed.status()).isEqualTo(PaymentSettlement.CREDIT_PENDING);
        assertThat(placed.statusLabel()).isEqualTo("PENDING_APPROVAL");
        assertThat(placed.total()).isEqualTo(5 * 3_600 + 2 * 1_500);
        assertThat(placed.balance()).isEqualTo(placed.total());
        assertThat(stock(a)).isEqualTo(15);
        assertThat(stock(b)).isEqualTo(18);
        assertThat(details.findAllByOrderfk(placed.id())).extracting(OrderDetail::getUnitprice)
                .containsExactlyInAnyOrder(3_600, 1_500);
    }

    @Test
    @DisplayName("credit is refused when not approved, over the limit, with an open order, unpriced, or over the cap")
    void refusals() {
        User notRetailer = user(Role.USER);
        Product a = product(5_000, 500, 3_000);
        assertThatThrownBy(() -> retailers.placeOrder(notRetailer, lines(a, 1)))
                .isInstanceOf(AccessDeniedException.class);

        User r = approvedRetailer(10_000);
        assertThatThrownBy(() -> retailers.placeOrder(r, lines(a, 4)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("credit limit");

        Product unpriced = product(5_000, 10, null);
        assertThatThrownBy(() -> retailers.placeOrder(r, lines(unpriced, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("not sold on credit");

        User big = approvedRetailer(10_000_000);
        assertThatThrownBy(() -> retailers.placeOrder(big, lines(a, 51)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("up to 50");

        // Two huge lines for the same product must not wrap round to a
        // negative quantity (which would add stock instead of holding it).
        assertThatThrownBy(() -> retailers.placeOrder(big, lines(a, Integer.MAX_VALUE, a, Integer.MAX_VALUE)))
                .isInstanceOf(BadRequestException.class);
        assertThat(stock(a)).isEqualTo(500);

        retailers.placeOrder(r, lines(a, 1));
        assertThatThrownBy(() -> retailers.placeOrder(r, lines(a, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("waiting for approval");
        assertThat(stock(a)).isEqualTo(499);
    }

    @Test
    @DisplayName("staff rejecting a pending order gives its stock back exactly once")
    void rejectReleasesOnce() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 4));
        assertThat(stock(a)).isEqualTo(6);

        RetailerDtos.Order rejected = retailers.rejectOrder(placed.id(), new RetailerDtos.NoteRequest("No"), staff);
        assertThat(rejected.statusLabel()).isEqualTo("CANCELLED");
        assertThat(stock(a)).isEqualTo(10);

        assertThatThrownBy(() -> retailers.rejectOrder(placed.id(), null, staff))
                .isInstanceOf(BadRequestException.class);
        assertThat(settlement.releaseStock(orders.findById(placed.id()), "again")).isFalse();
        assertThat(stock(a)).isEqualTo(10);
    }

    @Test
    @DisplayName("repayments are counted in parts; only a zero balance settles a credit order")
    void partialRepayments() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 5));
        retailers.approveOrder(placed.id(), staff);

        // A verified STK repayment of an amount we requested must NOT settle the debt.
        settlement.creditOrder(orders.findById(placed.id()), 4_000, "M-Pesa P1", true);
        Order after = orders.findById(placed.id());
        assertThat(after.getStatus()).isEqualTo(PaymentSettlement.CREDIT_APPROVED);
        assertThat(after.getBalance()).isEqualTo(11_000);
        assertThat(retailers.account(r).outstanding()).isEqualTo(11_000);

        // While money is owed, no new credit.
        assertThatThrownBy(() -> retailers.placeOrder(r, lines(a, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("still owe");

        settlement.creditOrder(after, 11_000, "M-Pesa P2", true);
        Order paid = orders.findById(placed.id());
        assertThat(paid.getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
        assertThat(paid.getBalance()).isZero();
        assertThat(retailers.account(r).outstanding()).isZero();
        assertThat(stock(a)).isEqualTo(5); // paid goods stay sold

        // Now they can order again.
        assertThat(retailers.placeOrder(r, lines(a, 1)).status()).isEqualTo(PaymentSettlement.CREDIT_PENDING);
    }

    @Test
    @DisplayName("a failed repayment prompt leaves the credit order approved and its stock held")
    void failedRepaymentChangesNothing() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 3));
        retailers.approveOrder(placed.id(), staff);

        settlement.paymentFailed(orders.findById(placed.id()), "Request cancelled by user");

        Order after = orders.findById(placed.id());
        assertThat(after.getStatus()).isEqualTo(PaymentSettlement.CREDIT_APPROVED);
        assertThat(after.getStockreleased()).isFalse();
        assertThat(stock(a)).isEqualTo(7);
    }

    @Test
    @DisplayName("a pending order nobody approved expires and gives its stock back; an approved one never does")
    void pendingExpiry() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 2));
        assertThat(settlement.expirePendingCredit(orders.findById(placed.id()), "too old")).isTrue();
        assertThat(orders.findById(placed.id()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_FAILED);
        assertThat(stock(a)).isEqualTo(10);

        RetailerDtos.Order second = retailers.placeOrder(r, lines(a, 2));
        retailers.approveOrder(second.id(), staff);
        assertThat(settlement.expirePendingCredit(orders.findById(second.id()), "too old")).isFalse();
        settlement.expireUnpaid(orders.findById(second.id()), "too old");
        assertThat(orders.findById(second.id()).getStatus()).isEqualTo(PaymentSettlement.CREDIT_APPROVED);
        assertThat(stock(a)).isEqualTo(8);
    }

    @Test
    @DisplayName("staff cannot ship a credit order before approving it, and can after")
    void fulfilmentRules() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 1));
        assertThatThrownBy(() -> orderService.updateFulfilment(placed.id(), "CONFIRMED", "", "staff"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("not been approved");

        retailers.approveOrder(placed.id(), staff);
        assertThat(orderService.updateFulfilment(placed.id(), "CONFIRMED", "", "staff").getFulfilmentstatus())
                .isEqualTo("CONFIRMED");
    }

    @Test
    @DisplayName("a pending order cancelled from the order screen is over and stops blocking new orders")
    void cancelPendingFromFulfilment() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 2));
        orderService.updateFulfilment(placed.id(), "CANCELLED", "retailer asked", "staff");
        assertThat(orders.findById(placed.id()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_FAILED);
        assertThat(stock(a)).isEqualTo(10);
        assertThat(retailers.placeOrder(r, lines(a, 1)).status()).isEqualTo(PaymentSettlement.CREDIT_PENDING);
    }

    @Test
    @DisplayName("an approved credit order cannot be cancelled from the order screen; nothing changes")
    void approvedNotCancelledFromFulfilment() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 2));
        retailers.approveOrder(placed.id(), staff);
        assertThatThrownBy(() -> orderService.updateFulfilment(placed.id(), "CANCELLED", "changed mind", "staff"))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Retailers");
        assertThat(orders.findById(placed.id()).getStatus()).isEqualTo(PaymentSettlement.CREDIT_APPROVED);
        assertThat(stock(a)).isEqualTo(8);
    }

    @Test
    @DisplayName("an approved credit order cancelled from Retailers puts stock back and is no longer owed")
    void cancelApprovedFromRetailers() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 2));
        retailers.approveOrder(placed.id(), staff);
        assertThatThrownBy(() -> retailers.placeOrder(r, lines(a, 1)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("still owe");

        assertThatThrownBy(() -> retailers.cancelApprovedOrder(placed.id(), new RetailerDtos.NoteRequest(" "), staff))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("reason");

        RetailerDtos.Order cancelled = retailers.cancelApprovedOrder(placed.id(),
                new RetailerDtos.NoteRequest("out of stock at the supplier"), staff);
        assertThat(cancelled.status()).isEqualTo(PaymentSettlement.PAYMENT_FAILED);
        assertThat(cancelled.fulfilmentStatus()).isEqualTo("CANCELLED");
        assertThat(stock(a)).isEqualTo(10);
        // nothing owed any more, so a new credit order is accepted
        assertThat(retailers.placeOrder(r, lines(a, 1)).status()).isEqualTo(PaymentSettlement.CREDIT_PENDING);
        // and it cannot be cancelled twice
        assertThatThrownBy(() -> retailers.cancelApprovedOrder(placed.id(),
                new RetailerDtos.NoteRequest("again"), staff)).isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("an approved credit order already out for delivery stays owed and cannot be cancelled")
    void dispatchedApprovedStaysOwed() {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 10, 3_000);
        RetailerDtos.Order placed = retailers.placeOrder(r, lines(a, 1));
        retailers.approveOrder(placed.id(), staff);
        orderService.updateFulfilment(placed.id(), "CONFIRMED", "", "staff");
        orderService.updateFulfilment(placed.id(), "PACKED", "", "staff");
        orderService.updateFulfilment(placed.id(), "DISPATCHED", "", "staff");
        assertThatThrownBy(() -> retailers.cancelApprovedOrder(placed.id(),
                new RetailerDtos.NoteRequest("customer refused"), staff))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("still owes");
        assertThat(orders.findById(placed.id()).getStatus()).isEqualTo(PaymentSettlement.CREDIT_APPROVED);
        assertThat(stock(a)).isEqualTo(9);
    }

    @Test
    @DisplayName("two orders sent at the same moment by one retailer: exactly one is accepted")
    void concurrentPlacement() throws Exception {
        User r = approvedRetailer(50_000);
        Product a = product(5_000, 100, 3_000);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    retailers.placeOrder(r, lines(a, 2));
                    return true;
                } catch (BadRequestException refused) {
                    return false;
                }
            }));
        }
        start.countDown();
        int accepted = 0;
        for (Future<Boolean> f : results) {
            if (f.get(30, TimeUnit.SECONDS)) {
                accepted++;
            }
        }
        pool.shutdown();
        assertThat(accepted).isEqualTo(1);
        assertThat(stock(a)).isEqualTo(98);
    }

    @Test
    @DisplayName("the wholesale price and credit details never appear in public product or user JSON")
    void notSerialised() throws Exception {
        Product a = product(5_000, 10, 3_210);
        User r = approvedRetailer(43_210);
        String productJson = objectMapper.writeValueAsString(products.findById(a.getId()));
        String userJson = objectMapper.writeValueAsString(users.findById(r.getId()).orElseThrow());
        assertThat(productJson).doesNotContain("wholesale").doesNotContain("3210");
        assertThat(userJson).doesNotContain("retailer").doesNotContain("creditlimit").doesNotContain("43210");
        assertThat(retailerProducts.findById(a.getId()).getWholesalecost()).isEqualTo(3_210);
    }

    @Test
    @DisplayName("a wholesale price above retail, or zero, is refused; null removes the product from credit")
    void wholesaleValidation() {
        Product a = product(5_000, 10, null);
        assertThatThrownBy(() -> retailers.setWholesale(a.getId(), new RetailerDtos.WholesaleRequest(5_001), staff))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> retailers.setWholesale(a.getId(), new RetailerDtos.WholesaleRequest(0), staff))
                .isInstanceOf(BadRequestException.class);
        retailers.setWholesale(a.getId(), new RetailerDtos.WholesaleRequest(4_000), staff);
        assertThat(retailers.setWholesale(a.getId(), new RetailerDtos.WholesaleRequest(null), staff).wholesaleCost())
                .isNull();
    }

    @Test
    @DisplayName("a customer signing in at the moment staff approve them cannot undo the approval")
    void approvalSurvivesWholeRowSave() {
        User u = user(Role.USER);
        User stale = users.findById(u.getId()).orElseThrow(); // loaded before the approval
        retailers.apply(u, new RetailerDtos.ApplyRequest("Stale Shop"));
        retailers.approveRetailer(u.getId(), new RetailerDtos.LimitRequest(30_000), staff);
        stale.setName("Changed at sign-in");
        users.save(stale);
        assertThat(retailers.account(u).status()).isEqualTo("APPROVED");
        assertThat(retailers.account(u).creditLimit()).isEqualTo(30_000);
    }
}
