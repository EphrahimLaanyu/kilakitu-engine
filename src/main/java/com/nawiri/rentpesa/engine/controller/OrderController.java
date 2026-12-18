package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.FulfilmentStatus;
import com.nawiri.rentpesa.engine.dto.OrderPaymentStatus;
import com.nawiri.rentpesa.engine.dto.OrderTracking;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.OrderLog;
import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.serviceimpl.DeliveryConfirmation;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.service.OrderLogService;
import com.nawiri.rentpesa.engine.service.OrderService;
import com.nawiri.rentpesa.engine.utils.Common;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/order")
public class OrderController {
    private final OrderService orderService;
    private final OrderLogService orderLogService;
    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final DeliveryConfirmation deliveryConfirmation;

    @PostMapping("/save")
    public ResponseEntity<Order> save(
            @RequestParam("userid") int userid,
            @RequestParam("productid") String[] productid,
            @RequestParam("paybillref") String paybillref,
            @RequestParam("totalcost") int totalcost,
            @RequestParam("amountpaid") int amountpaid,
            @RequestParam("balance") int balance,
            @RequestParam("tag") String tag,
            @RequestParam(value = "status", required = false, defaultValue = "0") int status /* ignored: the server derives it */,
            @RequestParam("platform") String platform,
            @RequestParam(value = "promocode", required = false) String promocode,
            Authentication authentication) {
        assertUserAccess(userid, authentication);
        log.info("Creating authenticated order for user {}", userid);
        return ResponseEntity.ok(orderService.save(userid, productid, paybillref, totalcost, amountpaid, balance, tag,
                status, platform, promocode));
    }

    @PostMapping("/saveIncognitoCash")
    public ResponseEntity<Order> saveCash(
            @RequestParam("phone") String phone,
            @RequestParam("productid") String[] productid,
            @RequestParam("totalcost") int totalcost,
            @RequestParam("amountpaid") int amountpaid,
            @RequestParam("balance") int balance,
            @RequestParam("tag") String tag,
            @RequestParam(value = "status", required = false, defaultValue = "0") int status /* ignored: the server derives it */,
            @RequestParam("saleagent") String saleagent,
            @RequestParam("deliveryaddress") String deliveryaddress,
            @RequestParam(value = "deliveryzone", required = false) String deliveryzone,
            @RequestParam("platform") String platform,
            @RequestParam(value = "promocode", required = false) String promocode,
            Authentication authentication) {
        Integer accountId = signedInUserId(authentication);
        log.info("Creating cash order for {}", accountId == null ? "guest" : "account " + accountId);

        return ResponseEntity.ok(orderService.saveIncognitoCash(phone, productid, totalcost, amountpaid, balance,
                tag, status, saleagent, deliveryaddress, deliveryzone, platform, accountId, promocode));
    }

    @PostMapping("/saveIncognito")
    public ResponseEntity<Order> save(
            @RequestParam("phone") String phone,
            @RequestParam("productid") String[] productid,
            @RequestParam("totalcost") int totalcost,
            @RequestParam("amountpaid") int amountpaid,
            @RequestParam("balance") int balance,
            @RequestParam("tag") String tag,
            @RequestParam(value = "status", required = false, defaultValue = "0") int status /* ignored: the server derives it */,
            @RequestParam("saleagent") String saleagent,
            @RequestParam("offer") int offer,
            @RequestParam("deliveryaddress") String deliveryaddress,
            @RequestParam(value = "deliveryzone", required = false) String deliveryzone,
            @RequestParam("platform") String platform,
            @RequestParam(value = "promocode", required = false) String promocode,
            Authentication authentication) {
        Integer accountId = signedInUserId(authentication);
        log.info("Creating online-payment order for {}", accountId == null ? "guest" : "account " + accountId);

        return ResponseEntity.ok(orderService.saveIncognito(phone, productid, totalcost, amountpaid, balance,
                tag, status, saleagent, offer, deliveryaddress, deliveryzone, platform, accountId, promocode));
    }

    @GetMapping("/findAll")
    public ResponseEntity<List<Order>> findAll() {
        log.info("findAll");
        return ResponseEntity.ok(orderService.findAll());
    }

    @GetMapping("/findAllByStatus")
    public ResponseEntity<List<Order>> findAllByStatus(@RequestParam("status") int status) {
        log.info("findAll");
        return ResponseEntity.ok(orderService.findAllByStatus(status));
    }

    @GetMapping("/findAllByUserId")
    public ResponseEntity<List<Order>> findAllByUserId(@RequestParam("userid") int userid,
                                                       Authentication authentication){
        assertUserAccess(userid, authentication);
        log.info("findAllByUserId {}", userid);

        return ResponseEntity.ok(orderService.findAllByUserId(userid));
    }

    @GetMapping("/findAllByUserIdAndStatus")
    public ResponseEntity<List<Order>> findAllByUserIdAndStatus(@RequestParam("userid") int userid,
                                                                @RequestParam("status") int status,
                                                                Authentication authentication){
        assertUserAccess(userid, authentication);
        log.info("findAllByUserIdAndStatus {} {}", userid, status);
        return ResponseEntity.ok(orderService.findAllByUserIdAndStatus(userid, status));
    }

    /**
     * Moves an order along its fulfilment journey. Restricted to staff by
     * SecurityConfiguration; the service enforces which transitions are legal.
     */
    @PostMapping("/fulfilment")
    public ResponseEntity<Order> updateFulfilment(
            @RequestParam("orderid") int orderId,
            @RequestParam("status") String status,
            @RequestParam(value = "note", required = false) String note,
            Authentication authentication) {
        String actor = actorName(authentication);
        log.info("Order {} fulfilment change to {} requested by {}", orderId, status, actor);
        return ResponseEntity.ok(orderService.updateFulfilment(orderId, status, note, actor));
    }

    /**
     * Checks the delivery code the customer read out against the hash stored
     * when the order was dispatched. Proves the handover happened; does not by
     * itself move the order to DELIVERED (call /fulfilment next).
     */
    @PostMapping("/delivery/confirm")
    public ResponseEntity<Order> confirmDelivery(
            @RequestParam("orderid") int orderId,
            @RequestParam("code") String code,
            Authentication authentication) {
        String actor = actorName(authentication);
        log.info("Delivery code check for order {} by {}", orderId, actor);
        Order confirmed = deliveryConfirmation.confirm(orderId, code, actor);
        // Saved by now: tell the buyer's tracking page, so its "have your code
        // ready" reminder goes away as soon as the rider has entered it.
        orderService.publishTrackingUpdate(orderId);
        return ResponseEntity.ok(confirmed);
    }

    /**
     * Confirms a delivery without the customer's code, for the cases the code
     * cannot cover (flat battery, left with a neighbour, no SMS reached them).
     * The reason is kept on the order.
     */
    @PostMapping("/delivery/override")
    public ResponseEntity<Order> overrideDelivery(
            @RequestParam("orderid") int orderId,
            @RequestParam("reason") String reason,
            Authentication authentication) {
        String actor = actorName(authentication);
        log.warn("Delivery override requested for order {} by {}", orderId, actor);
        Order confirmed = deliveryConfirmation.override(orderId, reason, actor);
        orderService.publishTrackingUpdate(orderId);
        return ResponseEntity.ok(confirmed);
    }

    /** Texts the customer a fresh delivery code for an order still awaiting confirmation. */
    @PostMapping("/delivery/resend")
    public ResponseEntity<Void> resendDeliveryCode(
            @RequestParam("orderid") int orderId,
            Authentication authentication) {
        String actor = actorName(authentication);
        deliveryConfirmation.resend(orderId, actor);
        return ResponseEntity.ok().build();
    }

    /** The stages an order can be moved to, so the admin never guesses a name. */
    @GetMapping("/fulfilmentstatuses")
    public ResponseEntity<List<Map<String, Object>>> fulfilmentStatuses() {
        List<Map<String, Object>> statuses = FulfilmentStatus.all().stream()
                .map(status -> Map.<String, Object>of(
                        "value", status.name(),
                        "label", status.label(),
                        "isFinal", status.isFinal(),
                        "allowedNext", status.allowedNext().stream().map(Enum::name).sorted().toList()))
                .toList();
        return ResponseEntity.ok(statuses);
    }

    /** Full transition history for one order. Staff only. */
    @GetMapping("/statushistory")
    public ResponseEntity<List<OrderStatusHistory>> statusHistory(@RequestParam("orderid") int orderId) {
        return ResponseEntity.ok(orderService.findStatusHistory(orderId));
    }

    /**
     * Public order tracking. The order number alone is not enough; the phone
     * number on the order must match too.
     */
    @GetMapping("/track")
    public ResponseEntity<OrderTracking> track(@RequestParam("orderid") String orderReference,
                                               @RequestParam("phone") String phone) {
        Order order = orderService.findForTracking(orderReference, phone);
        return ResponseEntity.ok(orderService.trackingView(order));
    }

    @GetMapping("/paymentstatus")
    public ResponseEntity<OrderPaymentStatus> paymentStatus(
            @RequestParam("orderid") int orderId,
            @RequestParam("paybillref") String paybillRef) {
        Order order = orderRepository.findById(orderId);
        if (order == null || !Objects.equals(order.getPaybillref(), paybillRef)) {
            throw new BadRequestException("The order reference is invalid");
        }

        Payment payment = paymentRepository.findTopByOrderfkOrderByIdDesc(orderId);
        String paymentStatus = payment == null || payment.getPaymentstatus() == null
                ? "pending"
                : payment.getPaymentstatus().trim().toLowerCase(Locale.ROOT);
        // Confirmed only by money Safaricom has verified. The order's own status
        // used to be enough, and a checkout request could set it to 4.
        boolean confirmed = "success".equals(paymentStatus)
                || (order.getStatus() == 4 && order.getAmountreceived() != null && order.getAmountreceived() > 0);
        boolean failed = "failed".equals(paymentStatus) || order.getStatus() == -1;
        boolean pending = !confirmed && !failed;
        String message = confirmed
                ? "Payment confirmed"
                : failed
                ? payment != null && payment.getStatus() != null && !payment.getStatus().isBlank()
                    ? payment.getStatus()
                    : "Payment was not completed"
                : "Waiting for M-Pesa confirmation";
        String receipt = payment == null ? "" : cleanPlaceholder(payment.getMpesaexpressreceiptnumber());

        return ResponseEntity.ok(OrderPaymentStatus.builder()
                .orderid(orderId)
                .orderStatus(order.getStatus())
                .paymentStatus(paymentStatus)
                .status(payment == null || payment.getStatus() == null ? "pending" : payment.getStatus())
                .message(message)
                .receipt(receipt)
                .checkoutRequestId(payment == null ? "" : cleanPlaceholder(payment.getMpesaexpresscheckoutrequestid()))
                .confirmed(confirmed)
                .failed(failed)
                .pending(pending)
                .build());
    }

    private String cleanPlaceholder(String value) {
        if (value == null || value.isBlank() || "nil".equalsIgnoreCase(value) || "null".equalsIgnoreCase(value)) {
            return "";
        }
        return value;
    }

    /**
     * The account id of the signed-in shopper, or null for a genuine guest
     * checkout. Both order endpoints are public so guests can buy, but when a
     * token is present the order must belong to that account.
     */
    /** Who to record against a fulfilment change in the audit trail. */
    private String actorName(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            return "system";
        }
        String name = user.getName() == null || user.getName().isBlank() ? user.getEmail() : user.getName();
        return name == null || name.isBlank() ? "account " + user.getId() : name;
    }

    private Integer signedInUserId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            // A token was sent but not accepted (expired, revoked, signed out
            // elsewhere). Quietly treating that as a guest used to file the
            // order under whichever account owns the payment phone. Say so
            // instead, and let the shopper sign in again or check out as a guest.
            String header = currentRequest() == null ? null : currentRequest().getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ") && header.length() > 7) {
                throw new com.nawiri.rentpesa.engine.exception.AuthenticationException(
                        "Your sign-in has expired. Please sign in again, or sign out to check out as a guest.");
            }
            return null;
        }
        return user.getId();
    }

    private static jakarta.servlet.http.HttpServletRequest currentRequest() {
        var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        return attributes instanceof org.springframework.web.context.request.ServletRequestAttributes servlet
                ? servlet.getRequest() : null;
    }

    private void assertUserAccess(int requestedUserId, Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in to view these orders");
        }
        if (user.getRole() == Role.USER && user.getId() != requestedUserId) {
            throw new AccessDeniedException("You can only view your own orders");
        }
    }

    @PostMapping("/saveorderlog")
    public ResponseEntity<OrderLog> saveOrderLog(@RequestParam("phone") String phone,
                                             @RequestParam("amount") int amount,
                                             @RequestParam("product") String[] product){
        log.info("Creating order log entry");
        return ResponseEntity.ok(orderLogService.save(phone, amount, product));
    }

    @GetMapping("/orderlogs")
    public ResponseEntity<List<OrderLog>> orderLogs(){
        return ResponseEntity.ok(orderLogService.findAll());
    }

    @GetMapping("/items")
    public Page<Order> getItems(@RequestParam("start") int start,
                                @RequestParam("length") int length,
                                @RequestParam(value = "searchValue", required = false)
                                String searchValue,
                                @RequestParam(defaultValue = "id,desc") String[] sort) {
        log.info("getItems {} {} {} {}", start, length, searchValue, sort);
        // Unknown sort fields or directions used to answer 500. Fall back safely.
        String field = sort.length > 0 && java.util.List.of("id", "orderdate", "totalcost", "status", "orderid").contains(sort[0]) ? sort[0] : "id";
        Sort.Direction direction = sort.length > 1 && "asc".equalsIgnoreCase(sort[1]) ? Sort.Direction.ASC : Sort.Direction.DESC;
        Pageable pageable = PageRequest.of(Math.max(start, 0), Math.max(1, Math.min(length, 200)), Sort.by(direction, field));
        if (searchValue != null && !searchValue.isEmpty()) {
            return orderService.findItem(searchValue, pageable);
        } else {
            return orderService.findAll(pageable);
        }
    }
}
