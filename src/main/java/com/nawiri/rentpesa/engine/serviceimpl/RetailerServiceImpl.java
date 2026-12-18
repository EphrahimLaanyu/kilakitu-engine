package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.FulfilmentStatus;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressRequest;
import com.nawiri.rentpesa.engine.dto.retailer.RetailerDtos;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.OrderStatusHistoryRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.RetailerOrderRepository;
import com.nawiri.rentpesa.engine.repository.RetailerProductRepository;
import com.nawiri.rentpesa.engine.repository.RetailerRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import com.nawiri.rentpesa.engine.service.OrderReferences;
import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONArray;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * The retailer (wholesale on credit) side of the shop.
 *
 * A retailer is an ordinary customer account that has applied and been
 * approved by staff with a credit limit. Approved retailers see a separate
 * catalogue at wholesale prices and can take goods on credit, then pay the
 * balance down over M-Pesa.
 *
 * Every rule that involves money or stock is enforced here, never in the
 * browser: the page only displays what this class decides.
 *
 * Credit orders are ordinary rows in tbl_order (payment tag
 * PaymentSettlement.RETAILER_CREDIT), so stock reservation, fulfilment,
 * tracking, the STK callback, Safaricom verification and paybill matching all
 * work on them without a second copy of any of that logic. Their money rules
 * differ in PaymentSettlement: they are settled only when nothing is owed, and
 * a failed repayment prompt never fails the order.
 *
 * The rules, in one place:
 * - one open credit order at a time: none pending approval, and nothing still
 *   owed on an approved one. That is what keeps the limit meaningful without
 *   needing to track a running balance across many orders;
 * - total = sum of wholesale price x quantity, worked out here, no delivery fee
 *   (staff arrange delivery for trade orders), and never above the limit;
 * - stock is taken at placement with the same atomic reservation as a
 *   checkout, and given back if staff reject the order or it is never
 *   approved (PaymentReconciler, retailer.pending_hold_hours);
 * - the account row is locked while an order is placed or approved, so two
 *   requests at the same moment are judged one after the other.
 */
@Service
@Slf4j
public class RetailerServiceImpl {

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
    public static final String SUSPENDED = "SUSPENDED";

    /** A sanity ceiling on lines per order; a real trade order is a handful of products. */
    private static final int MAX_LINES = 50;
    private static final int MAX_CREDIT_LIMIT = 10_000_000;

    private final RetailerRepository retailerRepository;
    private final RetailerOrderRepository retailerOrderRepository;
    private final RetailerProductRepository retailerProductRepository;
    private final OrderRepository orderRepository;
    private final OrderDetailRepository orderDetailRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final ProductRepository productRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentSettlement paymentSettlement;
    private final OrderReferences orderReferences;
    private final SettingsService settingsService;
    private final MpesaServiceImpl mpesaService;
    private final SmsServiceImpl smsService;
    private final Executor mpesaPushExecutor;

    public RetailerServiceImpl(RetailerRepository retailerRepository,
                               RetailerOrderRepository retailerOrderRepository,
                               RetailerProductRepository retailerProductRepository,
                               OrderRepository orderRepository,
                               OrderDetailRepository orderDetailRepository,
                               OrderStatusHistoryRepository orderStatusHistoryRepository,
                               ProductRepository productRepository,
                               PaymentRepository paymentRepository,
                               PaymentSettlement paymentSettlement,
                               OrderReferences orderReferences,
                               SettingsService settingsService,
                               MpesaServiceImpl mpesaService,
                               SmsServiceImpl smsService,
                               @Qualifier("mpesaPushExecutor") Executor mpesaPushExecutor) {
        this.retailerRepository = retailerRepository;
        this.retailerOrderRepository = retailerOrderRepository;
        this.retailerProductRepository = retailerProductRepository;
        this.orderRepository = orderRepository;
        this.orderDetailRepository = orderDetailRepository;
        this.orderStatusHistoryRepository = orderStatusHistoryRepository;
        this.productRepository = productRepository;
        this.paymentRepository = paymentRepository;
        this.paymentSettlement = paymentSettlement;
        this.orderReferences = orderReferences;
        this.settingsService = settingsService;
        this.mpesaService = mpesaService;
        this.smsService = smsService;
        this.mpesaPushExecutor = mpesaPushExecutor;
    }

    // ------------------------------------------------------------------ customer

    @Transactional(readOnly = true)
    public RetailerDtos.Account account(User actor) {
        return accountView(reload(actor.getId()));
    }

    @Transactional
    public RetailerDtos.Account apply(User actor, RetailerDtos.ApplyRequest request) {
        requireEnabled();
        User user = retailerRepository.lockById(actor.getId());
        if (user == null) {
            throw new EntityNotFoundException("Your account could not be found. Sign in again.");
        }
        // A verified account only: the phone on it is where the credit decision,
        // and later the repayment prompts, go.
        if (user.getStatus() != 1) {
            throw new BadRequestException("Verify your phone number before applying.");
        }
        String status = user.getRetailerstatus();
        if (status != null && !REJECTED.equals(status)) {
            throw new BadRequestException(switch (status) {
                case PENDING -> "Your application is already with us. We will text you when it is reviewed.";
                case APPROVED -> "You are already an approved retailer.";
                case SUSPENDED -> "Your retailer account is suspended. Contact KilaKitu to reopen it.";
                default -> "You cannot apply again right now.";
            });
        }
        String business = request == null || request.business() == null ? "" : request.business().trim();
        if (business.length() < 2 || business.length() > 150) {
            throw new BadRequestException("Enter your business name (2 to 150 characters).");
        }
        retailerRepository.apply(user.getId(), business, now());
        log.info("Retailer application from user {} ({})", user.getId(), business);
        paymentSettlement.alertStaff("KilaKitu: new retailer application from " + business
                + ". Review it under Retailers in the admin.");
        return accountView(reload(user.getId()));
    }

    @Transactional(readOnly = true)
    public List<RetailerDtos.CatalogueItem> catalogue(User actor) {
        requireEnabled();
        requireApproved(reload(actor.getId()));
        List<RetailerDtos.CatalogueItem> items = new ArrayList<>();
        for (Product p : retailerProductRepository.findRetailCatalogue()) {
            items.add(new RetailerDtos.CatalogueItem(p.getId(), p.getName(), p.getBrand(), p.getCategory(),
                    p.getSubcategory(), p.getCoverimage(), p.getWholesalecost(),
                    CheckoutPricing.unitPrice(p.getCost(), p.getDiscount()), Math.max(p.getQuantity(), 0)));
        }
        return items;
    }

    @Transactional
    public RetailerDtos.Order placeOrder(User actor, RetailerDtos.PlaceOrderRequest request) {
        requireEnabled();
        User user = retailerRepository.lockById(actor.getId());
        requireApproved(user);

        List<Order> open = retailerOrderRepository.findOpenCreditOrders(user.getId());
        for (Order o : open) {
            if (o.getStatus() == PaymentSettlement.CREDIT_PENDING) {
                throw new BadRequestException("Order " + o.getOrderid() + " is still waiting for approval. "
                        + "You can place a new credit order once it has been approved and paid.");
            }
            if (o.getStatus() == PaymentSettlement.CREDIT_APPROVED && o.getBalance() > 0) {
                throw new BadRequestException("You still owe KES " + o.getBalance() + " on order " + o.getOrderid()
                        + ". Pay it off before placing a new credit order.");
            }
        }

        Map<Integer, Integer> wanted = parseLines(request);
        int maxUnits = settingsService.number("retailer.max_units_per_line");

        // Lines in product-id order: every path that locks product rows does so
        // in the same order, so two orders for the same products cannot
        // deadlock each other.
        List<Integer> ids = new ArrayList<>(wanted.keySet());
        ids.sort(Comparator.naturalOrder());

        List<Product> products = new ArrayList<>();
        long total = 0;
        for (int id : ids) {
            int quantity = wanted.get(id);
            if (quantity < 1 || quantity > maxUnits) {
                throw new BadRequestException("You can order up to " + maxUnits + " of each product on credit.");
            }
            Product product = retailerProductRepository.findById(id);
            if (product == null || product.getStatus() != 1) {
                throw new BadRequestException("A product in your order is no longer available.");
            }
            Integer wholesale = product.getWholesalecost();
            if (wholesale == null || wholesale <= 0) {
                throw new BadRequestException(product.getName() + " is not sold on credit.");
            }
            products.add(product);
            total += (long) wholesale * quantity;
        }

        int limit = user.getCreditlimit() == null ? 0 : user.getCreditlimit();
        if (total > limit) {
            throw new BadRequestException("This order comes to KES " + total + ", which is more than your credit "
                    + "limit of KES " + limit + ". Remove some items or ask KilaKitu to raise your limit.");
        }
        int orderTotal = (int) total;

        Timestamp now = now();
        JSONArray productIds = new JSONArray();
        JSONArray quantities = new JSONArray();
        for (int id : ids) {
            productIds.put(String.valueOf(id));
            quantities.put(String.valueOf(wanted.get(id)));
        }
        String reference = orderReferences.nextOrderId();
        Order order = orderRepository.save(Order.builder()
                .userfk(user.getId())
                .productid(productIds.toString())
                .quantities(quantities.toString())
                // A paybill reference like any order, so the retailer can also
                // pay the balance into the paybill against this reference.
                .paybillref(orderReferences.nextPaybillRef())
                .orderdate(now)
                .orderid(reference)
                .totalcost(orderTotal)
                .amountpaid(0)
                .amountreceived(0)
                .balance(orderTotal)
                .paymenttag(PaymentSettlement.RETAILER_CREDIT)
                .status(PaymentSettlement.CREDIT_PENDING)
                .stockreserved(true)
                .stockreleased(false)
                .saleagent("retailer")
                .offer(0)
                .deliveryaddress(user.getRetailerbusiness())
                .platform("web")
                .fulfilmentstatus(FulfilmentStatus.initial().name())
                .fulfilmentupdatedat(now)
                .deliveryfee(0)
                .build());

        List<OrderDetail> details = new ArrayList<>();
        for (Product product : products) {
            details.add(OrderDetail.builder()
                    .orderfk(order.getId())
                    .productfk(product.getId())
                    .quantity(wanted.get(product.getId()))
                    .unitprice(product.getWholesalecost())
                    .build());
        }
        orderDetailRepository.saveAll(details);

        for (Product product : products) {
            int quantity = wanted.get(product.getId());
            if (productRepository.reserveStock(product.getId(), quantity) == 0) {
                // Throwing rolls the whole order back, reservations included.
                throw new BadRequestException("Only " + Math.max(product.getQuantity(), 0) + " of "
                        + product.getName() + " are in stock. Reduce the quantity and try again.");
            }
        }

        history(order, "Retailer credit order placed by " + user.getRetailerbusiness() + "; awaiting approval",
                "retailer");
        log.info("Retailer credit order {} placed by user {} for KES {}", reference, user.getId(), orderTotal);
        paymentSettlement.alertStaff("KilaKitu: retailer credit order " + reference + " from "
                + user.getRetailerbusiness() + " for KES " + orderTotal + " is waiting for approval.");
        return orderView(orderRepository.findById(order.getId()), new HashMap<>());
    }

    @Transactional(readOnly = true)
    public List<RetailerDtos.Order> myOrders(User actor) {
        Map<Integer, User> users = new HashMap<>();
        List<RetailerDtos.Order> out = new ArrayList<>();
        for (Order o : retailerOrderRepository.findCreditOrdersByUser(actor.getId())) {
            out.add(orderView(o, users));
        }
        return out;
    }

    /**
     * Starts an M-Pesa prompt for part or all of what is owed on an approved
     * credit order. The money is counted only when Safaricom confirms it, by the
     * same callback and verification as every other payment.
     */
    @Transactional
    public RetailerDtos.PayResponse pay(User actor, int orderId, RetailerDtos.PayRequest request) {
        requireEnabled();
        Order order = retailerOrderRepository.lockById(orderId);
        if (order == null || order.getUserfk() != actor.getId() || !PaymentSettlement.isCreditOrder(order)) {
            // Same answer for "not yours" and "not there".
            throw new EntityNotFoundException("That credit order was not found");
        }
        if (Boolean.TRUE.equals(order.getStockreleased()) || order.getStatus() == PaymentSettlement.PAYMENT_FAILED) {
            throw new BadRequestException("This order was cancelled; there is nothing to pay.");
        }
        if (order.getStatus() == PaymentSettlement.CREDIT_PENDING) {
            throw new BadRequestException("This order has not been approved yet.");
        }
        if (order.getStatus() == PaymentSettlement.PAYMENT_RECEIVED || order.getBalance() <= 0) {
            throw new BadRequestException("This order is already paid in full.");
        }
        int amount = request == null || request.amount() == null ? 0 : request.amount();
        if (amount < 1 || amount > order.getBalance()) {
            throw new BadRequestException("Enter an amount between KES 1 and KES " + order.getBalance() + ".");
        }
        Payment latest = paymentRepository.findTopByOrderfkOrderByIdDesc(order.getId());
        if (latest != null && ("pending".equalsIgnoreCase(String.valueOf(latest.getPaymentstatus()))
                || MpesaServiceImpl.UNCONFIRMED_PUSH.equalsIgnoreCase(String.valueOf(latest.getPaymentstatus())))) {
            throw new BadRequestException("A payment prompt for this order is already on its way. Complete or "
                    + "cancel it on your phone, then try again in a few minutes.");
        }
        String phone = request == null || request.phone() == null || request.phone().isBlank()
                ? actor.getPhone() : request.phone();
        String msisdn = normalizeKenyanPhone(phone);

        ExpressRequest express = new ExpressRequest();
        express.setUserid(actor.getId());
        express.setOrderid(order.getId());
        express.setUserphone(msisdn);
        express.setAmount(amount);
        express.setTxnId(order.getPaybillref());
        express.setPaymenttag("pay");
        express.setPaymentreceipt(order.getOrderid());
        express.setPlatform("web");
        history(order, "Repayment prompt for KES " + amount + " requested", "retailer");

        afterCommit(() -> mpesaPushExecutor.execute(() -> {
            try {
                mpesaService.express(express);
            } catch (RuntimeException e) {
                log.error("Could not start the repayment prompt for credit order {}", order.getOrderid(), e);
            }
        }));
        return new RetailerDtos.PayResponse("Check your phone (" + mask(msisdn) + ") for the M-Pesa prompt of KES "
                + amount + ".", order.getId());
    }

    // --------------------------------------------------------------------- staff

    @Transactional(readOnly = true)
    public List<RetailerDtos.RetailerRow> listRetailers(String status) {
        List<User> users;
        if (status == null || status.isBlank()) {
            users = retailerRepository.findAllRetailers();
        } else {
            users = retailerRepository.findAllByRetailerStatus(parseStatus(status));
        }
        List<RetailerDtos.RetailerRow> rows = new ArrayList<>();
        for (User u : users) {
            rows.add(row(u));
        }
        return rows;
    }

    @Transactional
    public RetailerDtos.RetailerRow approveRetailer(int userId, RetailerDtos.LimitRequest request, User staff) {
        User user = lockRetailer(userId);
        if (APPROVED.equals(user.getRetailerstatus())) {
            throw new BadRequestException("This retailer is already approved.");
        }
        int limit = request == null || request.creditLimit() == null
                ? settingsService.number("retailer.default_credit_limit")
                : validLimit(request.creditLimit());
        retailerRepository.approve(userId, limit, now(), staff.getEmail());
        log.info("Retailer {} approved by {} with limit {}", userId, staff.getEmail(), limit);
        User approved = reload(userId);
        afterCommit(() -> java.util.concurrent.CompletableFuture.runAsync(() -> smsService.sendSms(approved.getPhone(), "KilaKitu: " + approved.getRetailerbusiness()
                + " is approved as a retailer with KES " + limit + " credit. Sign in and open Retailer to order.")));
        return row(approved);
    }

    @Transactional
    public RetailerDtos.RetailerRow rejectRetailer(int userId, RetailerDtos.NoteRequest request, User staff) {
        User user = lockRetailer(userId);
        if (!PENDING.equals(user.getRetailerstatus())) {
            throw new BadRequestException("Only a pending application can be rejected. Suspend an approved retailer instead.");
        }
        retailerRepository.setStatus(userId, REJECTED, note(request));
        log.info("Retailer application {} rejected by {}", userId, staff.getEmail());
        return row(reload(userId));
    }

    @Transactional
    public RetailerDtos.RetailerRow suspendRetailer(int userId, RetailerDtos.NoteRequest request, User staff) {
        User user = lockRetailer(userId);
        if (!APPROVED.equals(user.getRetailerstatus())) {
            throw new BadRequestException("Only an approved retailer can be suspended.");
        }
        // Existing credit orders are untouched: what is owed is still owed, and
        // goods already approved can still be shipped. Suspension only stops new ones.
        retailerRepository.setStatus(userId, SUSPENDED, note(request));
        log.info("Retailer {} suspended by {}", userId, staff.getEmail());
        return row(reload(userId));
    }

    @Transactional
    public RetailerDtos.RetailerRow setLimit(int userId, RetailerDtos.LimitRequest request, User staff) {
        lockRetailer(userId);
        int limit = validLimit(request == null ? null : request.creditLimit());
        retailerRepository.setLimit(userId, limit);
        log.info("Retailer {} credit limit set to {} by {}", userId, limit, staff.getEmail());
        return row(reload(userId));
    }

    @Transactional(readOnly = true)
    public List<RetailerDtos.Order> listOrders(Integer status) {
        List<Order> orders = status == null
                ? retailerOrderRepository.findAllCreditOrders()
                : retailerOrderRepository.findAllCreditOrdersByStatus(status);
        Map<Integer, User> users = new HashMap<>();
        List<RetailerDtos.Order> out = new ArrayList<>();
        for (Order o : orders) {
            out.add(orderView(o, users));
        }
        return out;
    }

    @Transactional
    public RetailerDtos.Order approveOrder(int orderId, User staff) {
        Order order = lockCreditOrder(orderId);
        if (order.getStatus() != PaymentSettlement.CREDIT_PENDING || Boolean.TRUE.equals(order.getStockreleased())) {
            throw new BadRequestException("Only a credit order waiting for approval can be approved.");
        }
        User retailer = retailerRepository.lockById(order.getUserfk());
        if (retailer == null || !APPROVED.equals(retailer.getRetailerstatus())) {
            throw new BadRequestException("This retailer is no longer approved, so the order cannot be approved. "
                    + "Reject it to release its stock.");
        }
        int limit = retailer.getCreditlimit() == null ? 0 : retailer.getCreditlimit();
        if (order.getTotalcost() > limit) {
            throw new BadRequestException("This order (KES " + order.getTotalcost() + ") is above the retailer's "
                    + "current limit of KES " + limit + ". Raise the limit or reject the order.");
        }
        order.setStatus(PaymentSettlement.CREDIT_APPROVED);
        orderRepository.save(order);
        history(order, "Credit approved by " + staff.getEmail(), staff.getEmail());
        log.info("Credit order {} approved by {}", order.getOrderid(), staff.getEmail());
        String phone = retailer.getPhone();
        String text = "KilaKitu: your credit order " + order.getOrderid() + " for KES " + order.getTotalcost()
                + " is approved. We will contact you about delivery.";
        afterCommit(() -> java.util.concurrent.CompletableFuture.runAsync(() -> smsService.sendSms(phone, text)));
        return orderView(orderRepository.findById(order.getId()), new HashMap<>());
    }

    @Transactional
    public RetailerDtos.Order rejectOrder(int orderId, RetailerDtos.NoteRequest request, User staff) {
        Order order = lockCreditOrder(orderId);
        if (order.getStatus() != PaymentSettlement.CREDIT_PENDING || Boolean.TRUE.equals(order.getStockreleased())) {
            throw new BadRequestException("Only a credit order waiting for approval can be rejected. "
                    + "Use Cancel for an approved one.");
        }
        String note = note(request);
        paymentSettlement.releaseStock(order, "credit order rejected");
        order.setStatus(PaymentSettlement.PAYMENT_FAILED);
        orderRepository.save(order);
        history(order, "Credit order rejected by " + staff.getEmail() + (note.isEmpty() ? "" : ": " + note),
                staff.getEmail());
        User retailer = retailerRepository.findById(order.getUserfk());
        if (retailer != null) {
            String phone = retailer.getPhone();
            String text = "KilaKitu: your credit order " + order.getOrderid() + " was not approved"
                    + (note.isEmpty() ? "." : ": " + note);
            afterCommit(() -> java.util.concurrent.CompletableFuture.runAsync(() -> smsService.sendSms(phone, text)));
        }
        return orderView(orderRepository.findById(order.getId()), new HashMap<>());
    }

    /**
     * Cancels an approved credit order that has not left the store and has had
     * nothing paid on it. This is the only place an approved credit order can be
     * cancelled: the general order screen refuses, because there the stock would
     * go back while the order quietly dropped out of the retailer's balance.
     * Anything already dispatched, delivered or part-paid is real debt and stays owed.
     */
    @Transactional
    public RetailerDtos.Order cancelApprovedOrder(int orderId, RetailerDtos.NoteRequest request, User staff) {
        Order order = lockCreditOrder(orderId);
        if (order.getStatus() != PaymentSettlement.CREDIT_APPROVED || Boolean.TRUE.equals(order.getStockreleased())) {
            throw new BadRequestException("Only an approved credit order can be cancelled here. "
                    + "Reject a pending one instead.");
        }
        FulfilmentStatus current = FulfilmentStatus.parse(order.getFulfilmentstatus()).orElse(FulfilmentStatus.PLACED);
        if (current == FulfilmentStatus.DISPATCHED || current == FulfilmentStatus.DELIVERED
                || current == FulfilmentStatus.RETURNED || current == FulfilmentStatus.CANCELLED) {
            throw new BadRequestException("This order is already " + current.label().toLowerCase(java.util.Locale.ROOT)
                    + ", so it cannot be cancelled. The retailer still owes KES " + Math.max(order.getBalance(), 0) + ".");
        }
        if (order.getBalance() < order.getTotalcost()) {
            throw new BadRequestException("KES " + (order.getTotalcost() - order.getBalance()) + " has already been "
                    + "paid on this order, so it cannot be cancelled here. Settle the refund with the retailer first.");
        }
        String note = note(request);
        if (note.isEmpty()) {
            throw new BadRequestException("Give a reason for cancelling this credit order.");
        }
        paymentSettlement.releaseStock(order, "approved credit order cancelled");
        order.setStatus(PaymentSettlement.PAYMENT_FAILED);
        order.setFulfilmentstatus(FulfilmentStatus.CANCELLED.name());
        order.setFulfilmentupdatedat(now());
        order.setFulfilmentnote(note);
        orderRepository.save(order);
        history(order, "Approved credit order cancelled by " + staff.getEmail() + ": " + note, staff.getEmail());
        log.info("Approved credit order {} cancelled by {}", order.getOrderid(), staff.getEmail());
        User retailer = retailerRepository.findById(order.getUserfk());
        if (retailer != null) {
            String phone = retailer.getPhone();
            String text = "KilaKitu: your credit order " + order.getOrderid() + " has been cancelled: " + note
                    + ". Nothing is owed on it.";
            afterCommit(() -> java.util.concurrent.CompletableFuture.runAsync(() -> smsService.sendSms(phone, text)));
        }
        return orderView(orderRepository.findById(order.getId()), new HashMap<>());
    }

    @Transactional(readOnly = true)
    public List<RetailerDtos.WholesaleRow> wholesaleProducts() {
        List<RetailerDtos.WholesaleRow> rows = new ArrayList<>();
        for (Product p : retailerProductRepository.findAllLive()) {
            rows.add(wholesaleRow(p));
        }
        return rows;
    }

    @Transactional
    public RetailerDtos.WholesaleRow setWholesale(int productId, RetailerDtos.WholesaleRequest request, User staff) {
        Product product = retailerProductRepository.findById(productId);
        if (product == null || product.getStatus() == -1) {
            throw new EntityNotFoundException("The product does not exist");
        }
        Integer cost = request == null ? null : request.wholesaleCost();
        if (cost == null) {
            retailerProductRepository.clearWholesaleCost(productId);
            log.info("Wholesale price removed from product {} by {}", productId, staff.getEmail());
        } else {
            int retail = CheckoutPricing.unitPrice(product.getCost(), product.getDiscount());
            if (cost < 1 || cost > retail) {
                throw new BadRequestException("The wholesale price must be between KES 1 and the retail price "
                        + "(KES " + retail + ").");
            }
            retailerProductRepository.setWholesaleCost(productId, cost);
            log.info("Wholesale price of product {} set to {} by {}", productId, cost, staff.getEmail());
        }
        return wholesaleRow(retailerProductRepository.findById(productId));
    }

    // ------------------------------------------------------------------- helpers

    private void requireEnabled() {
        if (!settingsService.flag("retailer.enabled")) {
            throw new BadRequestException("The retailer programme is closed at the moment.");
        }
    }

    private void requireApproved(User user) {
        if (user == null || !APPROVED.equals(user.getRetailerstatus())) {
            throw new AccessDeniedException("Only approved retailers can do this");
        }
    }

    private User reload(int userId) {
        User user = retailerRepository.findById(userId);
        if (user == null) {
            throw new EntityNotFoundException("The account does not exist");
        }
        return user;
    }

    private User lockRetailer(int userId) {
        User user = retailerRepository.lockById(userId);
        if (user == null || user.getRetailerstatus() == null) {
            throw new EntityNotFoundException("That retailer does not exist");
        }
        return user;
    }

    private Order lockCreditOrder(int orderId) {
        Order order = retailerOrderRepository.lockById(orderId);
        if (order == null || !PaymentSettlement.isCreditOrder(order)) {
            throw new EntityNotFoundException("That credit order does not exist");
        }
        return order;
    }

    private Map<Integer, Integer> parseLines(RetailerDtos.PlaceOrderRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new BadRequestException("Your order is empty.");
        }
        if (request.items().size() > MAX_LINES) {
            throw new BadRequestException("An order can have at most " + MAX_LINES + " products.");
        }
        Map<Integer, Integer> wanted = new LinkedHashMap<>();
        for (RetailerDtos.LineRequest line : request.items()) {
            if (line == null || line.productId() == null || line.quantity() == null || line.quantity() < 1) {
                throw new BadRequestException("Every item needs a product and a quantity of at least 1.");
            }
            // addExact: two huge lines must not wrap round to a negative
            // quantity, which would slip past the limits and ADD stock.
            try {
                wanted.merge(line.productId(), line.quantity(), Math::addExact);
            } catch (ArithmeticException tooMany) {
                throw new BadRequestException("That quantity is too large.");
            }
        }
        return wanted;
    }

    private int validLimit(Integer limit) {
        if (limit == null || limit < 0 || limit > MAX_CREDIT_LIMIT) {
            throw new BadRequestException("The credit limit must be between KES 0 and KES " + MAX_CREDIT_LIMIT + ".");
        }
        return limit;
    }

    private String parseStatus(String status) {
        String s = status.trim().toUpperCase(Locale.ROOT);
        if (!List.of(PENDING, APPROVED, REJECTED, SUSPENDED).contains(s)) {
            throw new BadRequestException("Unknown retailer status: " + status);
        }
        return s;
    }

    private static String note(RetailerDtos.NoteRequest request) {
        String note = request == null || request.note() == null ? "" : request.note().trim();
        return note.length() > 255 ? note.substring(0, 255) : note;
    }

    private RetailerDtos.Account accountView(User user) {
        boolean enabled = settingsService.flag("retailer.enabled");
        int limit = user.getCreditlimit() == null ? 0 : user.getCreditlimit();
        int outstanding = 0;
        int pending = 0;
        if (user.getRetailerstatus() != null) {
            for (Order o : retailerOrderRepository.findOpenCreditOrders(user.getId())) {
                if (o.getStatus() == PaymentSettlement.CREDIT_APPROVED) {
                    outstanding += Math.max(o.getBalance(), 0);
                } else if (o.getStatus() == PaymentSettlement.CREDIT_PENDING) {
                    pending += o.getTotalcost();
                }
            }
        }
        int available = APPROVED.equals(user.getRetailerstatus()) ? Math.max(limit - outstanding - pending, 0) : 0;
        return new RetailerDtos.Account(enabled, user.getRetailerstatus(), user.getRetailerbusiness(), user.getName(),
                user.getPhone(), limit, outstanding, pending, available, user.getRetailerappliedat(),
                user.getRetailerapprovedat(), user.getRetailernote(),
                settingsService.number("retailer.max_units_per_line"));
    }

    private RetailerDtos.RetailerRow row(User u) {
        int outstanding = 0;
        for (Order o : retailerOrderRepository.findOpenCreditOrders(u.getId())) {
            if (o.getStatus() == PaymentSettlement.CREDIT_APPROVED) {
                outstanding += Math.max(o.getBalance(), 0);
            }
        }
        return new RetailerDtos.RetailerRow(u.getId(), u.getName(), u.getEmail(), u.getPhone(),
                u.getRetailerbusiness(), u.getRetailerstatus(), u.getCreditlimit() == null ? 0 : u.getCreditlimit(),
                outstanding, u.getRetailerappliedat(), u.getRetailerapprovedat(), u.getRetailerapprovedby(),
                u.getRetailernote());
    }

    private RetailerDtos.WholesaleRow wholesaleRow(Product p) {
        return new RetailerDtos.WholesaleRow(p.getId(), p.getName(), p.getCategory(), p.getCost(), p.getDiscount(),
                Math.max(p.getQuantity(), 0), p.getWholesalecost());
    }

    private RetailerDtos.Order orderView(Order o, Map<Integer, User> users) {
        List<RetailerDtos.OrderLine> lines = new ArrayList<>();
        for (OrderDetail d : orderDetailRepository.findAllByOrderfk(o.getId())) {
            int unit = d.getUnitprice() == null ? 0 : d.getUnitprice();
            String name = d.getProduct() == null ? ("Product " + d.getProductfk()) : d.getProduct().getName();
            lines.add(new RetailerDtos.OrderLine(d.getProductfk(), name, d.getQuantity(), unit, unit * d.getQuantity()));
        }
        User u = users.computeIfAbsent(o.getUserfk(), retailerRepository::findById);
        RetailerDtos.RetailerRef ref = u == null ? new RetailerDtos.RetailerRef(o.getUserfk(), null, null, null)
                : new RetailerDtos.RetailerRef(u.getId(), u.getRetailerbusiness(), u.getName(), u.getPhone());
        int received = o.getAmountreceived() == null ? 0 : o.getAmountreceived();
        return new RetailerDtos.Order(o.getId(), o.getOrderid(), o.getStatus(), label(o), o.getTotalcost(), received,
                Math.max(o.getBalance(), 0), o.getOrderdate(), o.getFulfilmentstatus(), lines, ref);
    }

    private static String label(Order o) {
        if (Boolean.TRUE.equals(o.getStockreleased()) || o.getStatus() == PaymentSettlement.PAYMENT_FAILED) {
            return "CANCELLED";
        }
        return switch (o.getStatus()) {
            case PaymentSettlement.CREDIT_PENDING -> "PENDING_APPROVAL";
            case PaymentSettlement.CREDIT_APPROVED -> "APPROVED";
            case PaymentSettlement.PAYMENT_RECEIVED -> "PAID";
            default -> "CANCELLED";
        };
    }

    private void history(Order order, String note, String actor) {
        String status = order.getFulfilmentstatus() == null ? "PLACED" : order.getFulfilmentstatus();
        orderStatusHistoryRepository.save(OrderStatusHistory.builder()
                .orderfk(order.getId())
                .fromstatus(status)
                .tostatus(status)
                .note(note.length() > 500 ? note.substring(0, 500) : note)
                .changedby(actor)
                .changedat(now())
                .build());
    }

    private static Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    private static String mask(String msisdn) {
        return msisdn.length() <= 4 ? msisdn : "***" + msisdn.substring(msisdn.length() - 4);
    }

    /** Same rules as checkout (OrderServiceImpl#normalizeKenyanPhone). */
    static String normalizeKenyanPhone(String phone) {
        if (phone == null) {
            throw new BadRequestException("A phone number is required");
        }
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.matches("0[17]\\d{8}")) {
            return "254" + digits.substring(1);
        }
        if (digits.matches("[17]\\d{8}")) {
            return "254" + digits;
        }
        if (digits.matches("254[17]\\d{8}")) {
            return digits;
        }
        throw new BadRequestException("Enter a valid Kenyan mobile number");
    }

    /** Runs after the surrounding transaction commits; immediately when there is none. */
    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        action.run();
                    } catch (RuntimeException e) {
                        log.error("After-commit action failed", e);
                    }
                }
            });
        } else {
            action.run();
        }
    }
}
