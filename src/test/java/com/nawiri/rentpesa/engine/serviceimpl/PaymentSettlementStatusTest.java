package com.nawiri.rentpesa.engine.serviceimpl;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Guards how an order's starting status is derived from the payment method.
 *
 * This mapping decides whether an order is treated as owing money. Get it
 * wrong in the "pay on delivery" direction and the shop dispatches goods it
 * thinks are paid for. Get it wrong in the other direction and a paid customer
 * is chased for money. Neither shows up in a smoke test, because both produce
 * an order that looks perfectly normal.
 *
 * {@code initialStatus} is pure and static, so this needs no Spring context
 * and no database.
 */
class PaymentSettlementStatusTest {

    @Test
    @DisplayName("pay on delivery owes money on arrival, never prepaid")
    void payOnDelivery() {
        assertThat(PaymentSettlement.initialStatus("Pay on delivery"))
                .isEqualTo(PaymentSettlement.PAY_ON_DELIVERY);
    }

    @Test
    @DisplayName("M-Pesa waits for the full amount")
    void mpesaAwaitsFullPayment() {
        assertThat(PaymentSettlement.initialStatus("Mpesa"))
                .isEqualTo(PaymentSettlement.AWAITING_FULL_PAYMENT);
    }

    @Test
    @DisplayName("a deposit waits for the deposit, not the full amount")
    void depositAwaitsDeposit() {
        assertThat(PaymentSettlement.initialStatus("Deposit"))
                .isEqualTo(PaymentSettlement.AWAITING_DEPOSIT);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Lipa Mdogo Mdogo",
            "lipa mdogo mdogo",
            "LIPA MDOGO MDOGO",
            "  Lipa Mdogo Mdogo  ",
            "Lipa Mdogo Mdogo - 3 months"
    })
    @DisplayName("every spelling the storefront sends for the instalment plan maps to awaiting-deposit")
    void instalmentPlanHowEverItIsSpelled(String tag) {
        // The storefront has sent several forms of this string over time. A tag
        // that fails to match does not error - it quietly falls through to
        // AWAITING_FULL_PAYMENT, so a credit order starts life expecting the
        // whole amount by M-Pesa.
        assertThat(PaymentSettlement.initialStatus(tag))
                .isEqualTo(PaymentSettlement.AWAITING_DEPOSIT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"pay on delivery", "PAY ON DELIVERY", "  Pay On Delivery  "})
    @DisplayName("pay on delivery is matched regardless of case or padding")
    void payOnDeliveryIsCaseInsensitive(String tag) {
        assertThat(PaymentSettlement.initialStatus(tag))
                .isEqualTo(PaymentSettlement.PAY_ON_DELIVERY);
    }

    @Test
    @DisplayName("an unrecognised or absent tag defaults to owing the full amount, never to paid")
    void unknownTagsAreNeverTreatedAsPaid() {
        // The safe direction: an order the shop chases is recoverable, an order
        // dispatched as paid is not.
        for (String tag : new String[]{null, "", "   ", "cash", "card", "bitcoin", "free"}) {
            assertThat(PaymentSettlement.initialStatus(tag))
                    .as("tag %s", tag)
                    .isNotEqualTo(PaymentSettlement.PAYMENT_RECEIVED)
                    .isEqualTo(PaymentSettlement.AWAITING_FULL_PAYMENT);
        }
    }

    @Test
    @DisplayName("the status constants keep their values, because the database and the admin store them as numbers")
    void statusConstantsAreStable() {
        // These numbers are written into tbl_order.status and read by the admin
        // and the mobile app. Renumbering them silently reinterprets every row
        // already in the database.
        assertThat(PaymentSettlement.AWAITING_FULL_PAYMENT).isEqualTo(1);
        assertThat(PaymentSettlement.PAY_ON_DELIVERY).isEqualTo(2);
        assertThat(PaymentSettlement.AWAITING_DEPOSIT).isEqualTo(3);
        assertThat(PaymentSettlement.PAYMENT_RECEIVED).isEqualTo(4);
        assertThat(PaymentSettlement.PAYMENT_FAILED).isEqualTo(-1);
    }
}
