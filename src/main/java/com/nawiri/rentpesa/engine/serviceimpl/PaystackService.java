package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.dto.paystack.PaystackDtos;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.entity.PaymentActivity;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.AuthenticationException;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.PaymentActivityRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Paystack card-only inline payment flow.
 *
 * Amounts are always calculated server-side from the stored Order row and sent
 * to Paystack with channels=["card"]. Settlement happens idempotently under a
 * pessimistic row lock on tbl_payment from either the HMAC-SHA512 verified
 * webhook or the server-side /verify endpoint.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaystackService {

    public static final String PAYMENT_TAG = "PAYSTACK";
    private static final String HMAC_SHA512 = "HmacSHA512";

    private final OrderRepository orderRepository;
    private final UserRepository userRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentActivityRepository paymentActivityRepository;
    private final PaymentSettlement paymentSettlement;
    private final TransactionTemplate transactionTemplate;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${paystack.secret-key:}")
    private String secretKey;

    @Value("${paystack.base-url:https://api.paystack.co}")
    private String baseUrl;

    @Value("${paystack.currency:KES}")
    private String currency;

    public PaystackDtos.InitializeResponse initialize(PaystackDtos.InitializeRequest request, User authenticatedUser) {
        requireConfigured();
        if (request == null || request.getOrderId() == null || request.getOrderId() <= 0) {
            throw new BadRequestException("A valid orderId is required");
        }

        Order order = orderRepository.findById(request.getOrderId().intValue());
        if (order == null) {
            throw new EntityNotFoundException("The order does not exist");
        }

        verifyOrderAccess(order, request.getPaybillRef(), authenticatedUser);

        if (order.getStatus() == PaymentSettlement.PAYMENT_FAILED || Boolean.TRUE.equals(order.getStockreleased())) {
            throw new BadRequestException("This order has expired or was cancelled. Please place a new order.");
        }

        int payableKes = computePayableKes(order);
        if (payableKes <= 0) {
            throw new BadRequestException("This order has already been paid");
        }

        String email = resolveCustomerEmail(order, request.getEmail());
        long amountSubunits = Math.multiplyExact((long) payableKes, 100L);
        String reference = generateReference(order.getId());
        String activeCurrency = effectiveCurrency();

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("orderId", order.getId());
        metadata.put("orderRef", order.getOrderid());
        metadata.put("userId", order.getUserfk());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("email", email);
        payload.put("amount", amountSubunits);
        payload.put("currency", activeCurrency);
        payload.put("reference", reference);
        payload.put("channels", List.of("card"));
        payload.put("metadata", metadata);

        HttpHeaders headers = authHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        JsonNode data;
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    normalizedBaseUrl() + "/transaction/initialize",
                    HttpMethod.POST,
                    new HttpEntity<>(payload, headers),
                    String.class
            );
            JsonNode root = objectMapper.readTree(response.getBody());
            if (!root.path("status").asBoolean(false) || root.path("data").isMissingNode()) {
                String msg = root.path("message").asText("Paystack could not initialize card payment");
                throw new BadRequestException(msg);
            }
            data = root.path("data");
        } catch (HttpStatusCodeException exception) {
            log.error("Paystack initialize failed for order {} with HTTP {}: {}",
                    order.getId(), exception.getStatusCode(), exception.getResponseBodyAsString());
            throw new BadRequestException("Could not start card payment with Paystack. Please try again.");
        } catch (BadRequestException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("Paystack initialize error for order {}", order.getId(), exception);
            throw new BadRequestException("Could not reach Paystack. Please try again.");
        }

        String accessCode = data.path("access_code").asText("");
        String confirmedRef = data.path("reference").asText(reference);
        String authorizationUrl = data.path("authorization_url").asText("");
        if (accessCode.isBlank()) {
            throw new BadRequestException("Paystack did not return an access code");
        }

        recordInitializedPayment(order, confirmedRef, payableKes);
        log.info("Initialized Paystack card payment {} for order {} (KES {})", confirmedRef, order.getOrderid(), payableKes);

        return PaystackDtos.InitializeResponse.builder()
                .accessCode(accessCode)
                .reference(confirmedRef)
                .amount(payableKes)
                .amountSubunits(amountSubunits)
                .currency(activeCurrency)
                .authorizationUrl(authorizationUrl)
                .orderId(order.getId())
                .orderRef(order.getOrderid())
                .build();
    }

    public void handleWebhook(byte[] rawBody, String signatureHeader) {
        requireConfigured();
        if (!isValidSignature(rawBody, signatureHeader)) {
            log.warn("Rejected Paystack webhook with missing or invalid x-paystack-signature");
            throw new AuthenticationException("Invalid Paystack webhook signature");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception exception) {
            throw new BadRequestException("Invalid Paystack webhook payload", exception);
        }

        String event = root.path("event").asText("");
        JsonNode data = root.path("data");
        String reference = data.path("reference").asText("");
        if (reference.isBlank()) {
            log.warn("Ignoring Paystack webhook event '{}' without reference", event);
            return;
        }

        if ("charge.success".equalsIgnoreCase(event)) {
            long paidSubunits = data.path("amount").asLong(0);
            String paidCurrency = data.path("currency").asText(effectiveCurrency());
            String channel = data.path("channel").asText("card");
            String gatewayResponse = data.path("gateway_response").asText("Successful");
            String paidAt = data.path("paid_at").asText("");
            settlePayment(reference, true, paidSubunits, paidCurrency, channel, gatewayResponse, paidAt);
        } else if ("charge.failed".equalsIgnoreCase(event)) {
            String gatewayResponse = data.path("gateway_response").asText("Card payment failed");
            settlePayment(reference, false, 0L, effectiveCurrency(), "card", gatewayResponse, "");
        } else {
            log.debug("Ignoring unhandled Paystack webhook event '{}' for reference {}", event, reference);
        }
    }

    public PaystackDtos.VerifyResponse verify(String reference) {
        requireConfigured();
        if (reference == null || reference.isBlank()) {
            throw new BadRequestException("A Paystack reference is required");
        }
        String trimmedRef = reference.trim();
        Payment existing = paymentRepository.findFirstByTransactionidOrderByIdDesc(trimmedRef);
        if (existing == null || !PAYMENT_TAG.equalsIgnoreCase(existing.getPaymenttag())) {
            throw new EntityNotFoundException("No Paystack payment found for that reference");
        }

        JsonNode data;
        try {
            ResponseEntity<String> response = restTemplate.exchange(
                    normalizedBaseUrl() + "/transaction/verify/" + trimmedRef,
                    HttpMethod.GET,
                    new HttpEntity<>(authHeaders()),
                    String.class
            );
            JsonNode root = objectMapper.readTree(response.getBody());
            if (!root.path("status").asBoolean(false) || root.path("data").isMissingNode()) {
                String msg = root.path("message").asText("Could not verify Paystack transaction");
                throw new BadRequestException(msg);
            }
            data = root.path("data");
        } catch (HttpStatusCodeException exception) {
            log.error("Paystack verify failed for {} with HTTP {}: {}",
                    trimmedRef, exception.getStatusCode(), exception.getResponseBodyAsString());
            throw new BadRequestException("Could not verify card payment with Paystack");
        } catch (BadRequestException exception) {
            throw exception;
        } catch (Exception exception) {
            log.error("Paystack verify error for {}", trimmedRef, exception);
            throw new BadRequestException("Could not reach Paystack to verify payment");
        }

        String paystackStatus = data.path("status").asText("pending").trim().toLowerCase(Locale.ROOT);
        long paidSubunits = data.path("amount").asLong(0);
        String paidCurrency = data.path("currency").asText(effectiveCurrency());
        String channel = data.path("channel").asText("card");
        String gatewayResponse = data.path("gateway_response").asText("");
        String paidAt = data.path("paid_at").asText("");

        boolean paid = false;
        if ("success".equals(paystackStatus)) {
            paid = settlePayment(trimmedRef, true, paidSubunits, paidCurrency, channel, gatewayResponse, paidAt);
        } else if ("failed".equals(paystackStatus) || "abandoned".equals(paystackStatus) || "reversed".equals(paystackStatus)) {
            settlePayment(trimmedRef, false, paidSubunits, paidCurrency, channel, gatewayResponse, paidAt);
        }

        Order order = orderRepository.findById(existing.getOrderfk());
        int orderStatus = order == null ? 0 : order.getStatus();
        String orderRef = order == null ? existing.getPaymentreceipt() : order.getOrderid();

        return PaystackDtos.VerifyResponse.builder()
                .reference(trimmedRef)
                .orderId(existing.getOrderfk())
                .orderRef(orderRef)
                .status(paystackStatus)
                .paid(paid || "success".equalsIgnoreCase(existing.getPaymentstatus()))
                .amount(existing.getAmount())
                .currency(paidCurrency)
                .channel(channel)
                .gatewayResponse(gatewayResponse)
                .orderStatus(orderStatus)
                .message(paid ? "Payment confirmed" : (gatewayResponse.isBlank() ? "Payment status: " + paystackStatus : gatewayResponse))
                .build();
    }

    /**
     * Used only by the dev/local simulation helper when testing offline without a tunnel.
     */
    public PaystackDtos.VerifyResponse settleSimulated(String reference, boolean success) {
        if (reference == null || reference.isBlank()) {
            throw new BadRequestException("A Paystack reference is required");
        }
        String trimmedRef = reference.trim();
        Payment existing = paymentRepository.findFirstByTransactionidOrderByIdDesc(trimmedRef);
        if (existing == null || !PAYMENT_TAG.equalsIgnoreCase(existing.getPaymenttag())) {
            throw new EntityNotFoundException("No Paystack payment found for that reference");
        }
        long subunits = Math.multiplyExact((long) existing.getAmount(), 100L);
        boolean settled = settlePayment(
                trimmedRef,
                success,
                success ? subunits : 0L,
                effectiveCurrency(),
                "card",
                success ? "Simulated local success" : "Simulated local failure",
                new Timestamp(System.currentTimeMillis()).toInstant().toString()
        );
        Order order = orderRepository.findById(existing.getOrderfk());
        return PaystackDtos.VerifyResponse.builder()
                .reference(trimmedRef)
                .orderId(existing.getOrderfk())
                .orderRef(order == null ? existing.getPaymentreceipt() : order.getOrderid())
                .status(success ? "success" : "failed")
                .paid(settled)
                .amount(existing.getAmount())
                .currency(effectiveCurrency())
                .channel("card")
                .gatewayResponse(success ? "Simulated local success" : "Simulated local failure")
                .orderStatus(order == null ? 0 : order.getStatus())
                .message(settled ? "Payment confirmed (simulated)" : "Payment marked failed (simulated)")
                .build();
    }

    /** Constant-time HMAC-SHA512 verification of Paystack's x-paystack-signature header. */
    public boolean isValidSignature(byte[] rawBody, String signatureHeader) {
        if (rawBody == null || signatureHeader == null || signatureHeader.isBlank()
                || secretKey == null || secretKey.isBlank()) {
            return false;
        }
        String computed = computeHmacSha512Hex(rawBody, secretKey.trim());
        byte[] expectedBytes = computed.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = signatureHeader.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }

    public static String computeHmacSha512Hex(byte[] payload, String key) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA512);
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), HMAC_SHA512));
            return HexFormat.of().formatHex(mac.doFinal(payload));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("HMAC-SHA512 is unavailable", exception);
        }
    }

    /**
     * Idempotently applies a verified Paystack outcome under a row lock on tbl_payment.
     * Safe against simultaneous webhook + frontend /verify calls and webhook retries.
     */
    boolean settlePayment(String reference, boolean success, long paidAmountSubunits,
                          String paidCurrency, String channel, String gatewayResponse, String paidAt) {
        Boolean result = transactionTemplate.execute(tx -> {
            Payment payment = paymentRepository.findByTransactionidForUpdate(reference);
            if (payment == null || !PAYMENT_TAG.equalsIgnoreCase(payment.getPaymenttag())) {
                log.warn("Paystack settlement ignored: no payment row found for reference {}", reference);
                return false;
            }
            if ("success".equalsIgnoreCase(payment.getPaymentstatus())) {
                log.info("Paystack payment {} already settled; ignoring duplicate notification", reference);
                return true;
            }

            if (!success) {
                payment.setPaymentstatus("failed");
                payment.setStatus(gatewayResponse == null || gatewayResponse.isBlank()
                        ? "Card payment failed" : gatewayResponse);
                paymentRepository.save(payment);
                PaymentActivity activity = paymentActivityRepository.findTopByOrderfkOrderByIdDesc(payment.getOrderfk());
                if (activity != null) {
                    activity.setStatus(-1);
                    paymentActivityRepository.save(activity);
                }
                return false;
            }

            long expectedSubunits = Math.multiplyExact((long) payment.getAmount(), 100L);
            if (paidAmountSubunits < expectedSubunits) {
                log.error("Paystack payment {} amount mismatch: expected >= {} subunits, got {}",
                        reference, expectedSubunits, paidAmountSubunits);
                throw new BadRequestException("Paystack paid amount does not match the order amount");
            }
            if (paidCurrency != null && !paidCurrency.isBlank()
                    && !effectiveCurrency().equalsIgnoreCase(paidCurrency.trim())) {
                log.error("Paystack payment {} currency mismatch: expected {}, got {}",
                        reference, effectiveCurrency(), paidCurrency);
                throw new BadRequestException("Paystack payment currency does not match " + effectiveCurrency());
            }

            payment.setPaymentstatus("success");
            payment.setStatus("paid");
            payment.setMpesaexpressreceiptnumber(reference);
            payment.setMpesaexpresstransactiondate(paidAt);
            payment.setMpesaexpressamount(String.valueOf(payment.getAmount()));
            payment.setMpesaexpressresponsedescription("PAYSTACK:" + (channel == null ? "card" : channel));
            paymentRepository.save(payment);

            PaymentActivity activity = paymentActivityRepository.findTopByOrderfkOrderByIdDesc(payment.getOrderfk());
            if (activity != null) {
                activity.setStatus(1);
                paymentActivityRepository.save(activity);
            }

            Order order = orderRepository.findById(payment.getOrderfk());
            if (order == null) {
                log.error("Verified Paystack payment {} points at missing order {}", reference, payment.getOrderfk());
                return false;
            }
            paymentSettlement.creditOrder(order, payment.getAmount(), "Paystack " + reference, true);
            return true;
        });
        return Boolean.TRUE.equals(result);
    }

    private void recordInitializedPayment(Order order, String reference, int payableKes) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        Payment payment = new Payment();
        payment.setUserfk(order.getUserfk());
        payment.setOrderfk(order.getId());
        payment.setAmount(payableKes);
        payment.setTransactionid(reference);
        payment.setPaymenttag(PAYMENT_TAG);
        payment.setPaymentreceipt(order.getOrderid());
        // Deliberately leave mpesaexpresscheckoutrequestid null so M-Pesa PaymentReconciler skips Paystack rows.
        payment.setMpesaexpresscheckoutrequestid(null);
        payment.setMpesaexpressreceiptnumber("nil");
        payment.setMpesaexpressamount(String.valueOf(payableKes));
        payment.setPaymentstatus("pending");
        payment.setStatus("paystack initialized");
        payment.setPlatform(PAYMENT_TAG);
        payment.setCreatedat(now);
        payment.setCheckattempts(0);
        paymentRepository.save(payment);

        PaymentActivity activity = PaymentActivity.builder()
                .userfk(order.getUserfk())
                .orderfk(order.getId())
                .amount(payableKes)
                .title("Card Payment")
                .status(0)
                .description("Paystack card payment initialized for KES " + payableKes)
                .platform(PAYMENT_TAG)
                .build();
        paymentActivityRepository.save(activity);
    }

    private void verifyOrderAccess(Order order, String paybillRef, User authenticatedUser) {
        if (authenticatedUser != null) {
            boolean isStaff = authenticatedUser.getRole() == Role.ADMIN || authenticatedUser.getRole() == Role.MANAGER;
            if (isStaff || order.getUserfk() == authenticatedUser.getId()) {
                return;
            }
            throw new AccessDeniedException("You can only pay for your own orders");
        }
        // Unauthenticated guest checkout must prove ownership with the order's paybillRef.
        if (paybillRef == null || paybillRef.isBlank()
                || "Nil".equalsIgnoreCase(paybillRef)
                || !Objects.equals(order.getPaybillref(), paybillRef.trim())) {
            throw new BadRequestException("Sign in or provide a valid paybillRef to pay for this order");
        }
    }

    private int computePayableKes(Order order) {
        int received = order.getAmountreceived() == null ? 0 : order.getAmountreceived();
        int remaining = Math.max(order.getTotalcost() - received, 0);
        if (order.getStatus() == PaymentSettlement.PAYMENT_RECEIVED && remaining == 0) {
            return 0;
        }
        if (order.getStatus() == PaymentSettlement.AWAITING_DEPOSIT && order.getAmountpaid() > 0) {
            return Math.min(order.getAmountpaid(), remaining);
        }
        return remaining;
    }

    private String resolveCustomerEmail(Order order, String requestedEmail) {
        if (requestedEmail != null && requestedEmail.trim().contains("@")) {
            return requestedEmail.trim().toLowerCase(Locale.ROOT);
        }
        User owner = userRepository.findById(order.getUserfk()).orElse(null);
        if (owner != null && owner.getEmail() != null && owner.getEmail().trim().contains("@")) {
            return owner.getEmail().trim().toLowerCase(Locale.ROOT);
        }
        throw new BadRequestException("A valid email address is required for Paystack card payment");
    }

    private String generateReference(int orderId) {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
        return "KK-PS-" + orderId + "-" + suffix;
    }

    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.setBearerAuth(secretKey.trim());
        return headers;
    }

    private String normalizedBaseUrl() {
        String url = baseUrl == null || baseUrl.isBlank() ? "https://api.paystack.co" : baseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String effectiveCurrency() {
        return (currency == null || currency.isBlank()) ? "KES" : currency.trim().toUpperCase(Locale.ROOT);
    }

    private void requireConfigured() {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("PAYSTACK_SECRET_KEY is not configured");
        }
    }
}
