package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.paystack.PaystackDtos;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.PaystackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/payment/paystack")
public class PaystackController {

    private final PaystackService paystackService;

    /**
     * Initializes a card-only Paystack transaction for an existing DB order.
     * Amount is always computed server-side from the order.
     */
    @PostMapping("/initialize")
    public ResponseEntity<PaystackDtos.InitializeResponse> initialize(
            @RequestBody PaystackDtos.InitializeRequest request,
            Authentication authentication) {
        User user = (authentication != null && authentication.getPrincipal() instanceof User u) ? u : null;
        return ResponseEntity.ok(paystackService.initialize(request, user));
    }

    /**
     * Paystack webhook receiver. Verifies HMAC-SHA512 x-paystack-signature on the
     * exact raw request bytes and settles paid orders idempotently.
     */
    @PostMapping("/webhook")
    public ResponseEntity<Map<String, String>> webhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = "x-paystack-signature", required = false) String signature) {
        paystackService.handleWebhook(rawBody, signature);
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /**
     * Server-side Paystack transaction verification fallback called after the
     * frontend Paystack inline popup completes.
     */
    @GetMapping("/verify")
    public ResponseEntity<PaystackDtos.VerifyResponse> verify(@RequestParam("reference") String reference) {
        return ResponseEntity.ok(paystackService.verify(reference));
    }
}
