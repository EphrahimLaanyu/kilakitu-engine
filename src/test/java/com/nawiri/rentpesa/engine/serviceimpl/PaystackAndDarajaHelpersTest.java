package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaystackAndDarajaHelpersTest {

    @Test
    void normalizesKenyanMsisdnFormats() {
        assertEquals("254712345678", MpesaServiceImpl.normalizeKenyanMsisdn("0712345678"));
        assertEquals("254112345678", MpesaServiceImpl.normalizeKenyanMsisdn("0112345678"));
        assertEquals("254712345678", MpesaServiceImpl.normalizeKenyanMsisdn("+254 712 345 678"));
        assertEquals("254712345678", MpesaServiceImpl.normalizeKenyanMsisdn("712345678"));
        assertEquals("254712345678", MpesaServiceImpl.normalizeKenyanMsisdn("254712345678"));
        assertThrows(IllegalArgumentException.class, () -> MpesaServiceImpl.normalizeKenyanMsisdn("12345"));
    }

    @Test
    void computesDeterministicHmacSha512HexForPaystackWebhook() {
        byte[] payload = "{\"event\":\"charge.success\",\"data\":{\"reference\":\"KK-PS-1-ABCD1234\"}}"
                .getBytes(StandardCharsets.UTF_8);
        String sig1 = PaystackService.computeHmacSha512Hex(payload, "sk_test_example");
        String sig2 = PaystackService.computeHmacSha512Hex(payload, "sk_test_example");
        assertEquals(128, sig1.length());
        assertEquals(sig1, sig2);
        assertTrue(sig1.matches("[0-9a-f]{128}"));
    }

    @Test
    void checkoutPricingSupportsCardAndPaystackTags() {
        CheckoutPricing pricing = new CheckoutPricing(20);
        CheckoutPricing.Amounts card = pricing.amounts(10_000, "Card", 0, 300);
        assertEquals(10_300, card.total());
        assertEquals(10_300, card.paid());
        assertEquals(0, card.balance());

        CheckoutPricing.Amounts paystack = pricing.amounts(10_000, "Paystack", 0, 0);
        assertEquals(10_000, paystack.total());
        assertEquals(10_000, paystack.paid());
        assertEquals(0, paystack.balance());
    }
}
