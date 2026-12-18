package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proof that a delivery is confirmed by the customer's code, not by a click.
 *
 * {@link DeliveryConfirmation} only ever stores a hash of the code (the whole
 * point of the mechanism - see its own javadoc), so a test cannot read the
 * code back off the order. Instead this spies on the SMS the customer would
 * receive, exactly as a real delivery would produce it, and reads the code
 * out of that message. {@code send()} dispatches it on a background thread,
 * so every capture waits with a timeout rather than asserting immediately.
 * No SMS token is configured for tests, so the real send underneath the spy
 * is a harmless no-op (logs and returns) - only the call is observed.
 */
@SpringBootTest(properties = {
        "app.payments.reconcile-enabled=false",
        "app.delivery.resend-gap-minutes=0"
})
class DeliveryConfirmationFlowTest {

    private static final Pattern CODE_IN_SMS = Pattern.compile("is (\\d{6})\\. Give it to the rider");

    @Autowired OrderService orderService;
    @Autowired OrderRepository orders;
    @Autowired UserRepository users;
    @Autowired DeliveryConfirmation deliveryConfirmation;
    @Autowired ObjectMapper objectMapper;
    @SpyBean SmsServiceImpl smsService;
    private int userId;

    @BeforeEach
    void setUp() {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        userId = users.save(User.builder().name("Delivery Test").email("delivery" + tag + "@example.com")
                .phone("2547" + (10000000 + Math.abs(tag.hashCode() % 89999999)))
                .password("x").role(Role.USER).roles("USER").status(1)
                .datecreated(new Timestamp(System.currentTimeMillis())).build()).getId();
    }

    /** A paid order sitting at PLACED, ready to be walked up to DISPATCHED. */
    private Order placedOrder() {
        Order o = Order.builder()
                .orderid("T" + UUID.randomUUID().toString().substring(0, 8))
                .paybillref("R" + UUID.randomUUID().toString().substring(0, 5).toUpperCase())
                .userfk(userId).paymenttag("Mpesa").totalcost(5_000).balance(5_000)
                .status(PaymentSettlement.PAYMENT_RECEIVED)
                .amountreceived(5_000).stockreserved(false).stockreleased(false)
                .fulfilmentstatus("PLACED")
                .orderdate(new Timestamp(System.currentTimeMillis()))
                .build();
        return orders.save(o);
    }

    private Order dispatched() {
        Order o = placedOrder();
        orderService.updateFulfilment(o.getId(), "CONFIRMED", "", "staff");
        orderService.updateFulfilment(o.getId(), "PACKED", "", "staff");
        return orderService.updateFulfilment(o.getId(), "DISPATCHED", "handed to rider", "staff");
    }

    /**
     * Waits for the Nth delivery-code text to have gone out (dispatch is the
     * 1st, each resend one more) and reads the code out of it. {@code ordinal}
     * must match how many of this order's codes have been issued so far,
     * including this one, or the wait times out.
     *
     * {@code smsService} also carries every ordinary fulfilment-change
     * notification (confirmed, packed, dispatched...), so invocation COUNT
     * alone cannot pick out the code texts - this filters by the one phrase
     * only a code text contains, then waits for the (ordinal)th such text to
     * appear, since {@link DeliveryConfirmation#send} fires it from a
     * background thread.
     */
    private List<String> sentTexts() {
        return Mockito.mockingDetails(smsService).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("sendSms")
                        && invocation.getRawArguments().length == 2)
                .map(invocation -> (String) invocation.getArgument(1))
                .collect(Collectors.toList());
    }

    private String waitForCode(int ordinal) {
        long deadline = System.currentTimeMillis() + 3000;
        while (true) {
            List<String> codeTexts = Mockito.mockingDetails(smsService).getInvocations().stream()
                    .filter(invocation -> invocation.getMethod().getName().equals("sendSms")
                            && invocation.getRawArguments().length == 2)
                    .map(invocation -> (String) invocation.getArgument(1))
                    .filter(text -> CODE_IN_SMS.matcher(text).find())
                    .collect(Collectors.toList());
            if (codeTexts.size() >= ordinal) {
                Matcher matcher = CODE_IN_SMS.matcher(codeTexts.get(ordinal - 1));
                matcher.find();
                return matcher.group(1);
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting for delivery code #" + ordinal
                        + "; only " + codeTexts.size() + " code text(s) seen so far");
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    @Test
    @DisplayName("dispatching an order issues a code and blocks DELIVERED until it is confirmed")
    void dispatchIssuesCodeAndBlocksDelivery() {
        Order dispatched = dispatched();
        waitForCode(1);

        Order reloaded = orders.findById(dispatched.getId());
        assertThat(reloaded.getDeliverycodehash()).isNotNull();
        assertThat(reloaded.getDeliverycodeissuedat()).isNotNull();
        assertThat(reloaded.getDeliveryconfirmedat()).isNull();

        assertThatThrownBy(() -> orderService.updateFulfilment(dispatched.getId(), "DELIVERED", "", "staff"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("not been confirmed");
    }

    @Test
    @DisplayName("the code's hash never leaves the engine, and tracking says a code is awaited until confirmed")
    void hashHiddenAndTrackingReminds() throws Exception {
        Order dispatched = dispatched();
        String code = waitForCode(1);

        Order reloaded = orders.findById(dispatched.getId());
        String json = objectMapper.writeValueAsString(reloaded);
        assertThat(json).doesNotContain("deliverycodehash").doesNotContain(reloaded.getDeliverycodehash());
        assertThat(json).contains("deliverycodeissuedat");
        assertThat(orderService.trackingView(reloaded).isAwaitingDeliveryCode()).isTrue();
        assertThat(objectMapper.writeValueAsString(orderService.trackingView(reloaded)))
                .contains("\"awaitingDeliveryCode\":true");

        deliveryConfirmation.confirm(dispatched.getId(), code, "rider");
        assertThat(orderService.trackingView(orders.findById(dispatched.getId())).isAwaitingDeliveryCode()).isFalse();
    }

    @Test
    @DisplayName("the code text tells the customer nobody will call for it")
    void smsWording() {
        dispatched();
        waitForCode(1);
        // waitForCode matched the message, so it was sent; check the wording too
        assertThat(sentTexts()).anyMatch(t -> t.contains("No one from KilaKitu will ever call you to ask for it"));
    }

    @Test
    @DisplayName("the right code confirms the delivery and unblocks DELIVERED")
    void correctCodeConfirmsAndUnblocks() {
        Order dispatched = dispatched();
        String code = waitForCode(1);

        Order confirmed = deliveryConfirmation.confirm(dispatched.getId(), code, "rider");
        assertThat(confirmed.getDeliveryconfirmedat()).isNotNull();
        assertThat(confirmed.getDeliveryconfirmedby()).isEqualTo("rider");
        // Spent codes do not linger for a replay against a returned-then-redelivered order.
        assertThat(confirmed.getDeliverycodehash()).isNull();

        Order delivered = orderService.updateFulfilment(dispatched.getId(), "DELIVERED", "", "staff");
        assertThat(delivered.getFulfilmentstatus()).isEqualTo("DELIVERED");
    }

    @Test
    @DisplayName("five wrong codes lock the order, even against the real code afterwards")
    void wrongCodesLockTheOrder() {
        Order dispatched = dispatched();
        String code = waitForCode(1);

        for (int i = 1; i <= 4; i++) {
            int triesLeft = 5 - i;
            assertThatThrownBy(() -> deliveryConfirmation.confirm(dispatched.getId(), "000000", "rider"))
                    .isInstanceOf(BadRequestException.class)
                    .hasMessageContaining(triesLeft + (triesLeft == 1 ? " try" : " tries"));
        }

        assertThatThrownBy(() -> deliveryConfirmation.confirm(dispatched.getId(), "000000", "rider"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("locked");

        // Locked now, even against the real code - a manager has to step in.
        assertThatThrownBy(() -> deliveryConfirmation.confirm(dispatched.getId(), code, "rider"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("manager");
    }

    @Test
    @DisplayName("a manager override confirms delivery without a code, reason required")
    void managerOverrideSkipsTheCode() {
        Order dispatched = dispatched();
        waitForCode(1);

        assertThatThrownBy(() -> deliveryConfirmation.override(dispatched.getId(), "too short", "manager"))
                .isInstanceOf(BadRequestException.class);

        Order confirmed = deliveryConfirmation.override(
                dispatched.getId(), "Customer's phone was off; neighbour accepted and confirmed by call.", "manager");
        assertThat(confirmed.getDeliveryconfirmedat()).isNotNull();
        assertThat(confirmed.getDeliveryoverridereason()).contains("neighbour");

        Order delivered = orderService.updateFulfilment(dispatched.getId(), "DELIVERED", "", "staff");
        assertThat(delivered.getFulfilmentstatus()).isEqualTo("DELIVERED");
    }

    @Test
    @DisplayName("resending issues a fresh code and invalidates the old one")
    void resendIssuesAFreshCode() {
        Order dispatched = dispatched();
        String firstCode = waitForCode(1);

        deliveryConfirmation.resend(dispatched.getId(), "staff");
        String secondCode = waitForCode(2);

        assertThat(secondCode).isNotEqualTo(firstCode);
        assertThatThrownBy(() -> deliveryConfirmation.confirm(dispatched.getId(), firstCode, "rider"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("not right");

        Order confirmed = deliveryConfirmation.confirm(dispatched.getId(), secondCode, "rider");
        assertThat(confirmed.getDeliveryconfirmedat()).isNotNull();
    }
}
