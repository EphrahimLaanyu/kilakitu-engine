package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.entity.PaymentActivity;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.OrderStatusHistoryRepository;
import com.nawiri.rentpesa.engine.repository.PaymentActivityRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * The one place that decides what money and stock mean for an order.
 *
 * Rules, in plain words:
 *  - An order's {@code status} is set by the server, never by the client:
 *    1 = waiting for full M-Pesa payment, 2 = pay on delivery, 3 = waiting for
 *    a deposit / first instalment, 4 = payment received, -1 = payment failed
 *    or expired.
 *  - Money is counted only after Safaricom has confirmed it: an STK push that
 *    the STK Query API reports as successful, or a paybill confirmation.
 *    {@code amountreceived} holds that total; {@code balance} is what is still
 *    owed. A failed payment never adds money.
 *  - Every order takes its stock at checkout, prepaid included, so the same last
 *    unit cannot be paid for twice. Stock goes back at most once, and only if
 *    it was actually taken.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentSettlement {

    public static final int AWAITING_FULL_PAYMENT = 1;
    public static final int PAY_ON_DELIVERY = 2;
    public static final int AWAITING_DEPOSIT = 3;
    public static final int PAYMENT_RECEIVED = 4;
    public static final int PAYMENT_FAILED = -1;
    /** Retailer credit order waiting for staff approval; its stock is held. */
    public static final int CREDIT_PENDING = 5;
    /** Retailer credit order approved: it may be shipped, and its balance is owed. */
    public static final int CREDIT_APPROVED = 6;
    /** The payment tag every retailer credit order carries. */
    public static final String RETAILER_CREDIT = "Retailer credit";

    /**
     * A retailer credit order follows different money rules from a checkout:
     * it is shipped before it is paid, and is paid down in parts over time.
     */
    public static boolean isCreditOrder(Order order) {
        return order != null && RETAILER_CREDIT.equalsIgnoreCase(String.valueOf(order.getPaymenttag()).trim());
    }

    /** Deal units and promo uses travel with the stock: released and reinstated with it (V16). */
    private final DealService dealService;
    private final PromoService promoService;
    private final OrderRepository orderRepository;
    private final OrderDetailRepository orderDetailRepository;
    private final ProductRepository productRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentActivityRepository paymentActivityRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final CheckoutPricing checkoutPricing;
    private final SmsServiceImpl smsService;
    private final CartServiceImpl cartService;

    @Value("${alerts.low-stock-phone:}")
    private String staffAlertPhone;

    /** The status an order starts in, derived from how the customer chose to pay. */
    public static int initialStatus(String paymentTag) {
        if (paymentTag == null) {
            return AWAITING_FULL_PAYMENT;
        }
        String tag = paymentTag.trim().toLowerCase(java.util.Locale.ROOT);
        if (tag.equals("pay on delivery")) {
            return PAY_ON_DELIVERY;
        }
        if (tag.equals("deposit") || tag.startsWith("lipa mdogo")) {
            return AWAITING_DEPOSIT;
        }
        return AWAITING_FULL_PAYMENT;
    }

    /**
     * Whether this order took stock off the shelf.
     *
     * Orders placed by this version record it. For orders placed before the
     * upgrade the old rules apply: pay-on-delivery orders reserved at checkout,
     * prepaid orders were decremented only once their payment was confirmed.
     */
    public boolean stockWasTaken(Order order) {
        if (order.getStockreserved() != null) {
            return order.getStockreserved();
        }
        return "Pay on delivery".equalsIgnoreCase(order.getPaymenttag()) || order.getStatus() == PAYMENT_RECEIVED;
    }

    /**
     * Puts an order's stock back, at most once, and only if it was taken.
     * Returns true when stock was actually restored by this call.
     */
    @Transactional
    public boolean releaseStock(Order order, String why) {
        if (!stockWasTaken(order)) {
            log.info("Order {} never took stock; nothing to put back ({})", order.getOrderid(), why);
            return false;
        }
        if (orderRepository.claimStockRelease(order.getId()) == 0) {
            log.info("Order {} stock was already put back; ignoring ({})", order.getOrderid(), why);
            order.setStockreleased(true);
            return false;
        }
        order.setStockreleased(true);
        List<OrderDetail> details = detailsInLockOrder(order);
        for (OrderDetail detail : details) {
            int quantity = Math.max(detail.getQuantity(), 1);
            if (productRepository.restoreStock(detail.getProductfk(), quantity) == 0) {
                log.warn("Order {} references missing product {}; nothing restored for it",
                        order.getOrderid(), detail.getProductfk());
                continue;
            }
            log.info("Order {} returned {} of product {} to stock ({})",
                    order.getOrderid(), quantity, detail.getProductfk(), why);
        }
        // After the products, in the same lock order checkout takes them in.
        dealService.giveBack(details);
        promoService.release(order.getId());
        return true;
    }

    /**
     * Applies a result that Safaricom's STK Query API has confirmed. The caller
     * must hold the payment row lock (PaymentRepository#findByMpesaexpresscheckoutrequestid)
     * so two callbacks, or a callback and the reconciler, cannot both count it.
     */
    @Transactional
    public void applyVerifiedStkResult(Payment payment, boolean successful, String description,
                                       String receipt, String transactionDate) {
        if ("success".equalsIgnoreCase(payment.getPaymentstatus())) {
            log.info("Payment {} already counted; ignoring repeat result", payment.getMpesaexpresscheckoutrequestid());
            return;
        }
        if (!successful && "failed".equalsIgnoreCase(payment.getPaymentstatus())) {
            return;
        }

        payment.setPaymentstatus(successful ? "success" : "failed");
        payment.setStatus(successful ? "paid" : (description == null || description.isBlank()
                ? "Payment was not completed" : description));
        if (successful) {
            // The amount counted is what WE asked Safaricom to charge for this
            // checkout request, never the amount claimed in the callback body.
            payment.setMpesaexpressreceiptnumber(receipt == null || receipt.isBlank() ? "verified" : receipt);
            payment.setMpesaexpresstransactiondate(transactionDate);
            payment.setMpesaexpressamount(String.valueOf(payment.getAmount()));
        }
        paymentRepository.save(payment);

        PaymentActivity activity = paymentActivityRepository.findTopByOrderfkOrderByIdDesc(payment.getOrderfk());
        if (activity != null) {
            activity.setStatus(successful ? 1 : -1);
            paymentActivityRepository.save(activity);
        }

        Order order = orderRepository.findById(payment.getOrderfk());
        if (order == null) {
            log.error("Verified payment {} points at missing order {}", payment.getMpesaexpresscheckoutrequestid(),
                    payment.getOrderfk());
            return;
        }
        if (successful) {
            creditOrder(order, payment.getAmount(), "M-Pesa " + payment.getMpesaexpressreceiptnumber(), true);
        } else {
            paymentFailed(order, payment.getStatus());
        }
    }

    /**
     * Records money that Safaricom has confirmed against an order, and settles
     * its status, balance and stock. Idempotency is the caller's job: STK
     * payments are counted once via the payment row, paybill ones via the
     * transaction id.
     */
    @Transactional
    public void creditOrder(Order detached, int amount, String source) {
        creditOrder(detached, amount, source, false);
    }

    /**
     * @param amountWasRequested true when the amount is one we asked Safaricom
     *        to charge (an STK push for this order's full payment or deposit).
     *        A paybill amount is whatever the customer chose to send, so the
     *        order only counts as paid once enough of it has arrived. Before,
     *        KES 10 against a KES 40,000 order marked it "Payment received".
     */
    @Transactional
    public void creditOrder(Order detached, int amount, String source, boolean amountWasRequested) {
        Order order = fresh(detached);
        int before = order.getAmountreceived() == null ? 0 : order.getAmountreceived();
        int received = before + Math.max(amount, 0);
        order.setAmountreceived(received);
        order.setBalance(Math.max(order.getTotalcost() - received, 0));
        boolean wasReleased = Boolean.TRUE.equals(order.getStockreleased());
        boolean legacyUnreserved = !wasReleased && !stockWasTaken(order);
        boolean credit = isCreditOrder(order);
        // A credit order is settled only when nothing is owed. For a checkout,
        // the STK amount we requested IS the amount due (full price or the
        // deposit), so its confirmation settles the order; for a credit order
        // the retailer chose to pay part of a balance, and a KES 1,000 payment
        // against KES 18,000 owed must not wipe the debt.
        boolean enough = credit ? order.getBalance() == 0 : amountWasRequested
                || order.getBalance() == 0
                || ((CheckoutPricing.DEPOSIT.equalsIgnoreCase(String.valueOf(order.getPaymenttag()).trim())
                        || CheckoutPricing.isInstalmentPlan(order.getPaymenttag()))
                    && received >= checkoutPricing.minimumDeposit(order.getTotalcost()));
        boolean newlyPaid = enough && order.getStatus() != PAYMENT_RECEIVED;
        if (enough) {
            order.setStatus(PAYMENT_RECEIVED);
        } else if (credit) {
            history(order, "Credit repayment of KES " + amount + " (" + source + ") received; KES "
                    + order.getBalance() + " still owed.");
        } else {
            history(order, "Part payment of KES " + amount + " (" + source + ") received; KES "
                    + order.getBalance() + " still owed before this order counts as paid.");
        }

        if (legacyUnreserved) {
            // Placed before the upgrade: the old rules took stock at payment.
            takeStockAfterPayment(order);
            order.setStockreserved(true);
        }
        orderRepository.save(order);
        log.info("Order {} credited KES {} from {}; received {} of {}, balance {}",
                order.getOrderid(), amount, source, received, order.getTotalcost(), order.getBalance());
        if (newlyPaid && credit) {
            history(order, "Credit order fully repaid (" + source + ").");
        }
        if (newlyPaid && !credit) {
            // After the payment has committed, in its own transaction. A failure
            // inside the payment's transaction would mark it rollback-only and
            // undo the verified payment along with the tidy-up.
            int userId = order.getUserfk();
            List<Integer> paidProducts = orderDetailRepository.findAllByOrderfk(order.getId())
                    .stream().map(OrderDetail::getProductfk).toList();
            Runnable tidy = () -> {
                try {
                    cartService.removePaidItems(userId, paidProducts);
                } catch (RuntimeException e) {
                    log.warn("Could not take paid items out of account {}'s cart", userId, e);
                }
            };
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                        new org.springframework.transaction.support.TransactionSynchronization() {
                            @Override
                            public void afterCommit() {
                                tidy.run();
                            }
                        });
            } else {
                tidy.run();
            }
        }

        if (wasReleased) {
            // The customer paid after the order was cancelled or had expired and
            // its stock was put back. The money is real, so it is recorded; a
            // person must decide whether to reinstate the order or refund.
            String note = "Payment of KES " + amount + " (" + source + ") arrived after this order was cancelled "
                    + "or expired and its stock was released. Reinstate it or refund the customer.";
            history(order, note);
            alertStaff("KilaKitu: order " + order.getOrderid() + " was PAID (KES " + amount
                    + ") after cancellation/expiry. Reinstate or refund.");
        }
    }

    /**
     * Puts a paid order's stock back on hold after it had been released (the
     * customer paid after the order expired or was cancelled), so staff can
     * ship it. All or nothing: if any item has sold out meanwhile, nothing is
     * taken and the caller is told which one.
     */
    @Transactional
    public void reinstateStock(Order detached) {
        Order order = fresh(detached);
        if (!Boolean.TRUE.equals(order.getStockreleased())) {
            return;
        }
        for (OrderDetail detail : detailsInLockOrder(order)) {
            int quantity = Math.max(detail.getQuantity(), 1);
            if (productRepository.reserveStock(detail.getProductfk(), quantity) == 0) {
                Product product = productRepository.findById(detail.getProductfk());
                String name = product == null ? ("product " + detail.getProductfk()) : product.getName();
                throw new com.nawiri.rentpesa.engine.exception.BadRequestException(name
                        + " is no longer in stock, so this paid order cannot be reinstated. Refund the customer, "
                        + "or restock the item first.");
            }
        }
        List<OrderDetail> details = detailsInLockOrder(order);
        dealService.retake(details);
        promoService.reinstate(order.getId());
        order.setStockreleased(false);
        order.setStockreserved(true);
        orderRepository.save(order);
        history(order, "Paid after expiry/cancellation; stock taken again so the order can be fulfilled.");
    }

    /** A verified failure: the prompt was cancelled, timed out or declined. */
    @Transactional
    public void paymentFailed(Order detached, String why) {
        Order order = fresh(detached);
        if (isCreditOrder(order)) {
            // A declined or abandoned repayment prompt changes nothing about a
            // credit order: the goods may already be with the retailer, and the
            // debt is still owed. Failing it would release its stock and put
            // the same units on sale twice.
            history(order, "A repayment prompt did not complete: " + why);
            return;
        }
        if (order.getStatus() == PAYMENT_RECEIVED) {
            // Something else (an earlier prompt, or paybill) already paid it.
            return;
        }
        order.setStatus(PAYMENT_FAILED);
        releaseStock(order, "payment failed: " + why);
        orderRepository.save(order);
    }

    /** An unpaid prepaid order that has held stock too long gives it back. */
    @Transactional
    public void expireUnpaid(Order detached, String why) {
        Order order = fresh(detached);
        if (order.getStatus() == PAYMENT_RECEIVED || isCreditOrder(order)) {
            // Credit orders are never "unpaid checkouts"; pending ones have their
            // own expiry (expirePendingCredit), approved ones never expire.
            return;
        }
        order.setStatus(PAYMENT_FAILED);
        boolean released = releaseStock(order, why);
        orderRepository.save(order);
        if (released) {
            history(order, why);
        }
    }

    /**
     * A credit order staff never approved gives its stock back after the hold
     * window (retailer.pending_hold_hours). Only status 5: an approved order is
     * the retailer's, shipped or not, and is never expired by a timer.
     */
    @Transactional
    public boolean expirePendingCredit(Order detached, String why) {
        Order order = fresh(detached);
        if (!isCreditOrder(order) || order.getStatus() != CREDIT_PENDING) {
            return false;
        }
        order.setStatus(PAYMENT_FAILED);
        boolean released = releaseStock(order, why);
        orderRepository.save(order);
        history(order, why);
        return released;
    }

    /**
     * Works on the order as it is in the database inside this transaction.
     *
     * An Order carries its lines and their Products (cascade ALL). Saving an
     * order object that was loaded earlier, outside this transaction, merged
     * that stale copy back - including every product's old stock figure - and
     * silently undid the stock just restored. Found by payment_scenarios.py.
     */
    private Order fresh(Order order) {
        // Locked: see OrderRepository#findByIdForUpdate.
        Order current = orderRepository.findByIdForUpdate(order.getId());
        return current == null ? order : current;
    }

    /** Legacy prepaid orders only: the old decrement-on-payment behaviour. */
    private void takeStockAfterPayment(Order order) {
        for (OrderDetail detail : detailsInLockOrder(order)) {
            int quantity = Math.max(detail.getQuantity(), 1);
            if (productRepository.reserveStock(detail.getProductfk(), quantity) == 0) {
                Product product = productRepository.findById(detail.getProductfk());
                String name = product == null ? ("product " + detail.getProductfk()) : product.getName();
                log.error("OVERSOLD: paid order {} needs {} of {} but stock is short", order.getOrderid(), quantity, name);
                history(order, "Paid, but " + name + " was out of stock. Contact the customer before dispatch.");
                alertStaff("KilaKitu OVERSOLD - " + name + " on paid order " + order.getOrderid());
            }
        }
    }

    /**
     * An order's lines in product-id order - the same order checkout reserves
     * in - so putting stock back and taking it can never deadlock each other.
     */
    private List<OrderDetail> detailsInLockOrder(Order order) {
        List<OrderDetail> details = new java.util.ArrayList<>(orderDetailRepository.findAllByOrderfk(order.getId()));
        details.sort(java.util.Comparator.comparingInt(OrderDetail::getProductfk));
        return details;
    }

    private void history(Order order, String note) {
        String status = order.getFulfilmentstatus() == null ? "PLACED" : order.getFulfilmentstatus();
        orderStatusHistoryRepository.save(OrderStatusHistory.builder()
                .orderfk(order.getId())
                .fromstatus(status)
                .tostatus(status)
                .note(note.length() > 500 ? note.substring(0, 500) : note)
                .changedby("payments")
                .changedat(new Timestamp(System.currentTimeMillis()))
                .build());
    }

    /**
     * Texts the staff alert phone through Mobile Sasa (SMS_TOKEN), the same
     * route as login codes. It used the retired provider's SMS_API_KEY /
     * SMS_PARTNER_ID, which production does not set, so every alert threw
     * inside a background task and nobody was told.
     */
    public void alertStaff(String message) {
        log.warn("STAFF ALERT: {}", message);
        if (staffAlertPhone == null || staffAlertPhone.isBlank()) {
            log.warn("No LOW_STOCK_ALERT_PHONE set; staff alert only logged");
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                smsService.sendSms(staffAlertPhone, message);
            } catch (Exception e) {
                log.error("Could not send staff alert SMS", e);
            }
        });
    }
}
