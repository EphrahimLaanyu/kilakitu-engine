package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.exception.BadRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The checkout's money rules. A mistake here either takes the wrong amount
 * from a customer's phone or lets stock leave the shop on a token deposit,
 * and neither looks wrong in a smoke test - the order is created either way.
 */
class CheckoutPricingTest {

    private final CheckoutPricing pricing = new CheckoutPricing(20);

    private static CheckoutPricing.Line line(int cost, int discount, int qty) {
        return new CheckoutPricing.Line(cost, discount, qty);
    }

    // ---- goods total -------------------------------------------------------

    @Test
    @DisplayName("goods total is (cost - discount) x quantity, summed")
    void itemsTotal() {
        assertThat(pricing.itemsTotal(List.of(line(45_000, 5_000, 2), line(1_500, 0, 3))))
                .isEqualTo(84_500);
    }

    @Test
    @DisplayName("a negative discount is ignored, never added to the price")
    void negativeDiscountIgnored() {
        // Product 130 on the live catalogue: discount -17,100.
        assertThat(pricing.itemsTotal(List.of(line(25_000, -17_100, 1)))).isEqualTo(25_000);
        assertThat(pricing.itemsTotal(List.of(line(25_000, -17_100, 2), line(1_000, 100, 1)))).isEqualTo(50_900);
    }

    @Test
    @DisplayName("a discount bigger than the price makes the item free, not a payout")
    void oversizedDiscountIsFree() {
        assertThat(pricing.itemsTotal(List.of(line(1_000, 1_500, 1), line(2_000, 0, 1))))
                .isEqualTo(2_000);
    }

    @Test
    @DisplayName("a cart that adds up to nothing is refused")
    void zeroTotalRefused() {
        assertThatThrownBy(() -> pricing.itemsTotal(List.of(line(1_000, 1_000, 1))))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> pricing.itemsTotal(List.of()))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("a total too large for the order columns is refused, not wrapped negative")
    void overflowRefused() {
        assertThatThrownBy(() -> pricing.itemsTotal(List.of(line(Integer.MAX_VALUE, 0, 10))))
                .isInstanceOf(BadRequestException.class);
    }

    // ---- payment methods ---------------------------------------------------

    @Test
    @DisplayName("M-Pesa asks for everything, goods plus delivery, and carries nothing")
    void mpesaPaysInFull() {
        assertThat(pricing.amounts(10_000, "Mpesa", 1, 300))
                .isEqualTo(new CheckoutPricing.Amounts(10_300, 10_300, 0));
    }

    @Test
    @DisplayName("pay on delivery asks for nothing now and carries the lot")
    void payOnDelivery() {
        assertThat(pricing.amounts(10_000, "Pay on delivery", 9_999, 300))
                .isEqualTo(new CheckoutPricing.Amounts(10_300, 0, 10_300));
    }

    @Test
    @DisplayName("payment method names are matched without regard to case")
    void tagCaseInsensitive() {
        assertThat(pricing.amounts(500, "MPESA", 0, 0).paid()).isEqualTo(500);
        assertThat(pricing.amounts(500, "pay ON delivery", 0, 0).paid()).isZero();
    }

    @Test
    @DisplayName("a negative delivery fee is treated as free delivery, never a discount")
    void negativeDeliveryFee() {
        assertThat(pricing.amounts(1_000, "Mpesa", 0, -500).total()).isEqualTo(1_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Crypto", "", "Cash"})
    @DisplayName("an unknown payment method is refused")
    void unknownMethod(String tag) {
        assertThatThrownBy(() -> pricing.amounts(1_000, tag, 500, 0))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("supported payment method");
    }

    @Test
    @DisplayName("Card and Paystack ask for everything in full and carry nothing")
    void cardAndPaystackPayInFull() {
        assertThat(pricing.amounts(10_000, "Card", 0, 300))
                .isEqualTo(new CheckoutPricing.Amounts(10_300, 10_300, 0));
        assertThat(pricing.amounts(10_000, "Paystack", 0, 300))
                .isEqualTo(new CheckoutPricing.Amounts(10_300, 10_300, 0));
    }

    @Test
    @DisplayName("no payment method at all is refused")
    void nullMethod() {
        assertThatThrownBy(() -> pricing.amounts(1_000, null, 500, 0))
                .isInstanceOf(BadRequestException.class);
    }

    // ---- deposits and Lipa Mdogo Mdogo -------------------------------------

    @Test
    @DisplayName("a deposit of exactly the minimum is accepted, and the rest carried")
    void depositAtMinimum() {
        // 20% of 45,300 (goods 45,000 + delivery 300) is 9,060.
        assertThat(pricing.amounts(45_000, "Deposit", 9_060, 300))
                .isEqualTo(new CheckoutPricing.Amounts(45_300, 9_060, 36_240));
    }

    @Test
    @DisplayName("one shilling under the minimum is refused, with the minimum in the message")
    void depositBelowMinimum() {
        assertThatThrownBy(() -> pricing.amounts(45_000, "Deposit", 9_059, 300))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("KES 9060")
                .hasMessageContaining("20%");
    }

    @Test
    @DisplayName("the KES 1 deposit that used to reserve a KES 100,000 laptop is refused")
    void tokenDeposit() {
        assertThatThrownBy(() -> pricing.amounts(100_000, "Deposit", 1, 0))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("a deposit larger than the order is refused")
    void depositAboveTotal() {
        assertThatThrownBy(() -> pricing.amounts(1_000, "Deposit", 1_001, 0))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    @DisplayName("a deposit of the whole order is allowed, leaving nothing carried")
    void depositOfWholeOrder() {
        assertThat(pricing.amounts(1_000, "Deposit", 1_000, 0))
                .isEqualTo(new CheckoutPricing.Amounts(1_000, 1_000, 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lipa Mdogo Mdogo", "lipa mdogo mdogo", "  LIPA MDOGO  ", "Lipa mdogo-mdogo"})
    @DisplayName("Lipa Mdogo Mdogo follows the deposit rules, however it is spelled")
    void instalmentPlan(String tag) {
        assertThat(CheckoutPricing.isInstalmentPlan(tag)).isTrue();
        assertThat(pricing.amounts(10_000, tag, 2_000, 0))
                .isEqualTo(new CheckoutPricing.Amounts(10_000, 2_000, 8_000));
        assertThatThrownBy(() -> pricing.amounts(10_000, tag, 1_999, 0))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("first payment");
    }

    @Test
    @DisplayName("other tags are not mistaken for Lipa Mdogo Mdogo")
    void notInstalment() {
        assertThat(CheckoutPricing.isInstalmentPlan(null)).isFalse();
        assertThat(CheckoutPricing.isInstalmentPlan("Deposit")).isFalse();
        assertThat(CheckoutPricing.isInstalmentPlan("Mpesa")).isFalse();
    }

    // ---- the minimum itself ------------------------------------------------

    @ParameterizedTest
    @CsvSource({
            "100, 20",
            "101, 21",    // 20.2 rounds UP: never a fraction below 20%
            "35, 7",
            "45300, 9060",
            "1, 1",
    })
    @DisplayName("the minimum deposit is the percentage rounded up to the shilling")
    void minimumRoundsUp(int total, int minimum) {
        assertThat(pricing.minimumDeposit(total)).isEqualTo(minimum);
    }

    @Test
    @DisplayName("the minimum never overflows on the largest order the columns hold")
    void minimumAtLimit() {
        assertThat(new CheckoutPricing(100).minimumDeposit(Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -5, 101})
    @DisplayName("a nonsense deposit percentage stops the engine starting")
    void badSetting(int percent) {
        assertThatThrownBy(() -> new CheckoutPricing(percent))
                .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("the shared unit price ignores a negative discount and never goes below zero")
    void unitPriceRule() {
        // The cart, checkout and order tracking all use this, so they agree.
        assertThat(CheckoutPricing.unitPrice(25_000, -17_100)).isEqualTo(25_000);
        assertThat(CheckoutPricing.unitPrice(25_000, 5_000)).isEqualTo(20_000);
        assertThat(CheckoutPricing.unitPrice(1_000, 5_000)).isZero();
        assertThat(CheckoutPricing.unitPrice(1_000, 0)).isEqualTo(1_000);
    }
}
