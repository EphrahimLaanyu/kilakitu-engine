package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressCallback;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.PaymentActivityRepository;
import com.nawiri.rentpesa.engine.entity.PaymentActivity;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;

/**
 * Money paths that have no other tests: what a paybill amount does to an
 * order, a callback for a push whose reply we never got, and staff moving an
 * unpaid order towards dispatch. Real repositories on H2; only the call to
 * Safaricom is stubbed.
 */
@SpringBootTest(properties = "app.payments.reconcile-enabled=false")
class PaymentFlowIntegrationTest {

    @Autowired PaymentSettlement settlement;
    @Autowired OrderRepository orders;
    @Autowired PaymentRepository payments;
    @Autowired OrderService orderService;
    @Autowired UserRepository users;
    @Autowired ProductRepository products;
    @Autowired OrderDetailRepository details;
    @Autowired PaymentActivityRepository activities;
    @SpyBean MpesaServiceImpl mpesa;
    private int userId;

    @BeforeEach
    void clean() {
        payments.deleteAllInBatch();
        if (userId == 0) {
            String tag = UUID.randomUUID().toString().substring(0, 8);
            userId = users.save(User.builder().name("Flow Test").email("flow" + tag + "@example.com")
                    .phone("2547" + (10000000 + Math.abs(tag.hashCode() % 89999999)))
                    .password("x").role(Role.USER).roles("USER").status(1)
                    .datecreated(new Timestamp(System.currentTimeMillis())).build()).getId();
        }
    }

    private Order order(String tag, int total, int status) {
        Order o = Order.builder()
                .orderid("T" + UUID.randomUUID().toString().substring(0, 8))
                .paybillref("R" + UUID.randomUUID().toString().substring(0, 5).toUpperCase())
                .userfk(userId).paymenttag(tag).totalcost(total).balance(total).status(status)
                .amountreceived(0).stockreserved(false).stockreleased(false)
                .fulfilmentstatus("PLACED")
                .orderdate(new Timestamp(System.currentTimeMillis()))
                .build();
        return orders.save(o);
    }

    @Test
    @DisplayName("a small paybill payment is recorded but does not mark a large order paid")
    void partPaybillIsNotPaid() {
        Order o = order("Mpesa", 40_000, PaymentSettlement.AWAITING_FULL_PAYMENT);
        settlement.creditOrder(o, 10, "Paybill X1");
        Order after = orders.findById(o.getId());
        assertThat(after.getStatus()).isEqualTo(PaymentSettlement.AWAITING_FULL_PAYMENT);
        assertThat(after.getAmountreceived()).isEqualTo(10);
        assertThat(after.getBalance()).isEqualTo(39_990);

        settlement.creditOrder(after, 39_990, "Paybill X2");
        assertThat(orders.findById(o.getId()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
    }

    @Test
    @DisplayName("a deposit order counts as paid once the paybill money reaches the minimum deposit")
    void depositByPaybill() {
        Order o = order("Deposit", 10_000, PaymentSettlement.AWAITING_DEPOSIT);
        settlement.creditOrder(o, 1_000, "Paybill D1");
        assertThat(orders.findById(o.getId()).getStatus()).isEqualTo(PaymentSettlement.AWAITING_DEPOSIT);
        settlement.creditOrder(orders.findById(o.getId()), 1_000, "Paybill D2");
        assertThat(orders.findById(o.getId()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
    }

    @Test
    @DisplayName("an STK amount we asked for marks the order paid, as before")
    void stkAmountIsTrusted() {
        Order o = order("Deposit", 10_000, PaymentSettlement.AWAITING_DEPOSIT);
        settlement.creditOrder(o, 2_000, "M-Pesa R1", true);
        assertThat(orders.findById(o.getId()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
    }

    private ExpressCallback callback(String checkoutId, int amount, String receipt) throws Exception {
        String json = """
            {"Body":{"stkCallback":{"MerchantRequestID":"m1","CheckoutRequestID":"%s","ResultCode":"0",
              "ResultDesc":"ok","CallbackMetadata":{"Item":[{"Name":"Amount","Value":"%d"},
              {"Name":"MpesaReceiptNumber","Value":"%s"},{"Name":"TransactionDate","Value":"20261026120000"}]}}}}
            """.formatted(checkoutId, amount, receipt);
        return new ObjectMapper().readValue(json, ExpressCallback.class);
    }

    private Payment unconfirmedPush(Order o, int amount) {
        Payment p = new Payment();
        p.setOrderfk(o.getId());
        p.setUserfk(userId);
        p.setAmount(amount);
        p.setPaymentstatus(MpesaServiceImpl.UNCONFIRMED_PUSH);
        p.setStatus("unconfirmed");
        p.setCreatedat(new Timestamp(System.currentTimeMillis()));
        return payments.save(p);
    }

    @Test
    @DisplayName("a verified callback for a push whose reply timed out is matched to that order, not dropped")
    void unconfirmedPushIsAdopted() throws Exception {
        Order o = order("Mpesa", 750, PaymentSettlement.AWAITING_FULL_PAYMENT);
        unconfirmedPush(o, 750);
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());

        mpesa.expressCallback(callback("ws_CO_NEW", 750, "SJK123"));

        Order after = orders.findById(o.getId());
        assertThat(after.getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
        assertThat(after.getAmountreceived()).isEqualTo(750);
        Payment p = payments.findFirstByMpesaexpresscheckoutrequestidOrderByIdDesc("ws_CO_NEW");
        assertThat(p.getPaymentstatus()).isEqualTo("success");
        assertThat(p.getMpesaexpressreceiptnumber()).isEqualTo("SJK123");
    }

    @Test
    @DisplayName("when two unconfirmed pushes share the amount, nothing is guessed")
    void ambiguousIsNotGuessed() throws Exception {
        Order a = order("Mpesa", 900, PaymentSettlement.AWAITING_FULL_PAYMENT);
        Order b = order("Mpesa", 900, PaymentSettlement.AWAITING_FULL_PAYMENT);
        unconfirmedPush(a, 900);
        unconfirmedPush(b, 900);
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());

        mpesa.expressCallback(callback("ws_CO_AMB", 900, "SJK999"));

        assertThat(orders.findById(a.getId()).getStatus()).isEqualTo(PaymentSettlement.AWAITING_FULL_PAYMENT);
        assertThat(orders.findById(b.getId()).getStatus()).isEqualTo(PaymentSettlement.AWAITING_FULL_PAYMENT);
    }

    @Test
    @DisplayName("a callback for an already settled payment is ignored without asking Safaricom")
    void settledIsNotRequeried() throws Exception {
        Order o = order("Mpesa", 500, PaymentSettlement.PAYMENT_RECEIVED);
        Payment p = new Payment();
        p.setOrderfk(o.getId());
        p.setUserfk(userId);
        p.setAmount(500);
        p.setPaymentstatus("success");
        p.setMpesaexpresscheckoutrequestid("ws_CO_DONE");
        payments.save(p);
        doReturn(Optional.empty()).when(mpesa).verifyCheckout(anyString());

        mpesa.expressCallback(callback("ws_CO_DONE", 500, "R"));

        org.mockito.Mockito.verify(mpesa, org.mockito.Mockito.never()).verifyCheckout("ws_CO_DONE");
    }

    @Test
    @DisplayName("staff cannot confirm an unpaid M-Pesa order or one that expired")
    void unpaidCannotShip() {
        Order unpaid = order("Mpesa", 1_000, PaymentSettlement.AWAITING_FULL_PAYMENT);
        assertThatThrownBy(() -> orderService.updateFulfilment(unpaid.getId(), "CONFIRMED", "", "staff"))
                .isInstanceOf(BadRequestException.class);

        Order expired = order("Mpesa", 1_000, PaymentSettlement.PAYMENT_FAILED);
        assertThatThrownBy(() -> orderService.updateFulfilment(expired.getId(), "CONFIRMED", "", "staff"))
                .isInstanceOf(BadRequestException.class);

        Order pod = order("Pay on delivery", 1_000, PaymentSettlement.PAY_ON_DELIVERY);
        assertThat(orderService.updateFulfilment(pod.getId(), "CONFIRMED", "", "staff").getFulfilmentstatus())
                .isEqualTo("CONFIRMED");

        // Cancelling an unpaid order is always allowed.
        assertThat(orderService.updateFulfilment(unpaid.getId(), "CANCELLED", "customer changed mind", "staff")
                .getFulfilmentstatus()).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("two copies of the same callback at once credit the payment once")
    void duplicateCallbackCreditsOnce() throws Exception {
        Order o = order("Mpesa", 640, PaymentSettlement.AWAITING_FULL_PAYMENT);
        unconfirmedPush(o, 640);
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());
        ExpressCallback cb = callback("ws_CO_DUP", 640, "SDUP1");
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        Runnable send = () -> {
            try { go.await(); mpesa.expressCallback(cb); } catch (Exception ignored) { }
        };
        Thread a = new Thread(send), b = new Thread(send);
        a.start(); b.start(); go.countDown(); a.join(20_000); b.join(20_000);
        mpesa.expressCallback(cb); // and a late third copy

        Order after = orders.findById(o.getId());
        assertThat(after.getAmountreceived()).isEqualTo(640);
        assertThat(after.getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
    }

    @Test
    @DisplayName("a forged callback with a made-up id and nothing to match costs no Safaricom query")
    void unknownIdWithoutCandidatesIsNotQueried() throws Exception {
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());
        mpesa.expressCallback(callback("ws_CO_FAKE", 12_345, "X"));
        org.mockito.Mockito.verify(mpesa, org.mockito.Mockito.never()).verifyCheckout("ws_CO_FAKE");
    }

    @Test
    @DisplayName("two unconfirmed pushes for the same order are one order, and the payment is matched")
    void retriesOfOneOrderAreMatched() throws Exception {
        Order o = order("Mpesa", 820, PaymentSettlement.AWAITING_FULL_PAYMENT);
        unconfirmedPush(o, 820);
        unconfirmedPush(o, 820);
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());
        mpesa.expressCallback(callback("ws_CO_RETRY", 820, "SR1"));
        assertThat(orders.findById(o.getId()).getAmountreceived()).isEqualTo(820);
    }

    @Test
    @DisplayName("a buyer who was sent the M-Pesa prompt twice still gets the order marked paid")
    void secondPromptStillSettles() throws Exception {
        Order o = order("Mpesa", 910, PaymentSettlement.AWAITING_FULL_PAYMENT);
        for (int i = 0; i < 2; i++) {
            activities.save(PaymentActivity.builder().userfk(userId).orderfk(o.getId()).amount(910)
                    .title("Payment").status(0).description("try " + i).platform("web").build());
        }
        unconfirmedPush(o, 910);
        doReturn(Optional.of(new MpesaServiceImpl.StkQueryResult("0", "ok"))).when(mpesa).verifyCheckout(anyString());

        mpesa.expressCallback(callback("ws_CO_TWICE", 910, "STW1"));

        assertThat(orders.findById(o.getId()).getStatus()).isEqualTo(PaymentSettlement.PAYMENT_RECEIVED);
        assertThat(activities.findTopByOrderfkOrderByIdDesc(o.getId()).getStatus()).isEqualTo(1);
    }

    @Test
    @DisplayName("an order paid after it expired can be confirmed: its stock is taken again")
    void paidAfterExpiryCanShip() {
        Product p = new Product();
        p.setName("Flow item " + UUID.randomUUID().toString().substring(0, 6));
        p.setCost(1000);
        p.setQuantity(3);
        p.setStatus(1);
        p = products.save(p);
        Order o = order("Mpesa", 1_000, PaymentSettlement.AWAITING_FULL_PAYMENT);
        o.setStockreserved(true);
        orders.save(o);
        OrderDetail d = new OrderDetail();
        d.setOrderfk(o.getId());
        d.setProductfk(p.getId());
        d.setQuantity(1);
        details.save(d);

        settlement.expireUnpaid(orders.findById(o.getId()), "test expiry");
        assertThat(products.findById(p.getId()).getQuantity()).isEqualTo(4);
        settlement.creditOrder(orders.findById(o.getId()), 1_000, "Paybill LATE");

        Order shipped = orderService.updateFulfilment(o.getId(), "CONFIRMED", "", "staff");
        assertThat(shipped.getFulfilmentstatus()).isEqualTo("CONFIRMED");
        assertThat(products.findById(p.getId()).getQuantity()).isEqualTo(3);
        assertThat(orders.findById(o.getId()).getStockreleased()).isFalse();
    }
}
