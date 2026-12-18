package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.exception.BadRequestException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Prices a checkout: what the goods cost, what the customer is asked to pay
 * now, and what is carried as a balance.
 *
 * Every figure is recomputed from the catalogue and the delivery fee; nothing
 * the client sent about money is trusted, except the deposit the customer chose,
 * and that only inside the bounds checked here.
 *
 * This lived as a private method inside {@code OrderServiceImpl}, returning a
 * private record, so the money rules - the deposit minimum above all - could
 * not be tested without standing up the whole order service. It has no
 * dependencies and no state beyond one setting, so it is tested directly.
 */
@Component
public class CheckoutPricing {

    public static final String PAY_ON_DELIVERY = "Pay on delivery";
    public static final String MPESA = "Mpesa";
    public static final String CARD = "Card";
    public static final String PAYSTACK = "Paystack";
    public static final String DEPOSIT = "Deposit";

    /** Smallest deposit / first instalment, as a percentage of the order. */
    private final int minDepositPercent;

    public CheckoutPricing(@Value("${app.checkout.min-deposit-percent:20}") int minDepositPercent) {
        // Refuse to start on a nonsense setting rather than take KES 0 deposits
        // (0%) or refuse every deposit there is (over 100%).
        if (minDepositPercent < 1 || minDepositPercent > 100) {
            throw new IllegalStateException(
                    "app.checkout.min-deposit-percent must be between 1 and 100, was " + minDepositPercent);
        }
        this.minDepositPercent = minDepositPercent;
    }

    /** One cart line, as priced: the catalogue's cost and discount, and how many. */
    public record Line(int cost, int discount, int quantity) {}

    /**
     * total = goods + delivery. paid = what the customer is asked for now.
     * balance = what is left once that payment lands.
     */
    public record Amounts(int total, int paid, int balance) {}

    /**
     * The price of one item after its discount. The ONLY place this is worked
     * out - the cart, checkout and order tracking all call it, so what the
     * shopper is shown is what they are charged.
     *
     * A discount larger than the price makes the item free, never a payment to
     * the customer. A NEGATIVE discount counts as none: it is a data-entry
     * mistake, and taking it at face value raised the price (product 130
     * carried -17,100 and checkout charged that on top of the cost). A discount
     * can only ever lower what is paid.
     */
    public static int unitPrice(int cost, int discount) {
        return (int) Math.max((long) cost - Math.max(discount, 0), 0);
    }

    /** What the goods cost, before delivery. */
    public int itemsTotal(List<Line> lines) {
        long total = 0;
        for (Line line : lines) {
            long unitPrice = unitPrice(line.cost(), line.discount());
            total = Math.addExact(total, Math.multiplyExact(unitPrice, line.quantity()));
        }
        if (total <= 0 || total > Integer.MAX_VALUE) {
            throw new BadRequestException("The cart total is invalid");
        }
        return (int) total;
    }

    /**
     * Prices the order for a payment method.
     *
     * @param itemsTotal      from {@link #itemsTotal}
     * @param paymentTag      the payment method the customer picked
     * @param requestedAmount the deposit or first instalment they chose; ignored
     *                        for full payment and pay on delivery
     * @param deliveryFee     from the delivery zone table; negative counts as 0
     */
    public Amounts amounts(int itemsTotal, String paymentTag, int requestedAmount, int deliveryFee) {
        long total = Math.addExact((long) itemsTotal, Math.max(deliveryFee, 0));
        if (itemsTotal <= 0 || total > Integer.MAX_VALUE) {
            throw new BadRequestException("The cart total is invalid");
        }
        int safeTotal = (int) total;
        if (PAY_ON_DELIVERY.equalsIgnoreCase(paymentTag)) {
            return new Amounts(safeTotal, 0, safeTotal);
        }
        if (MPESA.equalsIgnoreCase(paymentTag)
                || CARD.equalsIgnoreCase(paymentTag)
                || PAYSTACK.equalsIgnoreCase(paymentTag)) {
            return new Amounts(safeTotal, safeTotal, 0);
        }
        // Lipa Mdogo Mdogo is settled the same way as a deposit: something now
        // by M-Pesa, the remainder carried. It is kept as a separate tag so the
        // order records which plan the customer was approved on.
        if (DEPOSIT.equalsIgnoreCase(paymentTag) || isInstalmentPlan(paymentTag)) {
            String what = isInstalmentPlan(paymentTag) ? "first payment" : "deposit";
            // A KES 1 "deposit" used to reserve a KES 100,000 laptop and mark it
            // part paid. The first payment must be a real share of the order.
            int minimum = minimumDeposit(safeTotal);
            if (requestedAmount < minimum || requestedAmount > safeTotal) {
                throw new BadRequestException("The " + what + " must be at least KES " + minimum
                        + " (" + minDepositPercent + "% of the order) and no more than the order total");
            }
            return new Amounts(safeTotal, requestedAmount, safeTotal - requestedAmount);
        }
        throw new BadRequestException("Select a supported payment method");
    }

    /**
     * The smallest deposit accepted on an order of this total, rounded UP to
     * the shilling, so a deposit is never a fraction below the stated percentage.
     * Integer arithmetic: no floating point anywhere near money.
     */
    public int minimumDeposit(int total) {
        return (int) (((long) total * minDepositPercent + 99) / 100);
    }

    /** The storefront's Lipa Mdogo Mdogo plan, however it is spelled. */
    public static boolean isInstalmentPlan(String paymentTag) {
        if (paymentTag == null) {
            return false;
        }
        return paymentTag.trim().toLowerCase(Locale.ROOT).startsWith("lipa mdogo");
    }
}
