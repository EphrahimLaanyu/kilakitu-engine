package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.RetailerOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * Catches the payments and orders that the M-Pesa callback alone would leave
 * stuck.
 *
 * 1. A customer pays, but the callback never arrives, or arrives while
 *    Safaricom's query API is down, so it cannot be verified. Every couple of
 *    minutes this asks Safaricom directly about each pending STK payment, with
 *    growing gaps between attempts, and settles it the same way the callback
 *    would. No second prompt, no second charge. After a day without an answer
 *    the payment is marked "unverified" for staff to check in the M-Pesa portal.
 *
 * 2. A prepaid order that nobody pays for keeps its stock reserved. After
 *    {@code app.payments.unpaid-expiry-minutes} (30) with no successful or
 *    pending payment, the order is marked failed and its stock goes back.
 *
 * Runs on one engine at a time (Postgres advisory lock), so two engines never
 * query or settle the same payment together.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentReconciler {

    private static final long LOCK_KEY = 0x4B4C4B02L;
    private static final long MINUTE = 60_000L;

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final MpesaServiceImpl mpesaService;
    private final PaymentSettlement paymentSettlement;
    private final TransactionTemplate transactionTemplate;
    private final DataSource dataSource;
    private final SettingsService settingsService;
    private final RetailerOrderRepository retailerOrderRepository;

    @Value("${app.payments.reconcile-enabled:true}")
    private boolean enabled;

    @Value("${app.payments.unpaid-expiry-minutes:30}")
    private int unpaidExpiryMinutes;

    /** A prompt younger than this is left to its callback. */
    @Value("${app.payments.reconcile-min-age-ms:90000}")
    private long minAgeMs;

    /** First retry gap; doubles per attempt up to an hour. */
    @Value("${app.payments.reconcile-backoff-ms:60000}")
    private long backoffMs;

    @Scheduled(initialDelayString = "${app.payments.reconcile-initial-delay-ms:60000}",
               fixedDelayString = "${app.payments.reconcile-interval-ms:120000}")
    public void run() {
        if (!enabled) {
            return;
        }
        try (Connection lockConnection = dataSource.getConnection()) {
            if (!tryLock(lockConnection)) {
                return; // another engine is doing it
            }
            try {
                reconcilePendingPayments();
                giveUpOnUnconfirmedPushes();
                expireUnpaidOrders();
                expirePendingCreditOrders();
            } finally {
                unlock(lockConnection);
            }
        } catch (Exception e) {
            log.error("Payment reconciliation run failed; will retry next interval", e);
        }
    }

    void reconcilePendingPayments() {
        long now = System.currentTimeMillis();
        List<Payment> pending = paymentRepository.findDueForReconciliation(
                new Timestamp(now - minAgeMs), new Timestamp(now - backoffMs),
                org.springframework.data.domain.PageRequest.of(0, 50));
        for (Payment p : pending) {
            int attempts = p.getCheckattempts() == null ? 0 : p.getCheckattempts();
            long wait = Math.min((1L << Math.min(attempts, 6)) * backoffMs, 60 * MINUTE);
            if (p.getLastcheckedat() != null && now - p.getLastcheckedat().getTime() < wait) {
                continue;
            }
            String checkoutId = p.getMpesaexpresscheckoutrequestid();
            if (checkoutId == null || checkoutId.isBlank()) {
                continue;
            }
            try {
                reconcileOne(checkoutId, attempts, now);
            } catch (RuntimeException e) {
                // One bad payment must not stop the rest of the run (or the
                // expiry steps after it). Push it back so it is retried later.
                log.error("Reconciling payment {} failed; will retry later", checkoutId, e);
                try {
                    transactionTemplate.executeWithoutResult(tx -> {
                        Payment again = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutId);
                        if (again != null) {
                            again.setCheckattempts(attempts + 1);
                            again.setLastcheckedat(new Timestamp(System.currentTimeMillis()));
                            paymentRepository.save(again);
                        }
                    });
                } catch (RuntimeException ignored) {
                    log.warn("Could not record the failed check for payment {}", checkoutId);
                }
            }
        }
    }

    private void reconcileOne(String checkoutId, int attempts, long now) {
        {
            Optional<MpesaServiceImpl.StkQueryResult> result = mpesaService.verifyCheckout(checkoutId);
            transactionTemplate.executeWithoutResult(tx -> {
                Payment locked = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutId);
                if (locked == null || !"pending".equalsIgnoreCase(locked.getPaymentstatus())) {
                    return; // the callback got there first
                }
                if (result.isPresent()) {
                    boolean ok = "0".equals(result.get().resultCode());
                    log.info("Reconciler settled payment {} for order {} as {}", checkoutId, locked.getOrderfk(),
                            ok ? "PAID" : "failed (" + result.get().resultDesc() + ")");
                    paymentSettlement.applyVerifiedStkResult(locked, ok, result.get().resultDesc(), null, null);
                    return;
                }
                locked.setCheckattempts(attempts + 1);
                locked.setLastcheckedat(new Timestamp(System.currentTimeMillis()));
                boolean dayOld = locked.getCreatedat() != null && now - locked.getCreatedat().getTime() > 24 * 60 * MINUTE;
                if (dayOld) {
                    locked.setPaymentstatus("unverified");
                    locked.setStatus("Could not be confirmed with Safaricom - check the M-Pesa portal");
                    log.error("Payment {} for order {} could not be verified within 24h; marked unverified for staff",
                            checkoutId, locked.getOrderfk());
                }
                paymentRepository.save(locked);
            });
        }
    }

    /**
     * A push whose reply we never got and whose callback has not come in three
     * hours did not take money. Mark it failed so the order can expire and its
     * stock go back. If Safaricom's callback still turns up later, the callback
     * finds no match and alerts staff with the receipt.
     */
    void giveUpOnUnconfirmedPushes() {
        Timestamp before = new Timestamp(System.currentTimeMillis() - MpesaServiceImpl.UNCONFIRMED_PUSH_WINDOW_MS);
        for (Payment p : paymentRepository.findTop50ByPaymentstatusAndMpesaexpresscheckoutrequestidIsNullAndCreatedatBeforeOrderByIdAsc(
                MpesaServiceImpl.UNCONFIRMED_PUSH, before)) {
            Integer changed = transactionTemplate.execute(tx -> paymentRepository.failUnconfirmedPush(p.getId()));
            if (changed != null && changed > 0) {
                log.info("Unconfirmed push for order {} saw no payment in 3h; marked failed", p.getOrderfk());
            }
        }
    }

    /**
     * How long an unpaid M-Pesa order holds its stock. Staff set it in Settings
     * (checkout.unpaid_hold_minutes) - shortened for a flash sale, so stock held
     * by abandoned checkouts comes back quickly - and the application property
     * is only the fallback when the setting cannot be read.
     */
    int unpaidHoldMinutes() {
        try {
            return settingsService.number("checkout.unpaid_hold_minutes");
        } catch (RuntimeException unreadable) {
            log.warn("Could not read checkout.unpaid_hold_minutes; using {} minutes", unpaidExpiryMinutes, unreadable);
            return unpaidExpiryMinutes;
        }
    }

    void expireUnpaidOrders() {
        int unpaidExpiryMinutes = unpaidHoldMinutes();
        Timestamp before = new Timestamp(System.currentTimeMillis() - unpaidExpiryMinutes * MINUTE);
        for (Order order : orderRepository.findUnpaidHoldingStock(before)) {
            Payment latest = paymentRepository.findTopByOrderfkOrderByIdDesc(order.getId());
            String state = latest == null || latest.getPaymentstatus() == null ? "none"
                    : latest.getPaymentstatus().toLowerCase(java.util.Locale.ROOT);
            // A payment that might still succeed, or has, keeps its stock.
            if (state.equals("pending") || state.equals("unverified") || state.equals("success")
                    || state.equals(MpesaServiceImpl.UNCONFIRMED_PUSH)) {
                continue;
            }
            paymentSettlement.expireUnpaid(order,
                    "Not paid within " + unpaidExpiryMinutes + " minutes; reserved stock released");
            log.info("Order {} expired unpaid; stock released", order.getOrderid());
        }
    }

    /** Retailer credit orders staff never approved give their stock back. */
    void expirePendingCreditOrders() {
        int hours = settingsService.number("retailer.pending_hold_hours");
        Timestamp before = new Timestamp(System.currentTimeMillis() - hours * 60 * MINUTE);
        for (Order order : retailerOrderRepository.findPendingCreditBefore(before)) {
            if (paymentSettlement.expirePendingCredit(order,
                    "Credit order not approved within " + hours + " hours; reserved stock released")) {
                log.info("Credit order {} expired unapproved; stock released", order.getOrderid());
            }
        }
    }

    private boolean tryLock(Connection c) throws Exception {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            ps.setLong(1, LOCK_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    private void unlock(Connection c) {
        try (PreparedStatement ps = c.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            ps.setLong(1, LOCK_KEY);
            ps.executeQuery().close();
        } catch (Exception e) {
            log.warn("Could not release reconciliation lock; it is released when the connection closes", e);
        }
    }
}
