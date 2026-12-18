package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.util.concurrent.CompletableFuture;

/**
 * Proof that a delivery reached the person it was meant for.
 *
 * The customer is texted a six-digit code when their order is dispatched. The
 * rider cannot mark it delivered without typing that code back. Nobody inside
 * the business can read it - only the hash is stored - so a delivery cannot be
 * confirmed from a desk, and a rider cannot confirm one they never made.
 *
 * WHAT THIS DOES NOT PROVE
 * That the right goods were inside the parcel, or that the customer was happy
 * with them. It proves a handover happened with someone holding the customer's
 * phone. That is a much smaller claim than "delivered", and it is worth being
 * honest about which one the shop is actually making.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DeliveryConfirmation {

    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final SmsServiceImpl smsService;
    private final PasswordEncoder passwordEncoder;
    private final OrderEventPublisher orderEventPublisher;

    /** Wrong codes allowed before the order locks. */
    @Value("${app.delivery.max-code-attempts:5}")
    private int maxAttempts;

    /** Re-sends of the code allowed per order, so it cannot be used to spam a phone. */
    @Value("${app.delivery.max-code-resends:5}")
    private int maxResends;

    /** Shortest gap between re-sends, in minutes. */
    @Value("${app.delivery.resend-gap-minutes:2}")
    private int resendGapMinutes;

    /**
     * SecureRandom, not Random. A predictable generator would let anyone who
     * saw one code work out the next, which is the whole mechanism gone.
     */
    private static final SecureRandom RANDOM = new SecureRandom();

    // ---- issuing ---------------------------------------------------------

    /**
     * Makes a code for an order that has just been dispatched and texts it to
     * the customer. Called from the fulfilment transition, not by a controller:
     * the code must appear at the moment of dispatch and at no other time.
     */
    @Transactional
    public void issue(Order order) {
        String code = sixDigits();
        Timestamp now = new Timestamp(System.currentTimeMillis());

        order.setDeliverycodehash(passwordEncoder.encode(code));
        order.setDeliverycodeissuedat(now);
        order.setDeliverycodeattempts(0);
        order.setDeliverycodelockeduntil(null);
        order.setDeliverycodesentcount(1);
        order.setDeliverycodelastsentat(now);
        orderRepository.save(order);
        // No push here: issue() only runs from OrderServiceImpl.updateFulfilment,
        // which pushes the dispatched order once the whole change commits.

        // Texted only once the dispatch is saved: if the change rolled back, the
        // customer would otherwise hold a code for an order still marked packed.
        AfterCommit.run(() -> send(order, code, "dispatch"));
        // The code itself is never logged. A log line with the code in it is a
        // second copy of the secret, kept somewhere far easier to read.
        log.info("Delivery code issued for order {}", order.getOrderid());
    }

    // ---- confirming ------------------------------------------------------

    /**
     * Checks the code the customer read out. Returns the order ready to be
     * marked delivered, or throws with a message the rider can act on.
     *
     * noRollbackFor matters here: a wrong guess still has to record itself
     * (the attempt count, and eventually the lock) even though it ends in a
     * thrown BadRequestException - Spring's default rollback-on-RuntimeException
     * would otherwise silently undo that save on every wrong attempt, and the
     * five-strikes lock would never actually engage.
     */
    @Transactional(noRollbackFor = BadRequestException.class)
    public Order confirm(int orderId, String typedCode, String actor) {
        Order order = load(orderId);

        if (order.getDeliveryconfirmedat() != null) {
            throw new BadRequestException("This delivery has already been confirmed");
        }
        if (order.getDeliverycodehash() == null) {
            throw new BadRequestException(
                    "No delivery code has been issued for this order. Mark it dispatched first.");
        }
        if (isLocked(order)) {
            throw new BadRequestException(
                    "Too many wrong codes on this order. A manager has to confirm it instead.");
        }

        String cleaned = typedCode == null ? "" : typedCode.replaceAll("\\D", "");
        if (cleaned.length() != 6) {
            throw new BadRequestException("The delivery code is six digits");
        }

        if (!passwordEncoder.matches(cleaned, order.getDeliverycodehash())) {
            int attempts = attempts(order) + 1;
            order.setDeliverycodeattempts(attempts);
            int left = maxAttempts - attempts;
            if (left <= 0) {
                order.setDeliverycodelockeduntil(
                        new Timestamp(System.currentTimeMillis() + 86_400_000L));
                orderRepository.save(order);
                AfterCommit.run(() -> orderEventPublisher.publishAdminEvent(order));
                log.warn("Order {} locked after {} wrong delivery codes, last tried by {}",
                         order.getOrderid(), attempts, actor);
                throw new BadRequestException(
                        "That code is wrong and this order is now locked. A manager has to confirm it.");
            }
            orderRepository.save(order);
            AfterCommit.run(() -> orderEventPublisher.publishAdminEvent(order));
            log.warn("Wrong delivery code for order {} by {} ({} of {})",
                     order.getOrderid(), actor, attempts, maxAttempts);
            throw new BadRequestException("That code is not right. "
                    + left + (left == 1 ? " try" : " tries") + " left before this order locks.");
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        order.setDeliveryconfirmedat(now);
        order.setDeliveryconfirmedby(actor);
        // The hash is cleared once used. A spent code should not sit in the
        // database waiting to be replayed against a returned-then-redelivered order.
        order.setDeliverycodehash(null);
        Order saved = orderRepository.save(order);
        AfterCommit.run(() -> orderEventPublisher.publishAdminEvent(saved));
        log.info("Order {} delivery confirmed by {}", saved.getOrderid(), actor);
        return saved;
    }

    /**
     * Confirms without a code, for the cases the code cannot cover: a flat
     * battery, a parcel left with a neighbour, a customer who never got the
     * text. Admin only, and the reason is kept - an override with no
     * explanation is indistinguishable from the fraud this is meant to catch.
     */
    @Transactional
    public Order override(int orderId, String reason, String actor) {
        Order order = load(orderId);
        if (order.getDeliveryconfirmedat() != null) {
            throw new BadRequestException("This delivery has already been confirmed");
        }
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() < 10) {
            throw new BadRequestException(
                    "Say why this delivery is being confirmed without the customer's code "
                    + "(at least 10 characters). It is kept on the order.");
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        order.setDeliveryconfirmedat(now);
        order.setDeliveryconfirmedby(actor);
        order.setDeliveryoverridereason(trimmed);
        order.setDeliverycodehash(null);
        order.setDeliverycodelockeduntil(null);
        Order saved = orderRepository.save(order);
        AfterCommit.run(() -> orderEventPublisher.publishAdminEvent(saved));
        log.warn("Order {} delivery OVERRIDDEN by {}: {}", saved.getOrderid(), actor, trimmed);
        return saved;
    }

    /**
     * Sends the code again. A new code is generated rather than resending the
     * old one, so a text read over somebody's shoulder an hour ago is useless.
     */
    @Transactional
    public void resend(int orderId, String actor) {
        Order order = load(orderId);
        if (order.getDeliveryconfirmedat() != null) {
            throw new BadRequestException("This delivery has already been confirmed");
        }
        if (order.getDeliverycodeissuedat() == null) {
            throw new BadRequestException("This order has not been dispatched yet");
        }

        int sent = order.getDeliverycodesentcount() == null ? 0 : order.getDeliverycodesentcount();
        if (sent >= maxResends) {
            throw new BadRequestException(
                    "The code has been sent " + sent + " times already. A manager has to confirm this one.");
        }
        Timestamp last = order.getDeliverycodelastsentat();
        if (last != null
                && System.currentTimeMillis() - last.getTime() < resendGapMinutes * 60_000L) {
            throw new BadRequestException(
                    "A code was just sent. Wait " + resendGapMinutes + " minutes before asking for another.");
        }

        String code = sixDigits();
        Timestamp now = new Timestamp(System.currentTimeMillis());
        order.setDeliverycodehash(passwordEncoder.encode(code));
        order.setDeliverycodesentcount(sent + 1);
        order.setDeliverycodelastsentat(now);
        // A fresh code deserves a fresh allowance of tries; the old wrong
        // guesses were against a code that no longer exists.
        order.setDeliverycodeattempts(0);
        orderRepository.save(order);
        AfterCommit.run(() -> orderEventPublisher.publishAdminEvent(order));

        AfterCommit.run(() -> send(order, code, "resend by " + actor));
        log.info("Delivery code resent for order {} ({} of {})",
                 order.getOrderid(), sent + 1, maxResends);
    }

    // ---- helpers ---------------------------------------------------------

    /** True when this order still needs a code before it can be delivered. */
    public boolean awaitingConfirmation(Order order) {
        return order.getDeliveryconfirmedat() == null;
    }

    private Order load(int orderId) {
        Order order = orderRepository.findById(orderId);
        if (order == null) {
            throw new BadRequestException("The order does not exist");
        }
        return order;
    }

    private int attempts(Order order) {
        return order.getDeliverycodeattempts() == null ? 0 : order.getDeliverycodeattempts();
    }

    private boolean isLocked(Order order) {
        Timestamp until = order.getDeliverycodelockeduntil();
        return until != null && until.getTime() > System.currentTimeMillis();
    }

    /**
     * 100000-999999, so the code is always six digits. Leading zeros are
     * avoided deliberately: they get lost when a code is read aloud, typed into
     * a numeric field, or pasted through a spreadsheet, and every one of those
     * turns into a customer being told their correct code is wrong.
     */
    private String sixDigits() {
        return String.valueOf(100000 + RANDOM.nextInt(900000));
    }

    private void send(Order order, String code, String why) {
        User customer = userRepository.findById(order.getUserfk()).orElse(null);
        if (customer == null || customer.getPhone() == null || customer.getPhone().isBlank()) {
            log.warn("Order {} has no phone number; delivery code could not be sent ({})",
                     order.getOrderid(), why);
            return;
        }
        String phone = customer.getPhone();
        String text = "Your KilaKitu delivery code for order " + order.getOrderid()
                + " is " + code + ". Give it to the rider only when your parcel is in your hands."
                + " No one from KilaKitu will ever call you to ask for it.";
        CompletableFuture.runAsync(() -> smsService.sendSms(phone, text))
                .exceptionally(exception -> {
                    log.error("Could not send delivery code SMS for order {}", order.getOrderid(), exception);
                    return null;
                });
    }
}
