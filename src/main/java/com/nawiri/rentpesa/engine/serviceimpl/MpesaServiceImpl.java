package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.mpesa.*;
import com.nawiri.rentpesa.engine.entity.*;
import com.nawiri.rentpesa.engine.repository.*;
import com.nawiri.rentpesa.engine.service.IMpesaService;
import com.nawiri.rentpesa.engine.utils.Common;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.utils.Base64;
import org.apache.hc.core5.util.Timeout;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/**
 * @author joeabala
 *
 * Mpesa Service Implimentation
 */

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class MpesaServiceImpl implements IMpesaService {

    @Value("${mpesa.daraja.env:sandbox}")
    private String MPESA_DARAJA_ENV;

    @Value("${mpesa.paybill.shortcode}")
    private String MPESA_PAYBILL_SHORTCODE;

    @Value("${mpesa.express.passkey}")
    private String MPESA_EXPRESS_PASSKEY;

    @Value("${mpesa.express.consumer.key}")
    private String MPESA_EXPRESS_CONSUMER_KEY;

    @Value("${mpesa.express.consumer.secret}")
    private String MPESA_EXPRESS_CONSUMER_SECRET;

    @Value("${mpesa.express.transaction.type}")
    private String MPESA_EXPRESS_TRANSACTION_TYPE;

    @Value("${mpesa.express.callback.uri}")
    private String MPESA_EXPRESS_CALLBACK_URI;

    @Value("${mpesa.express.account.reference}")
    private String MPESA_EXPRESS_ACCOUNT_REFERENCE;

    @Value("${mpesa.express.transaction.desc}")
    private String MPESA_EXPRESS_TRANSACTION_DESC;

    @Value("${mpesa.express.uri}")
    private String MPESA_EXPRESS_URI;

    @Value("${mpesa.token.uri}")
    private String MPESA_TOKEN_URI;

    @Value("${mpesa.express.query.uri}")
    private String MPESA_QUERY_URI;

    @Value("${mpesa.c2b.register.uri}")
    private String MPESA_C2B_REGISTER_URI;

    @Value("${mpesa.c2b.confirmation.uri}")
    private String MPESA_C2B_CONFIRMATION_URI;

    @Value("${mpesa.c2b.validation.uri}")
    private String MPESA_C2B_VALIDATION_URI;

    @Value("${alerts.low-stock-phone:}")
    private String lowStockAlertPhone;

    /**
     * Safaricom issues an access token that lives for an hour and rate limits
     * how often you may ask for a new one. Fetching one per request wasted a
     * round trip on every checkout and risked being throttled at busy times.
     */
    private final AtomicReference<CachedToken> cachedAccessToken = new AtomicReference<>();

    /** Refresh this long before the token actually expires. */
    private static final long TOKEN_REFRESH_MARGIN_MS = 60_000L;

    private record CachedToken(String value, long expiresAtMillis) {
        boolean isUsable() {
            return value != null
                    && !value.isBlank()
                    && System.currentTimeMillis() < expiresAtMillis - TOKEN_REFRESH_MARGIN_MS;
        }
    }

    private ObjectMapper objectMapper = new ObjectMapper();
    //private final PushNotificationService pushNotificationService;
    private final PaymentActivityRepository paymentActivityRepository;

    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final PaymentRepository paymentRepository;
    private final PaybillRepository paybillRepository;
    private final OrderRepository orderRepository;
    private final PaymentSettlement paymentSettlement;
    private final TransactionTemplate transactionTemplate;

    /** A push whose outcome we never learned: "maybe sent". */
    static final String UNCONFIRMED_PUSH = "unconfirmed";

    /**
     * How long a callback for an unconfirmed push is still expected. An STK
     * prompt times out on the phone in about a minute and Safaricom calls back
     * within minutes, so half an hour is generous - and it is also how long the
     * order keeps its stock reserved while we wait.
     */
    static final long UNCONFIRMED_PUSH_WINDOW_MS = 30 * 60 * 1000L;

    /** Unmatched payments already reported, so a resent callback does not text staff again. */
    private final java.util.Set<String> reportedUnmatched =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

    @Override
    // No transaction around the push. The class is @Transactional, which held a
    // database connection for the whole call to Safaricom - up to ~50 seconds
    // for the token and the push. Ten slow pushes emptied the 10-connection
    // pool and every other request on the site waited behind them. Each save
    // below runs in its own short repository transaction instead.
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void express(ExpressRequest express) {
        int customerId = express.getUserid();
        int listingId = express.getOrderid();

        // A double-clicked checkout must not send two prompts for one order.
        Payment inFlight = paymentRepository.findTopByOrderfkOrderByIdDesc(listingId);
        if (inFlight != null && "pending".equalsIgnoreCase(String.valueOf(inFlight.getPaymentstatus()))) {
            log.info("An M-Pesa prompt is already pending for order {}; not sending another", listingId);
            return;
        }
        // A push that may have reached the phone a few minutes ago: a second
        // prompt now is how customers end up paying twice.
        if (inFlight != null && UNCONFIRMED_PUSH.equalsIgnoreCase(String.valueOf(inFlight.getPaymentstatus()))
                && inFlight.getCreatedat() != null
                && System.currentTimeMillis() - inFlight.getCreatedat().getTime() < 5 * 60_000L) {
            log.info("An unconfirmed M-Pesa prompt for order {} is under 5 minutes old; not sending another", listingId);
            return;
        }

        String customerMsisdn;
        try {
            customerMsisdn = normalizeKenyanMsisdn(express.getUserphone());
        } catch (IllegalArgumentException invalidPhone) {
            log.warn("Invalid M-Pesa phone number for order {}: {}", listingId, invalidPhone.getMessage());
            recordFailedPush(express, "Enter a valid Kenyan M-Pesa phone number (e.g. 07XXXXXXXX or 2547XXXXXXXX).");
            return;
        }
        int amount = express.getAmount();
        String txnId = express.getTxnId();

        // The account reference is what appears against the payment in the
        // Safaricom statement. A constant made every payment look identical and
        // impossible to reconcile back to an order by hand.
        String accountReference = txnId == null || txnId.isBlank()
                ? MPESA_EXPRESS_ACCOUNT_REFERENCE
                : txnId.trim();

        String token;
        try {
            token = getAccessTokenExpress();
        } catch (Exception exception) {
            log.error("Could not obtain an M-Pesa access token for order {}", listingId, exception);
            recordFailedPush(express, "We could not reach M-Pesa. Please try again.");
            return;
        }
        String timestamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                .withZone(ZoneId.of("Africa/Nairobi"))
                .format(Instant.now());
        String stkPassword = java.util.Base64.getEncoder().encodeToString(
                (MPESA_PAYBILL_SHORTCODE + MPESA_EXPRESS_PASSKEY + timestamp)
                        .getBytes(StandardCharsets.UTF_8)
        );
        HttpHeaders headers = new HttpHeaders();
        String transactionDesc = (MPESA_EXPRESS_TRANSACTION_DESC == null || MPESA_EXPRESS_TRANSACTION_DESC.isBlank())
                ? "KilaKitu purchase"
                : MPESA_EXPRESS_TRANSACTION_DESC.trim();
        String request = formatRequestExpress(MPESA_PAYBILL_SHORTCODE,
                stkPassword,
                timestamp,
                MPESA_EXPRESS_TRANSACTION_TYPE,
                String.valueOf(amount), customerMsisdn,
                MPESA_PAYBILL_SHORTCODE, customerMsisdn,
                MPESA_EXPRESS_CALLBACK_URI,
                accountReference,
                transactionDesc);

        log.info("Submitting M-Pesa STK push (env={}) for order {}", MPESA_DARAJA_ENV, listingId);

        int custId = express.getUserid();
        int listId = express.getOrderid();

        PaymentActivity activity = PaymentActivity.builder()
                .userfk(custId)
                .orderfk(listId)
                .amount(express.getAmount())
                .title("Payment")
                .status(0)
                .description("You are conducting a payment of Ksh " + amount)
                .platform(express.getPlatform()).build();
        paymentActivityRepository.save(activity);

        HttpComponentsClientHttpRequestFactory requestFactory = createSecureRequestFactory();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.add("Authorization", "Bearer " + token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
        RestTemplate restTemplate = new RestTemplate(requestFactory);

        try {
            ResponseEntity<String> responseEntity = restTemplate.exchange(resolveExpressUri(), HttpMethod.POST, requestEntity, String.class);
            ExpressQuery expressQuery = objectMapper.readValue(responseEntity.getBody(), ExpressQuery.class);

            Payment payment = new Payment();
            payment.setUserfk(customerId);
            payment.setOrderfk(listingId);
            payment.setAmount(amount);
            payment.setPaymenttag(express.getPaymenttag());
            payment.setPaymentreceipt(express.getPaymentreceipt());
            payment.setTransactionid(txnId);
//            payment.setTransactionid(System.currentTimeMillis() + Common.randomAlphabetic(2));
            payment.setMpesaexpressmerchantrequestid(expressQuery.getMerchantRequestID());
            payment.setMpesaexpresscheckoutrequestid(expressQuery.getCheckoutRequestID());
            payment.setMpesaexpressresponsecode(expressQuery.getResponseCode());
            payment.setMpesaexpressresponsedescription(expressQuery.getResponseDescription());
            payment.setProcessingdate(new Timestamp(System.currentTimeMillis()));
            payment.setMpesaexpressreceiptnumber("nil");
            payment.setMpesaexpressamount(String.valueOf(amount));
            payment.setPaymentstatus("pending");
            payment.setStatus("stk pushed");
            payment.setPayerphone(customerMsisdn);
            payment.setCreatedat(new Timestamp(System.currentTimeMillis()));
            payment.setCheckattempts(0);
            payment.setPlatform(express.getPlatform());
            payment.setCustomerfirebasetoken("customerFirebaseToken");
            payment.setHostfirebasetoken("hostFirebaseToken");

            // Safaricom accepted the request only when ResponseCode is "0".
            // Anything else means no prompt reached the phone, and the customer
            // should be told now rather than after a two minute wait.
            String responseCode = String.valueOf(expressQuery.getResponseCode());
            if (!"0".equals(responseCode)) {
                log.warn("M-Pesa refused the STK push for order {} with code {}: {}",
                        listingId, responseCode, expressQuery.getResponseDescription());
                payment.setPaymentstatus("failed");
                payment.setStatus(describePushFailure(expressQuery.getResponseDescription()));
            }

            paymentRepository.save(payment);

        } catch (HttpStatusCodeException exception) {
            // Safaricom answered with an error: no prompt was sent.
            log.error("M-Pesa refused the STK push for order {} with HTTP {}", listingId,
                    exception.getStatusCode(), exception);
            recordFailedPush(express, "We could not start the payment. Please try again.");
        } catch (ResourceAccessException exception) {
            if (neverReachedSafaricom(exception)) {
                log.error("Could not connect to M-Pesa for order {}", listingId, exception);
                recordFailedPush(express, "We could not reach M-Pesa. Please try again.");
            } else {
                // Sent, but the reply never came back in time. Safaricom may well
                // have prompted the phone, and the customer may pay.
                log.error("M-Pesa STK push for order {} timed out after sending; outcome unknown", listingId, exception);
                recordUnconfirmedPush(express);
            }
        } catch (Exception exception) {
            // Typically an unreadable reply. The request did reach Safaricom.
            log.error("M-Pesa STK push for order {} returned an unreadable reply; outcome unknown", listingId, exception);
            recordUnconfirmedPush(express);
        }
    }

    /** True only for failures that happen before the request is sent. */
    private static boolean neverReachedSafaricom(Throwable exception) {
        for (Throwable t = exception; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException
                    || t instanceof java.net.UnknownHostException
                    || t instanceof org.apache.hc.client5.http.ConnectTimeoutException
                    || t instanceof org.apache.hc.client5.http.HttpHostConnectException
                    || t instanceof javax.net.ssl.SSLHandshakeException) {
                return true;
            }
        }
        return false;
    }

    /**
     * The push may have reached the customer's phone. Recording it as failed
     * used to tell them "we could not start the payment" and let the order
     * expire, while Safaricom went on to take their money; the callback then
     * matched nothing and was dropped. Now the order keeps its stock, the
     * storefront keeps waiting, and a callback for this amount is matched to it.
     */
    private void recordUnconfirmedPush(ExpressRequest express) {
        try {
            Payment payment = new Payment();
            payment.setUserfk(express.getUserid());
            payment.setOrderfk(express.getOrderid());
            payment.setAmount(express.getAmount());
            payment.setPaymenttag(express.getPaymenttag());
            payment.setPaymentreceipt(express.getPaymentreceipt());
            payment.setTransactionid(express.getTxnId());
            payment.setProcessingdate(new Timestamp(System.currentTimeMillis()));
            payment.setCreatedat(new Timestamp(System.currentTimeMillis()));
            payment.setMpesaexpressreceiptnumber("nil");
            payment.setMpesaexpressamount(String.valueOf(express.getAmount()));
            payment.setPaymentstatus(UNCONFIRMED_PUSH);
            payment.setPayerphone(express.getUserphone());
            payment.setStatus("M-Pesa did not answer in time. If a prompt reached your phone and you paid, "
                    + "we will match it to this order - please do not pay again.");
            payment.setCheckattempts(0);
            payment.setPlatform(express.getPlatform());
            paymentRepository.save(payment);
        } catch (Exception exception) {
            log.error("Could not record the unconfirmed M-Pesa push for order {}", express.getOrderid(), exception);
        }
    }

    /**
     * Writes a failed payment row so the order's payment-status endpoint can
     * report the failure straight away.
     *
     * Before this, a push that never left the building left no payment row at
     * all, so the storefront saw "pending" and made the customer wait out the
     * full polling window for a prompt that was never coming.
     */
    private void recordFailedPush(ExpressRequest express, String customerMessage) {
        try {
            Payment payment = new Payment();
            payment.setUserfk(express.getUserid());
            payment.setOrderfk(express.getOrderid());
            payment.setAmount(express.getAmount());
            payment.setPaymenttag(express.getPaymenttag());
            payment.setPaymentreceipt(express.getPaymentreceipt());
            payment.setTransactionid(express.getTxnId());
            payment.setProcessingdate(new Timestamp(System.currentTimeMillis()));
            payment.setMpesaexpressreceiptnumber("nil");
            payment.setMpesaexpressamount(String.valueOf(express.getAmount()));
            payment.setPaymentstatus("failed");
            payment.setStatus(customerMessage);
            payment.setPlatform(express.getPlatform());
            paymentRepository.save(payment);
        } catch (Exception exception) {
            log.error("Could not record the failed M-Pesa push for order {}", express.getOrderid(), exception);
        }
    }

    /** Turns a Safaricom rejection into something a customer can act on. */
    private String describePushFailure(String responseDescription) {
        String description = responseDescription == null ? "" : responseDescription.toLowerCase();
        if (description.contains("invalid") && description.contains("number")) {
            return "That phone number was not accepted by M-Pesa. Check it and try again.";
        }
        if (description.contains("subscriber") || description.contains("not registered")) {
            return "That number is not registered for M-Pesa. Try another number.";
        }
        return "M-Pesa could not start this payment. Please try again.";
    }

    @Override
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void expressCallback(ExpressCallback expressCallback) {
        StkCallBack stkCallBack = expressCallback.getBody().get("stkCallback");
        String checkoutRequestID = stkCallBack.getCheckoutRequestID();
        String merchantRequestID = stkCallBack.getMerchantRequestID();
        String claimedResultCode = stkCallBack.getResultCode();
        String amount = "";
        String mpesaReceiptNumber = "";
        String transactionDate = "";
        String phoneNumber = "";

        if ("0".equals(claimedResultCode)) {
            ObjectMapper mapper = new ObjectMapper();
            mapper.configure(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES, true);
            try {
                String json = mapper.writeValueAsString(stkCallBack.getCallbackMetadata().get("Item"));
                List<Item> items = Arrays.asList(
                        mapper.readValue(json, Item[].class)
                );
                Map<String, String> metadata = items.stream()
                        .filter(item -> item.getName() != null)
                        .collect(java.util.stream.Collectors.toMap(
                                Item::getName,
                                item -> item.getValue() == null ? "" : item.getValue(),
                                (first, ignored) -> first
                        ));
                amount = metadata.getOrDefault("Amount", "");
                mpesaReceiptNumber = metadata.getOrDefault("MpesaReceiptNumber", "");
                transactionDate = metadata.getOrDefault("TransactionDate", "");
                phoneNumber = metadata.getOrDefault("PhoneNumber", "");
            } catch (JsonProcessingException exception) {
                log.error("Could not parse M-Pesa callback metadata for {}", checkoutRequestID, exception);
            }
        }

        log.info("Received M-Pesa callback {} claiming result code {}; this endpoint is public so the claim " +
                "is not trusted until independently verified", checkoutRequestID, claimedResultCode);
        if (checkoutRequestID == null || checkoutRequestID.isBlank()) {
            return;
        }

        // Cheap, lock-free check first. Only a payment still waiting for an
        // answer is worth a Safaricom query; repeats and forgeries for settled
        // payments stop here. The query itself runs with no row lock and no
        // database connection held, so a burst of forged callbacks can no
        // longer tie up the connection pool for 20 seconds each.
        Payment peek = paymentRepository.findFirstByMpesaexpresscheckoutrequestidOrderByIdDesc(checkoutRequestID);
        if (peek == null && merchantRequestID != null && !merchantRequestID.isBlank()) {
            peek = paymentRepository.findByMpesaexpressmerchantrequestid(merchantRequestID);
        }
        if (peek != null && !"pending".equalsIgnoreCase(String.valueOf(peek.getPaymentstatus()))) {
            log.info("Payment for checkout request {} is already {}; ignoring callback",
                    checkoutRequestID, peek.getPaymentstatus());
            return;
        }
        int callbackAmount = parseAmount(amount);
        if (peek == null) {
            // A checkout request we have no row for. Only worth a Safaricom
            // query if it claims success and there is a push it could belong
            // to; otherwise every made-up id in a forged callback would cost a
            // query from the quota real payments depend on.
            if (!"0".equals(claimedResultCode) || reportedUnmatched.contains(checkoutRequestID)
                    || unconfirmedCandidates(callbackAmount).isEmpty()) {
                log.warn("Callback for unknown checkout request {} ignored (no unconfirmed push of KES {} to match)",
                        checkoutRequestID, callbackAmount);
                return;
            }
        }

        // SECURITY: /api/kilakitu/v1/mps/expresscallback is unauthenticated (it must be, so Safaricom
        // can reach it) and checkoutRequestID is exposed to clients via /order/paymentstatus, so anyone
        // can POST a forged payload here claiming success or failure. Never trust the callback body for
        // the actual outcome - independently ask Safaricom's STK Push Query API what really happened to
        // this specific checkout request, and act only on that verified answer.
        Optional<StkQueryResult> verified = verifyCheckout(checkoutRequestID);
        if (verified.isEmpty()) {
            log.error("Could not independently verify M-Pesa checkout request {} with Safaricom; " +
                    "leaving payment pending rather than trusting the callback body", checkoutRequestID);
            return;
        }

        boolean successful = "0".equals(verified.get().resultCode());
        String receipt = mpesaReceiptNumber;
        String paidAt = transactionDate;
        String payerPhone = phoneNumber;

        transactionTemplate.executeWithoutResult(tx -> {
            Payment payment = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestID);
            if (payment == null && merchantRequestID != null && !merchantRequestID.isBlank()) {
                payment = paymentRepository.findByMpesaexpressmerchantrequestidForUpdate(merchantRequestID);
            }
            if (payment == null) {
                if (!successful) {
                    log.info("Unknown checkout request {} did not succeed; nothing to do", checkoutRequestID);
                    return;
                }
                payment = adoptUnconfirmedPush(checkoutRequestID, callbackAmount, receipt, payerPhone);
                if (payment == null) {
                    return;
                }
            }
            if (!"pending".equalsIgnoreCase(String.valueOf(payment.getPaymentstatus()))) {
                return; // the reconciler or another callback settled it meanwhile
            }
            // Money, status, balance and stock are settled in one place, shared with
            // the reconciler that catches payments whose callback never arrived.
            paymentSettlement.applyVerifiedStkResult(payment, successful, verified.get().resultDesc(), receipt, paidAt);
        });
    }

    /**
     * Safaricom confirmed a successful payment for a checkout request we have
     * no record of. That happens when our STK request timed out after it was
     * sent. Attach it to the one unconfirmed push of that amount; if there is
     * not exactly one, keep the evidence and tell staff instead of dropping it.
     */
    private List<Payment> unconfirmedCandidates(int amount) {
        return amount <= 0 ? List.of()
                : paymentRepository.findTop10ByPaymentstatusAndMpesaexpresscheckoutrequestidIsNullAndAmountAndCreatedatAfterOrderByIdDesc(
                        UNCONFIRMED_PUSH, amount,
                        new Timestamp(System.currentTimeMillis() - UNCONFIRMED_PUSH_WINDOW_MS));
    }

    private Payment adoptUnconfirmedPush(String checkoutRequestId, int amount, String receipt, String payerPhone) {
        List<Payment> candidates = unconfirmedCandidates(amount);
        // In a flash sale many orders are for the same amount, so the amount alone
        // matched several pushes and a real payment was left unmatched while its
        // order expired. The phone the money came from tells them apart. Still
        // only an exact single match is accepted; anything else goes to staff.
        if (candidates.stream().map(Payment::getOrderfk).distinct().count() > 1) {
            String paidFrom = digits(payerPhone);
            if (!paidFrom.isEmpty()) {
                List<Payment> samePhone = candidates.stream()
                        .filter(p -> paidFrom.equals(digits(p.getPayerphone())))
                        .toList();
                if (samePhone.stream().map(Payment::getOrderfk).distinct().count() == 1) {
                    candidates = samePhone;
                }
            }
        }
        // Several unconfirmed pushes for the SAME order (a retry that also timed
        // out) are one order, not an ambiguity: take the newest.
        long orders = candidates.stream().map(Payment::getOrderfk).distinct().count();
        if (orders == 1) {
            Payment chosen = candidates.get(0);
            if (paymentRepository.claimUnconfirmedPush(chosen.getId(), checkoutRequestId) == 1) {
                log.warn("Matched verified M-Pesa payment {} (KES {}) to unconfirmed push for order {}",
                        checkoutRequestId, amount, chosen.getOrderfk());
            }
            // Whether this call or a concurrent copy of the callback attached it,
            // the row is now found by its checkout id (locked); the caller then
            // sees whether it is still pending.
            return paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestId);
        }
        Payment already = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestId);
        if (already != null) {
            return already;
        }
        if (!reportedUnmatched.add(checkoutRequestId)) {
            return null;
        }
        if (reportedUnmatched.size() > 10_000) {
            reportedUnmatched.clear();
            reportedUnmatched.add(checkoutRequestId);
        }
        log.error("UNMATCHED M-Pesa payment: checkout request {}, receipt {}, KES {}, {} candidate orders",
                checkoutRequestId, receipt, amount, orders);
        paymentSettlement.alertStaff("KilaKitu: M-Pesa payment " + (receipt == null || receipt.isBlank() ? checkoutRequestId : receipt)
                + " of KES " + amount + " matched no order. Check the M-Pesa portal and match it by hand.");
        return null;
    }

    /** Phone numbers compared as digits only, in 2547XXXXXXXX form. */
    private static String digits(String phone) {
        String d = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        if (d.matches("0[17]\\d{8}")) {
            return "254" + d.substring(1);
        }
        return d;
    }

    private static int parseAmount(String amount) {
        try {
            return (int) Math.round(Double.parseDouble(String.valueOf(amount).trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Asks Safaricom's STK Query API what really happened to a checkout
     * request. Used by the callback and by PaymentReconciler.
     */
    // Called through the proxy by PaymentReconciler: like express(), it must not
    // hold a connection while it waits on Safaricom.
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public Optional<StkQueryResult> verifyCheckout(String checkoutRequestId) {
        return queryTransactionStatus(checkoutRequestId);
    }

    /**
     * Independently confirms a checkout request's true outcome via Safaricom's STK Push Query API,
     * rather than trusting the (unauthenticated, publicly reachable) callback payload. Returns
     * empty when the query itself could not be completed - e.g. Safaricom is still processing the
     * transaction, or the request to Safaricom failed - in which case callers should leave the
     * payment's status untouched instead of guessing.
     */
    private Optional<StkQueryResult> queryTransactionStatus(String checkoutRequestId) {
        try {
            String token = getAccessTokenExpress();
            String timestamp = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                    .withZone(ZoneId.of("Africa/Nairobi"))
                    .format(Instant.now());
            String password = java.util.Base64.getEncoder().encodeToString(
                    (MPESA_PAYBILL_SHORTCODE + MPESA_EXPRESS_PASSKEY + timestamp)
                            .getBytes(StandardCharsets.UTF_8)
            );
            String request = formatRequestQuery(MPESA_PAYBILL_SHORTCODE, password, timestamp, checkoutRequestId);

            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
            headers.add("Authorization", "Bearer " + token);
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
            RestTemplate restTemplate = new RestTemplate(createSecureRequestFactory());

            ResponseEntity<String> responseEntity = restTemplate.exchange(
                    resolveQueryUri(), HttpMethod.POST, requestEntity, String.class);
            JSONObject body = new JSONObject(responseEntity.getBody());
            if (!body.has("ResultCode")) {
                log.warn("M-Pesa query for checkout request {} returned no ResultCode: {}",
                        checkoutRequestId, responseEntity.getBody());
                return Optional.empty();
            }
            String resultCode = String.valueOf(body.get("ResultCode"));
            String resultDesc = body.optString("ResultDesc", "Payment was not completed");
            log.info("Safaricom confirmed checkout request {} as ResultCode {}", checkoutRequestId, resultCode);
            return Optional.of(new StkQueryResult(resultCode, resultDesc));
        } catch (Exception exception) {
            log.error("Could not query Safaricom for checkout request {}", checkoutRequestId, exception);
            return Optional.empty();
        }
    }

    public record StkQueryResult(String resultCode, String resultDesc) {}

    @Override
    public void c2bRegister() {
        log.info("c2bRegister");

        String token = getAccessTokenExpress();
        HttpHeaders headers = new HttpHeaders();
        String request = formatRequestC2bRegister(MPESA_PAYBILL_SHORTCODE,
                "Completed",
                MPESA_C2B_CONFIRMATION_URI,
                MPESA_C2B_VALIDATION_URI);

        log.info("Submitting M-Pesa C2B request");

        HttpComponentsClientHttpRequestFactory requestFactory = createSecureRequestFactory();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.add("Authorization", "Bearer " + token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
        RestTemplate restTemplate = new RestTemplate(requestFactory);
        try {
            ResponseEntity<String> responseEntity = restTemplate.exchange(resolveC2bRegisterUri(), HttpMethod.POST, requestEntity, String.class);

        } catch (Exception e) {
            log.info("c2bRegister Exception {} ", e.getLocalizedMessage());
        }
    }

    @Override
    public void c2bRecordOnly(C2BCallback c2BCallback) {
        Paybill paybill = recordPaybill(c2BCallback);
        if (paybill != null) {
            log.warn("Paybill payment {} of KES {} for account '{}' recorded but NOT credited "
                    + "(C2B_CONFIRMATIONS_ENABLED is off); match it to the order by hand",
                    paybill.getTransid(), paybill.getTransamount(), paybill.getBillrefnumber());
        }
    }

    /**
     * Saves the paybill transaction once. Returns null for a repeat delivery or
     * a confirmation without a transaction id, so callers credit nothing.
     */
    private Paybill recordPaybill(C2BCallback c2BCallback) {
        String transId = c2BCallback.getTransID();
        // Safaricom may deliver the same confirmation more than once. A
        // transaction id is counted exactly once, or one payment would be
        // credited twice.
        if (transId == null || transId.isBlank()) {
            log.warn("Paybill confirmation without a transaction id ignored");
            return null;
        }
        if (paybillRepository.existsByTransid(transId)) {
            log.info("Paybill transaction {} already recorded; ignoring repeat", transId);
            return null;
        }
        int amount = (int) Double.parseDouble(c2BCallback.getTransAmount());
        Paybill paybill = Paybill.builder()
                .firstname(c2BCallback.getFirstName())
                .msisdn(c2BCallback.getMSISDN())
                .transid(transId)
                .transtime(c2BCallback.getTransTime())
                .transactiontype(c2BCallback.getTransactionType())
                .transamount(amount)
                .billrefnumber(c2BCallback.getBillRefNumber())
                .businessshortcode(c2BCallback.getBusinessShortCode())
                .orgaccountbalance(c2BCallback.getOrgAccountBalance() == null || c2BCallback.getOrgAccountBalance().isBlank()
                        ? 0 : (int) Double.parseDouble(c2BCallback.getOrgAccountBalance()))
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();
        return paybillRepository.save(paybill);
    }

    @Override
    public void c2bCallback(C2BCallback c2BCallback) {
        Paybill paybill = recordPaybill(c2BCallback);
        if (paybill == null) {
            return;
        }
        String transId = paybill.getTransid();
        int amount = paybill.getTransamount();

        // References are issued in capitals; customers type them however they like.
        String billRefNumber = c2BCallback.getBillRefNumber() == null ? ""
                : c2BCallback.getBillRefNumber().trim().toUpperCase(java.util.Locale.ROOT);
        Order order = orderRepository.findByPaybillref(billRefNumber);
        if (order == null) {
            // Kept in tbl_paybill for staff to match by hand (wrong account number typed).
            log.warn("Paybill payment {} of KES {} has account '{}', which matches no order; needs manual matching",
                    transId, amount, billRefNumber);
            return;
        }

        Payment payment = new Payment();
        payment.setUserfk(order.getUserfk());
        payment.setOrderfk(order.getId());
        payment.setAmount(amount);
        payment.setPaymenttag("PAYBILL");
        payment.setPaymentreceipt(billRefNumber);
        payment.setTransactionid(transId);
        payment.setMpesaexpressmerchantrequestid(transId);
        payment.setMpesaexpresscheckoutrequestid(transId);
        payment.setMpesaexpressresponsecode("0");
        payment.setMpesaexpressresponsedescription("PAYBILL");
        payment.setMpesaexpressreceiptnumber(transId);
        payment.setMpesaexpressamount(String.valueOf(amount));
        payment.setPaymentstatus("success");
        payment.setStatus("paid");
        payment.setPlatform("PAYBILL");
        payment.setCreatedat(new Timestamp(System.currentTimeMillis()));
        paymentRepository.save(payment);

        paymentSettlement.creditOrder(order, amount, "Paybill " + transId);
    }

    /*@Override
    public void b2c(B2CRequest b2CRequest) {
        log.info("b2CRequest {}", b2CRequest);

        String transactionId = System.currentTimeMillis() + Common.randomAlphaNumeric(4);
        int rentId = b2CRequest.getRentid();
        String fromMsisdn = b2CRequest.getFrommsisdn();
        String toMsisdn = b2CRequest.getTomsisdn();
        String amount = String.valueOf(b2CRequest.getAmount());
        String extras = b2CRequest.getExtras();

        log.info("b2c {} {} {} {} {} ", rentId, fromMsisdn, toMsisdn, amount, extras);

        String token = getAccessTokenB2C();
        HttpHeaders headers = new HttpHeaders();
        String request = formatRequestB2C(AppConfig.MPESA_B2C_INITIATOR_NAME,
                AppConfig.MPESA_B2C_SECURITY_CREDENTIAL,
                AppConfig.MPESA_B2C_COMMAND_ID,
                amount, AppConfig.MPESA_B2C_SHORTCODE,
                toMsisdn, AppConfig.MPESA_B2C_REMARKS,
                AppConfig.MPESA_B2C_QUEUE_TIMEOUT_URL,
                AppConfig.MPESA_B2C_RESULT_URL,
                AppConfig.MPESA_B2C_OCCASSION);

        log.info("Submitting M-Pesa B2C request");

        HttpComponentsClientHttpRequestFactory requestFactory = createSecureRequestFactory();
        requestFactory.setConnectTimeout(5000);
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.add("Authorization", "Bearer " + token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
        RestTemplate restTemplate = new RestTemplate(requestFactory);


        try {
            ResponseEntity<String> responseEntity = restTemplate.exchange(AppConfig.MPESA_B2C_URI, HttpMethod.POST, requestEntity, String.class);
            B2C b2c = objectMapper.readValue(responseEntity.getBody(), B2C.class);
            log.info("B2C {} {} {} {}", b2c.getResponseCode(), b2c.getConversationID(),
                    b2c.getOriginatorConversationID(), b2c.getResponseDescription());

            Withdrawal withdrawal = new Withdrawal();
            withdrawal.setRentid(rentId);
            withdrawal.setTransactionid(transactionId);
            withdrawal.setCustomerfk(toMsisdn);
            withdrawal.setFrommsisdn(fromMsisdn);
            withdrawal.setAmount(Integer.parseInt(amount));
            withdrawal.setB2cresponsecode(b2c.getResponseCode());
            withdrawal.setB2cresponsedescription(b2c.getResponseDescription());
            withdrawal.setB2cconversationid(b2c.getConversationID());
            withdrawal.setB2coriginatorconversationid(b2c.getOriginatorConversationID());
            withdrawal.setWithdrawalstatus("pending");
            withdrawal.setStatustag("nil");
            withdrawal.setExtras(extras);

            withdrawalRepository.save(withdrawal);
        } catch (IOException exception) {
            log.error("Could not parse M-Pesa B2C response", exception);
        } catch (Exception exception) {
            log.error("M-Pesa B2C request failed", exception);
        }
    }

    @Override
    public void b2cCallback(B2CCallback b2cCallback) {

        String transactionId = b2cCallback.getResult().getTransactionID();
        String resultType = b2cCallback.getResult().getResultType();
        String resultCode = b2cCallback.getResult().getResultCode();
        String resultDesc = b2cCallback.getResult().getResultDesc();
        String originatorConversationID = b2cCallback.getResult().getOriginatorConversationID();
        String conversationID = b2cCallback.getResult().getConversationID();
        String transactionID = b2cCallback.getResult().getTransactionID();

        String transactionReceipt = "";
        String amount = "";
        String availableFundsWorkingAccount = "";
        String availableFundsUtilityAccount = "";
        String transactionDate = "";
        String receiverParty = "";
        String availableFundsPaidAccount = "";
        String isRegisteredCustomer = "";
        String smsContent = "";
        String activityStatus = "";
        if ("0".equals(resultCode)) {
            ObjectMapper mapper = new ObjectMapper();
            mapper.configure(JsonParser.Feature.ALLOW_UNQUOTED_FIELD_NAMES, true);
            try {
                String json = mapper.writeValueAsString(b2cCallback.getResult().getResultParameters().get("ResultParameter"));
                Payment<ResultParameter> item = Arrays.asList(
                        mapper.readValue(json, ResultParameter[].class)
                );

                amount = item.get(0).getValue();
                transactionReceipt = item.get(1).getValue();
                receiverParty = item.get(2).getValue();
                transactionDate = item.get(3).getValue();
                availableFundsUtilityAccount = item.get(4).getValue();
                availableFundsWorkingAccount = item.get(5).getValue();
                isRegisteredCustomer = item.get(6).getValue();
                availableFundsPaidAccount = item.get(7).getValue();
            } catch (JsonProcessingException exception) {
                log.error("Could not parse M-Pesa B2C callback metadata", exception);
            }
        }

        log.info("Processing M-Pesa B2C callback with result code {}", resultCode);
        Withdrawal withdrawal = withdrawalRepository.findByB2cconversationid(conversationID);
        if (withdrawal != null){
            // Transaction transaction = transactionRepository.findByTransactionid(withdrawal.getTransactionid());

            if (resultCode.equals("0")){
                withdrawal.setWithdrawalstatus("success");
                withdrawal.setStatustag("paid");
                withdrawal.setB2cresulttype(resultType);
                withdrawal.setB2cresultcode(resultCode);
                withdrawal.setB2cresultdesc(resultDesc);
                withdrawal.setB2ctransactionid(transactionID);
                withdrawal.setB2ctransactionreceipt(transactionReceipt);
                withdrawal.setB2camount(amount);
                withdrawal.setB2cavailablefundsworkingaccount(availableFundsWorkingAccount);
                withdrawal.setB2cavailablefundsutilityaccount(availableFundsUtilityAccount);
                withdrawal.setB2cavailablefundspaidaccount(availableFundsPaidAccount);
                withdrawal.setB2ctransactiondate(transactionDate);
                withdrawal.setB2creceiverparty(receiverParty);
                withdrawal.setB2cisregisteredcustomer(isRegisteredCustomer);


               // String c2 = "PesaTrust has sent you Ksh "+withdrawal.getB2camount() + " with transaction ID " + withdrawal.getTransactionid() + ". Thank you for using PesaTrust.";
               // Common.sendSmsAsync("+"+withdrawal.getCus

            } else {
                withdrawal.setWithdrawalstatus("failed");
                withdrawal.setStatustag(resultDesc);

            }
            withdrawalRepository.save(withdrawal);
        }
    }

    @Override
    public void c2bRegister() {
        log.info("c2bRegister");

        String token = getAccessTokenExpress();
        HttpHeaders headers = new HttpHeaders();
        String request = formatRequestC2bRegister(AppConfig.MPESA_PAYBILL_SHORTCODE,
                "Completed",
                AppConfig.MPESA_C2B_CONFIRMATION_URI,
                AppConfig.MPESA_C2B_VALIDATION_URI);

        log.info("Registering M-Pesa C2B callback URLs");

        HttpComponentsClientHttpRequestFactory requestFactory = createSecureRequestFactory();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.add("Authorization", "Bearer " + token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
        RestTemplate restTemplate = new RestTemplate(requestFactory);
        try {
            ResponseEntity<String> responseEntity = restTemplate.exchange(AppConfig.MPESA_C2B_REGISTER_URI, HttpMethod.POST, requestEntity, String.class);

        } catch (Exception e) {
            log.info("c2bRegister Exception {} ", e.getLocalizedMessage());
        }
    }

    @Override
    public void mpesaQuery(int rentId, String checkoutRequestid) {
        log.info("mpesaQuery {} {}", rentId, checkoutRequestid);

        String token = getAccessTokenExpress();
        HttpHeaders headers = new HttpHeaders();
        String request = formatRequestQuery(AppConfig.MPESA_PAYBILL_SHORTCODE,
                AppConfig.MPESA_EXPRESS_PASSWORD,
                "20180427131851",
                checkoutRequestid);

        log.info("Querying M-Pesa STK payment status");

        HttpComponentsClientHttpRequestFactory requestFactory = createSecureRequestFactory();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.add("Authorization", "Bearer " + token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> requestEntity = new HttpEntity<>(request, headers);
        RestTemplate restTemplate = new RestTemplate(requestFactory);

        try {
            ResponseEntity<String> responseEntity = restTemplate.exchange(AppConfig.MPESA_EXPRESS_QUERY_URI, HttpMethod.POST, requestEntity, String.class);
            JSONObject jsonObject = new JSONObject(responseEntity.getBody());
            String resultCode = jsonObject.getString("ResultCode");
            String resultDesc = jsonObject.getString("ResultDesc");
            log.info("ResultCode {} ", resultCode);
            Payment payment = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestid);
            if (payment != null){
                if (resultCode.equals("0")){
                    log.info("success transaction");
                    payment.setStatus("query status paid");
                    payment.setPaymentstatus("success");
                } else {
                    log.info("failed transaction");
                    payment.setStatus("query status failed");
                    payment.setPaymentstatus("failed");
                    payment.setMpesaexpressresponsecode(resultCode);
                    payment.setMpesaexpressresponsedescription(resultDesc);
                }
            }

        } catch (Exception e) {
            log.info("MpesaQuery Exception {} ", e.getLocalizedMessage());
            Payment payment = paymentRepository.findByMpesaexpresscheckoutrequestid(checkoutRequestid);
            if (payment != null){
                payment.setStatus("query status failed");
                payment.setPaymentstatus("failed");
                payment.setMpesaexpressresponsecode("-1");
                payment.setMpesaexpressresponsedescription("transaction does not exist");
            }
        }
    }*/

    private String formatRequestExpress(String businessShortCode, String password, String timestamp, String transactionType,
                                        String amount, String partyA, String partyB, String phoneNumber, String callbackUrl,
                                        String accountReference, String transactionDesc){
        return String.format("{\"BusinessShortCode\": \"%s\",\"Password\": \"%s\"," +
                        "\"Timestamp\": \"%s\",\"TransactionType\": \"%s\",\"Amount\": \"%s\",\"PartyA\": \"%s\"," +
                        "\"PartyB\": \"%s\",\"PhoneNumber\": \"%s\",\"CallBackURL\": \"%s\",\"AccountReference\": \"%s\"," +
                        "\"TransactionDesc\": \"%s\"}", businessShortCode, password, timestamp, transactionType, amount, partyA,
                partyB, phoneNumber, callbackUrl, accountReference, transactionDesc);
    }

    private String formatRequestQuery(String businessShortCode, String password, String timestamp, String checkoutRequestId){
        return String.format("{\"BusinessShortCode\": \"%s\",\"Password\": \"%s\"," +
                        "\"Timestamp\": \"%s\",\"CheckoutRequestID\": \"%s\"}",
                businessShortCode, password, timestamp, checkoutRequestId);
    }

    private String formatRequestC2bRegister(String shortCode, String responseType, String confirmationURL, String validationURL){
        return String.format("{\"ShortCode\": \"%s\",\"ResponseType\": \"%s\"," +
                        "\"ConfirmationURL\": \"%s\","+ "\"ValidationURL\": \"%s\"}",
                shortCode, responseType, confirmationURL, validationURL);
    }


    public String formatRequestB2C(String initiatorName, String securityCredential, String commandID, String amount,
                                   String partyA, String partyB, String remarks, String queueTimeOutURL, String resultURL,
                                   String occassion){

        return String.format("{\"InitiatorName\": \"%s\",\"SecurityCredential\": \"%s\"," +
                        "\"CommandID\": \"%s\",\"Amount\": \"%s\"," +
                        "\"PartyA\": \"%s\",\"PartyB\": \"%s\",\"Remarks\": \"%s\"," +
                        "\"QueueTimeOutURL\": \"%s\",\"ResultURL\": \"%s\",\"Occasion\": \"%s\"}",
                initiatorName, securityCredential, commandID, amount, partyA, partyB, remarks, queueTimeOutURL, resultURL, occassion);
    }

    private String getAccessTokenExpress() {
        CachedToken cached = cachedAccessToken.get();
        if (cached != null && cached.isUsable()) {
            return cached.value();
        }

        return fetchAccessToken();
    }

    private String fetchAccessToken() {
        HttpHeaders headers = new HttpHeaders();
        String consumerKeyConsumerSecret = MPESA_EXPRESS_CONSUMER_KEY.concat(":").concat(MPESA_EXPRESS_CONSUMER_SECRET);
        byte[] consumerKeyConsumerSecretBytes = consumerKeyConsumerSecret.getBytes();
        byte[] consumerKeyConsumerSecretBytesBase64 = Base64.encodeBase64(consumerKeyConsumerSecretBytes);
        String consumerKeyConsumerSecretBytesBase64String = new String(consumerKeyConsumerSecretBytesBase64);
        headers.add("Authorization", "Basic " + consumerKeyConsumerSecretBytesBase64String);
        HttpEntity<String> request = new HttpEntity<String>(headers);

        RestTemplate restTemplate = new RestTemplate(createSecureRequestFactory());
        ResponseEntity<AccessToken> responseEntity =
                restTemplate.exchange(resolveTokenUri(), HttpMethod.GET, request, AccessToken.class);

        AccessToken body = responseEntity.getBody();
        if (body == null || body.getAccess_token() == null || body.getAccess_token().isBlank()) {
            throw new IllegalStateException("Safaricom returned no access token");
        }

        long lifetimeSeconds = parseExpiry(body.getExpires_in());
        cachedAccessToken.set(new CachedToken(
                body.getAccess_token(),
                System.currentTimeMillis() + lifetimeSeconds * 1000L
        ));
        log.debug("M-Pesa access token cached for {} seconds", lifetimeSeconds);
        return body.getAccess_token();
    }

    /** Safaricom returns this as a string; fall back to the documented hour. */
    private long parseExpiry(String expiresIn) {
        try {
            long seconds = Long.parseLong(String.valueOf(expiresIn).trim());
            return seconds > 0 ? seconds : 3600L;
        } catch (NumberFormatException exception) {
            return 3600L;
        }
    }

    /**
     * Every call to Safaricom is bounded. Without a read timeout a hung
     * connection would pin a thread indefinitely, and these run on the shared
     * pool that also serves customers browsing the site.
     */
    private HttpComponentsClientHttpRequestFactory createSecureRequestFactory() {
        // Timeouts are set on the HTTP client itself rather than through the
        // factory's own setters, which Spring has marked for removal.
        RequestConfig requestConfig = RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.ofSeconds(5))
                .setResponseTimeout(Timeout.ofSeconds(20))
                .build();

        CloseableHttpClient httpClient = HttpClients.custom()
                .setDefaultRequestConfig(requestConfig)
                .build();

        HttpComponentsClientHttpRequestFactory requestFactory =
                new HttpComponentsClientHttpRequestFactory(httpClient);
        requestFactory.setConnectTimeout(5_000);
        return requestFactory;
    }

    /** Normalizes Kenyan mobile numbers (07..., +2547..., 7..., 01...) to 2547XXXXXXXX / 2541XXXXXXXX. */
    public static String normalizeKenyanMsisdn(String rawPhone) {
        if (rawPhone == null || rawPhone.isBlank()) {
            throw new IllegalArgumentException("Phone number is required");
        }
        String digits = rawPhone.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) {
            return "254" + digits.substring(1);
        }
        if (digits.matches("[17]\\d{8}")) {
            return "254" + digits;
        }
        if (digits.matches("254[17]\\d{8}")) {
            return digits;
        }
        throw new IllegalArgumentException("Unsupported Kenyan mobile number format");
    }

    private String darajaBaseHost() {
        String env = MPESA_DARAJA_ENV == null ? "sandbox" : MPESA_DARAJA_ENV.trim().toLowerCase();
        return ("production".equals(env) || "live".equals(env))
                ? "https://api.safaricom.co.ke"
                : "https://sandbox.safaricom.co.ke";
    }

    private String resolveTokenUri() {
        return (MPESA_TOKEN_URI != null && !MPESA_TOKEN_URI.isBlank())
                ? MPESA_TOKEN_URI.trim()
                : darajaBaseHost() + "/oauth/v1/generate?grant_type=client_credentials";
    }

    private String resolveExpressUri() {
        return (MPESA_EXPRESS_URI != null && !MPESA_EXPRESS_URI.isBlank())
                ? MPESA_EXPRESS_URI.trim()
                : darajaBaseHost() + "/mpesa/stkpush/v1/processrequest";
    }

    private String resolveQueryUri() {
        return (MPESA_QUERY_URI != null && !MPESA_QUERY_URI.isBlank())
                ? MPESA_QUERY_URI.trim()
                : darajaBaseHost() + "/mpesa/stkpushquery/v1/query";
    }

    private String resolveC2bRegisterUri() {
        return (MPESA_C2B_REGISTER_URI != null && !MPESA_C2B_REGISTER_URI.isBlank())
                ? MPESA_C2B_REGISTER_URI.trim()
                : darajaBaseHost() + "/mpesa/c2b/v1/registerurl";
    }
}
