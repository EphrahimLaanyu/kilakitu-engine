package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.paystack.PaystackDtos;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.serviceimpl.PaymentSettlement;
import com.nawiri.rentpesa.engine.serviceimpl.PaystackService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Dev/local-only helper for simulating Daraja STK callbacks and Paystack webhooks
 * offline when no ngrok / cloudflared HTTPS tunnel is active.
 *
 * This bean is ONLY registered when the Spring profile 'dev' or 'local' is active.
 */
@Slf4j
@RestController
@Profile({"dev", "local"})
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/dev/payments")
public class DevPaymentSimulationController {

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final PaymentSettlement paymentSettlement;
    private final PaystackService paystackService;
    private final TransactionTemplate transactionTemplate;

    /**
     * Simulates a verified Daraja STK Push callback for an existing pending payment
     * (identified by checkoutRequestId or orderId) without calling Safaricom's Query API.
     */
    @PostMapping("/daraja/simulate")
    public ResponseEntity<Map<String, Object>> simulateDaraja(
            @RequestParam(value = "checkoutRequestId", required = false) String checkoutRequestId,
            @RequestParam(value = "orderId", required = false) Integer orderId,
            @RequestParam(value = "success", defaultValue = "true") boolean success,
            @RequestParam(value = "receipt", required = false) String receipt) {
        if ((checkoutRequestId == null || checkoutRequestId.isBlank()) && orderId == null) {
            throw new BadRequestException("Provide either checkoutRequestId or orderId");
        }

        String resolvedReceipt = (receipt == null || receipt.isBlank())
                ? "DEVSTK" + UUID.randomUUID().toString().replace("-", "").substring(0, 6).toUpperCase(Locale.ROOT)
                : receipt.trim();
        String txnDate = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                .withZone(ZoneId.of("Africa/Nairobi"))
                .format(Instant.now());

        Map<String, Object> result = transactionTemplate.execute(tx -> {
            Payment payment = null;
            if (checkoutRequestId != null && !checkoutRequestId.isBlank()) {
                payment = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestId.trim());
            } else if (orderId != null) {
                Payment latest = paymentRepository.findTopByOrderfkOrderByIdDesc(orderId);
                if (latest != null && latest.getMpesaexpresscheckoutrequestid() != null) {
                    payment = paymentRepository.findByMpesaexpresscheckoutrequestid(latest.getMpesaexpresscheckoutrequestid());
                } else {
                    payment = latest;
                }
            }

            if (payment == null) {
                throw new EntityNotFoundException("No M-Pesa payment found for that checkoutRequestId or orderId");
            }
            if (PaystackService.PAYMENT_TAG.equalsIgnoreCase(payment.getPaymenttag())) {
                throw new BadRequestException("That payment is a Paystack payment; use /dev/payments/paystack/simulate instead");
            }

            paymentSettlement.applyVerifiedStkResult(
                    payment,
                    success,
                    success ? "The service request is processed successfully. (simulated)" : "Request cancelled by user (simulated)",
                    success ? resolvedReceipt : null,
                    success ? txnDate : null
            );

            Order updatedOrder = orderRepository.findById(payment.getOrderfk());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("simulated", true);
            body.put("orderId", payment.getOrderfk());
            body.put("orderStatus", updatedOrder == null ? 0 : updatedOrder.getStatus());
            body.put("paymentStatus", payment.getPaymentstatus());
            body.put("receipt", payment.getMpesaexpressreceiptnumber());
            body.put("checkoutRequestId", payment.getMpesaexpresscheckoutrequestid());
            return body;
        });

        log.warn("DEV SIMULATION: Daraja STK callback simulated -> {}", result);
        return ResponseEntity.ok(result);
    }

    /**
     * Simulates a Paystack charge.success / charge.failed webhook for an initialized
     * Paystack payment (identified by reference or orderId) without calling Paystack.
     */
    @PostMapping("/paystack/simulate")
    public ResponseEntity<PaystackDtos.VerifyResponse> simulatePaystack(
            @RequestParam(value = "reference", required = false) String reference,
            @RequestParam(value = "orderId", required = false) Integer orderId,
            @RequestParam(value = "success", defaultValue = "true") boolean success) {
        String resolvedRef = reference;
        if ((resolvedRef == null || resolvedRef.isBlank()) && orderId != null) {
            Payment latest = paymentRepository.findTopByOrderfkOrderByIdDesc(orderId);
            if (latest == null || !PaystackService.PAYMENT_TAG.equalsIgnoreCase(latest.getPaymenttag())) {
                throw new EntityNotFoundException("No Paystack payment found for order " + orderId);
            }
            resolvedRef = latest.getTransactionid();
        }
        if (resolvedRef == null || resolvedRef.isBlank()) {
            throw new BadRequestException("Provide either reference or orderId");
        }

        PaystackDtos.VerifyResponse response = paystackService.settleSimulated(resolvedRef, success);
        log.warn("DEV SIMULATION: Paystack payment {} simulated (success={})", resolvedRef, success);
        return ResponseEntity.ok(response);
    }
}
