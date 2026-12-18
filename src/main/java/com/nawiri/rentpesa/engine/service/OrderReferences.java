package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.utils.Common;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Hands out the two references an order carries, and makes sure neither repeats.
 *
 * <h2>What was wrong</h2>
 * Both were {@code Common.randomAlphaNumeric(n)} called once, with nothing
 * checking the result and no constraint behind it. Five characters is 60
 * million combinations, which sounds like plenty - but the question is not
 * "will the next one clash with a particular order", it is "will ANY TWO ever
 * clash", and that arrives far sooner: 0.8% by a thousand orders, 56% by ten
 * thousand, a certainty by fifty.
 *
 * <h2>What a clash actually did</h2>
 * A repeated <strong>order number</strong> broke tracking. The lookup takes the
 * first match, so a customer entering their own number was handed somebody
 * else's order, failed the phone check, and was told - of their own valid order
 * - that it could not be found. Not a leak, thanks to that check. Just a
 * customer who cannot see their delivery and no way to explain why.
 *
 * A repeated <strong>paybill reference</strong> was worse: that lookup returns
 * a single order, so two matches throw, inside the handler for a payment that
 * has already left the customer's phone.
 *
 * <h2>What this does</h2>
 * Generates, asks whether it is taken, and tries again if it is. The database
 * carries matching unique indexes (V6), so this is the courteous check and the
 * index is the real one: if two instances generate the same reference in the
 * same instant, both pass this check and the second insert is refused.
 *
 * Order numbers widen from five characters to eight - not because the retry
 * needs it, but because a reference nobody has to read aloud may as well be
 * roomy, and eight makes a clash a once-in-a-shop's-lifetime event rather than
 * something the retry handles weekly.
 *
 * The paybill reference stays at six. A customer types that one into M-Pesa by
 * hand, and every extra character is another chance to fat-finger a payment.
 * Its uniqueness comes from the retry and the index, not from length.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderReferences {

    private static final int ORDER_ID_LENGTH = 8;
    private static final int PAYBILL_REF_LENGTH = 6;

    /**
     * Far more attempts than the arithmetic needs. It guards against a bug - a
     * generator returning a constant, say - becoming an infinite loop inside a
     * checkout, rather than expecting ten real collisions.
     */
    private static final int ATTEMPTS = 10;

    private final OrderRepository orderRepository;

    /** The number a customer quotes to track their order. */
    public String nextOrderId() {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            String candidate = Common.randomAlphaNumeric(ORDER_ID_LENGTH);
            if (!orderRepository.existsByOrderidIgnoreCase(candidate)) {
                return candidate;
            }
            log.warn("Order number {} was already taken; generating another (attempt {})",
                    candidate, attempt);
        }
        throw new IllegalStateException(
                "Could not generate an unused order number in " + ATTEMPTS + " attempts");
    }

    /** The account number a customer enters against the paybill. */
    public String nextPaybillRef() {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            String candidate = Common.randomAlphaNumeric(PAYBILL_REF_LENGTH);
            if (!orderRepository.existsByPaybillref(candidate)) {
                return candidate;
            }
            log.warn("Paybill reference {} was already taken; generating another (attempt {})",
                    candidate, attempt);
        }
        throw new IllegalStateException(
                "Could not generate an unused paybill reference in " + ATTEMPTS + " attempts");
    }
}
