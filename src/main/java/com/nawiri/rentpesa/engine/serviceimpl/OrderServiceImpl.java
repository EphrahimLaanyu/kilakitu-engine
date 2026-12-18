package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.AdminOrderEvent;
import com.nawiri.rentpesa.engine.dto.RegisterRequest;
import com.nawiri.rentpesa.engine.dto.RegisterResponse;
import com.nawiri.rentpesa.engine.dto.FulfilmentStatus;
import com.nawiri.rentpesa.engine.dto.OrderTracking;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.dto.mpesa.ExpressRequest;
import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.DeliveryConfirmation;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ReferenceRepairRepository;
import com.nawiri.rentpesa.engine.repository.OrderStatusHistoryRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import com.nawiri.rentpesa.engine.service.PricedLine;
import com.nawiri.rentpesa.engine.service.DeliveryZoneService;
import com.nawiri.rentpesa.engine.service.OrderService;
import com.nawiri.rentpesa.engine.service.OrderReferences;
import com.nawiri.rentpesa.engine.utils.Common;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.json.JSONArray;
import org.json.JSONException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderServiceImpl implements OrderService {
    private final OrderRepository orderRepository;
    private final OrderDetailRepository orderDetailRepository;
    private final OrderStatusHistoryRepository orderStatusHistoryRepository;
    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final MpesaServiceImpl mpesaService;
    private final PasswordEncoder passwordEncoder;
    private final SmsServiceImpl smsService;
    private final DeliveryZoneService deliveryZoneService;
    private final PaymentSettlement paymentSettlement;
    private final OrderReferences orderReferences;
    private final ReferenceRepairRepository referenceRepairRepository;
    private final CheckoutPricing checkoutPricing;
    private final SettingsService settingsService;
    private final DealService dealService;
    private final PromoService promoService;
    private final DeliveryConfirmation deliveryConfirmation;
    private final OrderEventPublisher orderEventPublisher;

    /**
     * STK pushes run here, not on the shared common pool (see AsyncConfig): a
     * burst of checkouts must not queue prompts behind each other and behind
     * every SMS until the orders expire.
     */
    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.beans.factory.annotation.Qualifier("mpesaPushExecutor")
    private java.util.concurrent.Executor mpesaPushExecutor;

    /** Most units of one product in a single online order. */
    @Value("${app.checkout.max-quantity-per-item:10}")
    private int maxQuantityPerItem;

    /** Unpaid M-Pesa orders one customer may hold at once (each reserves stock). */
    @Value("${app.checkout.max-open-unpaid:3}")
    private int maxOpenUnpaid;

    /** Undelivered pay-on-delivery orders one customer may hold at once. */
    @Value("${app.checkout.max-open-cash:2}")
    private int maxOpenCash;

    @Value("${upload.path}")
    private String UPLOAD_PATH;

    @Override
    public List<Order> findAll() {
        // Every order carries its customer, its lines and each line's product.
        // Fetching the whole table was fine at a few hundred orders and is a
        // way to run the engine out of memory at a hundred thousand. The admin
        // table pages through /order/items; this is the unpaged fallback.
        List<Order> all = unpagedFallback();
        if (all != null) {
            return all;
        }
        return orderRepository.findAll();
//        return orderRepository.findAllByOrderByIdAsc(1);
    }

    @Override
    public List<Order> findAllByStatus(int status) {
        return orderRepository.findAllByStatus(status);
    }

    @Override
    public List<Order> findAllByUserId(int id) {
        return orderRepository.findAllByUserfk(id);
    }

    @Override
    public List<Order> findAllByUserIdAndStatus(int id, int status) {
        return orderRepository.findAllByUserfkAndStatusNotOrderByIdDesc(id, status);
    }

    @Override
    public Page<Order> findAll(Pageable pageable) {
        log.info("one ==============");
        //Common.sendSms("OTP","+254717729123");
        log.info("two ==============");
//        List<Order> o = orderRepository.findAll();
//
//        for (Order oo : o){
//            log.info("oo ===> {}", oo.getProductid());
//            try {
//                // Parse the string into a JSONArray
//                JSONArray jsonArray = new JSONArray(oo.getProductid());
//
//                // Loop through the JSONArray
//                for (int i = 0; i < jsonArray.length(); i++) {
//                    // Get each element
//                    String element = jsonArray.getString(i);
//                    int elem = Integer.parseInt(element);
//                    // Print the element or process it as needed
//                    log.info("element = {}", element);
////                    Product product = productRepository.findById(elem);
////                    if (product != null){
////                        int e = elem-1;
////                        product.setQuantity(e);
////                        productRepository.save(product);
////                    }
//                }
//            } catch (JSONException e) {
//                log.error("error = {}", e.getLocalizedMessage());
//                // Handle the exception if the JSON parsing fails
//                e.printStackTrace();
//            }
//        }
        return orderRepository.findAll(pageable);
    }

    @Override
    public Page<Order> findItem(String search, Pageable pageable) {
        return  orderRepository.findByOrderidIgnoreCase(search, pageable);
    }

    @Override
    public List<Order> findAllById(int id) {
        Order order = orderRepository.findById(id);
        return order == null ? List.of() : List.of(order);
    }

    /**
     * Order placed by a signed-in shopper.
     *
     * This used to parse raw product ids and build an M-Pesa request it then
     * threw away, so an order could be created that never prompted anyone to
     * pay. It now runs the same validated path as every other order, with the
     * account taken from the caller rather than from a typed phone number.
     */
    @Override
    @Transactional
    public Order save(int userid, String[] productId, String paybillRef, int totalcost, int amountpaid, int balance,
                      String tag, int status, String platform, String promoCode) {
        User user = userRepository.findById(userid)
                .orElseThrow(() -> new EntityNotFoundException("The user does not exist"));

        if ("Pay on delivery".equalsIgnoreCase(tag)) {
            return saveIncognitoCash(user.getPhone(), productId, totalcost, amountpaid, balance, tag, status,
                    "0", "Nil", null, platform, userid, promoCode);
        }

        return saveIncognito(user.getPhone(), productId, totalcost, amountpaid, balance, tag, status,
                "0", 0, "Nil", null, platform, userid, promoCode);
    }

    @Override
    @Transactional
    public Order saveIncognito(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag,
                               int status, String saleAgent, int offer, String deliveryAddress, String deliveryZoneCode,
                               String platform, Integer authenticatedUserId, String promoCode) {
        String msisdn = normalizeKenyanPhone(phone);
        boolean cash = PaymentSettlement.initialStatus(tag) == PaymentSettlement.PAY_ON_DELIVERY;
        if (cash) {
            requirePayOnDeliveryOpen();
        }
        User user = resolveCustomer(msisdn, authenticatedUserId);
        guardCheckout(user, tag, authenticatedUserId);
        String paybillRef = orderReferences.nextPaybillRef();

        List<CartLine> cart = parseCart(productId);
        Checkout checkout = price(cart, tag, amountpaid, deliveryZoneCode, promoCode, user, cash);
        CheckoutPricing.Amounts amounts = checkout.amounts();
        int userid = user.getId();

        String orderId = orderReferences.nextOrderId();
        Order order = Order.builder()
                .userfk(userid)
                .productid(productIdsJson(cart))
                .quantities(quantitiesJson(cart))
                .paybillref(paybillRef)
                .orderdate(checkout.now())
                .orderid(orderId)
                .totalcost(amounts.total())
                // amountpaid is what the customer is asked to pay now; nothing
                // counts as received until Safaricom confirms it.
                .amountpaid(amounts.paid())
                .amountreceived(0)
                .balance(amounts.total())
                .paymenttag(tag)
                // Never the client's value: a checkout claiming status 4 used to
                // look paid before any money arrived.
                .status(PaymentSettlement.initialStatus(tag))
                .stockreserved(true)
                .saleagent(saleAgent)
                .offer(offer)
                .deliveryaddress(deliveryAddress)
                .platform(platform)
                .fulfilmentstatus(FulfilmentStatus.initial().name())
                .fulfilmentupdatedat(checkout.now())
                .stockreleased(false)
                .deliveryzone(checkout.zone() == null ? null : checkout.zone().getCode())
                .deliveryfee(checkout.deliveryFee())
                .promocode(checkout.promo() == null ? null : checkout.promo().promo().getCode())
                .promodiscount(checkout.promo() == null ? 0 : checkout.promo().discount())
                .build();
        Order o = orderRepository.save(order);
        finish(o, checkout, user);
        afterCommit(() -> orderEventPublisher.publishAdminEvent(o, AdminOrderEvent.CREATED));

        if ("Mpesa".equalsIgnoreCase(tag) || "Deposit".equalsIgnoreCase(tag) || isInstalmentPlan(tag)){
            ExpressRequest expressRequest = new ExpressRequest();
            expressRequest.setUserid(userid);
            expressRequest.setOrderid(o.getId());
            expressRequest.setUserphone(msisdn);
            expressRequest.setAmount(amounts.paid());
            expressRequest.setTxnId(paybillRef);
            expressRequest.setPaymenttag("pay");
            expressRequest.setPaymentreceipt(orderId);
            expressRequest.setPlatform(platform);

            // Only after the order and its stock reservation are committed: a
            // prompt for an order that then rolled back would take money for
            // nothing.
            afterCommit(() -> {
                mpesaPushExecutor.execute(() -> {
                    try {
                        mpesaService.express(expressRequest);
                    } catch (RuntimeException exception) {
                        log.error("Could not initiate M-Pesa payment for order {}", orderId, exception);
                    }
                });
                CompletableFuture.runAsync(() ->
                        smsService.sendSms(msisdn, "We have received your order. Thank you for shopping with KilaKitu."));
            });
        }

        return o;
    }

    @Override
    @Transactional
    public Order saveIncognitoCash(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag,
                               int status, String saleAgent, String deliveryAddress, String deliveryZoneCode,
                               String platform, Integer authenticatedUserId, String promoCode) {
        String msisdn = normalizeKenyanPhone(phone);
        requirePayOnDeliveryOpen();
        User user = resolveCustomer(msisdn, authenticatedUserId);
        guardCheckout(user, "Pay on delivery", authenticatedUserId);
        List<CartLine> cart = parseCart(productId);
        Checkout checkout = price(cart, CheckoutPricing.PAY_ON_DELIVERY, 0, deliveryZoneCode, promoCode, user, true);
        CheckoutPricing.Amounts amounts = checkout.amounts();

        String orderId = orderReferences.nextOrderId();
        Order order = Order.builder()
                .userfk(user.getId())
                .productid(productIdsJson(cart))
                .quantities(quantitiesJson(cart))
                .paybillref("Nil")
                .orderdate(checkout.now())
                .orderid(orderId)
                .totalcost(amounts.total())
                .amountpaid(amounts.paid())
                .amountreceived(0)
                .balance(amounts.balance())
                .paymenttag("Pay on delivery")
                .status(PaymentSettlement.PAY_ON_DELIVERY)
                .stockreserved(true)
                .saleagent(saleAgent)
                .deliveryaddress(deliveryAddress)
                .platform(platform)
                .fulfilmentstatus(FulfilmentStatus.initial().name())
                .fulfilmentupdatedat(checkout.now())
                .stockreleased(false)
                .deliveryzone(checkout.zone() == null ? null : checkout.zone().getCode())
                .deliveryfee(checkout.deliveryFee())
                .promocode(checkout.promo() == null ? null : checkout.promo().promo().getCode())
                .promodiscount(checkout.promo() == null ? 0 : checkout.promo().discount())
                .build();
        Order o = orderRepository.save(order);

        // A pay-on-delivery order is never "paid", so the M-Pesa success path that
        // normally decrements stock never runs for it. Reserve here instead, or the
        // same last unit can be sold to an unlimited number of customers.
        finish(o, checkout, user);
        afterCommit(() -> orderEventPublisher.publishAdminEvent(o, AdminOrderEvent.CREATED));

        afterCommit(() -> CompletableFuture.runAsync(() -> smsService.sendSms(msisdn,
                "Order " + o.getOrderid() + " received. You will pay KES " + amounts.total()
                        + " on delivery. Thank you for shopping with KilaKitu.")));

        return o;
    }

    // The pre-promo signatures, kept for callers that have no code to pass. Declared
    // here (not only as interface defaults) so a call through the proxy is
    // transactional: a default method runs on the target and would bypass it.

    @Override
    @Transactional
    public Order save(int userid, String[] productId, String paybillRef, int totalcost, int amountpaid, int balance,
                      String tag, int status, String platform) {
        return save(userid, productId, paybillRef, totalcost, amountpaid, balance, tag, status, platform, null);
    }

    @Override
    @Transactional
    public Order saveIncognito(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag,
                               int status, String saleAgent, int offer, String deliveryAddress, String deliveryZoneCode,
                               String platform, Integer authenticatedUserId) {
        return saveIncognito(phone, productId, totalcost, amountpaid, balance, tag, status, saleAgent, offer,
                deliveryAddress, deliveryZoneCode, platform, authenticatedUserId, null);
    }

    @Override
    @Transactional
    public Order saveIncognitoCash(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag,
                                   int status, String saleAgent, String deliveryAddress, String deliveryZoneCode,
                                   String platform, Integer authenticatedUserId) {
        return saveIncognitoCash(phone, productId, totalcost, amountpaid, balance, tag, status, saleAgent,
                deliveryAddress, deliveryZoneCode, platform, authenticatedUserId, null);
    }

    /** A checkout as the server priced it: lines, deals, promo, delivery and what is due. */
    private record Checkout(List<PricedLine> lines, DeliveryZone zone, int deliveryFee,
                            CheckoutPricing.Amounts amounts, PromoService.Quote promo, Timestamp now) {}

    /**
     * Prices the cart. Every figure comes from the database at this moment:
     * the catalogue price, a deal live right now, the promo code's rules and the
     * zone's delivery fee. Nothing the client sent about money is used except
     * the deposit amount, which CheckoutPricing bounds.
     */
    private Checkout price(List<CartLine> cart, String tag, int requestedAmount, String zoneCode, String promoCode,
                           User user, boolean cash) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        List<PricedLine> lines = dealService.price(cart.stream()
                .map(line -> Map.entry(line.product(), line.quantity())).toList(), now);
        int itemsTotal = checkoutPricing.itemsTotal(lines.stream()
                .map(line -> new CheckoutPricing.Line(line.unitPrice(), 0, line.quantity())).toList());
        PromoService.Quote quote = promoService.quote(promoCode, lines, user.getId(), now);
        int goods = quote == null ? itemsTotal : quote.itemsAfterDiscount();
        DeliveryZone zone = deliveryZoneService.resolve(zoneCode);
        if (cash) {
            requirePayOnDeliveryInZone(zone);
        }
        int deliveryFee = deliveryZoneService.feeFor(zone, goods);
        CheckoutPricing.Amounts amounts = checkoutPricing.amounts(goods, tag, requestedAmount, deliveryFee);
        return new Checkout(lines, zone, deliveryFee, amounts, quote, now);
    }

    /**
     * Writes the order lines and takes what the order needs, in the one lock
     * order every path uses: stock (by product id), then deal units, then the
     * promo use. Any refusal throws and the whole order rolls back.
     */
    private void finish(Order o, Checkout checkout, User user) {
        List<OrderDetail> detailList = new ArrayList<>();
        for (PricedLine line : checkout.lines()) {
            detailList.add(OrderDetail.builder()
                    .orderfk(o.getId())
                    .productfk(line.product().getId())
                    .quantity(line.quantity())
                    // The price charged, so a later price change or the end of
                    // a deal never changes what this order shows or owes.
                    .unitprice(line.unitPrice())
                    .dealfk(line.dealId())
                    .build());
        }
        orderDetailRepository.saveAll(detailList);
        recordStatusChange(o, null, FulfilmentStatus.initial(), "Order placed by customer", "system");

        // Prepaid orders take their stock now, not when payment lands. Otherwise
        // two customers could both pay for the last unit. An unpaid order gives
        // it back when its payment fails or it expires (PaymentReconciler).
        reserveStock(checkout.lines().stream().map(line -> new CartLine(line.product(), line.quantity())).toList(),
                o.getOrderid());
        dealService.claim(checkout.lines(), checkout.now());
        promoService.redeem(checkout.promo(), o, user.getId(), checkout.now());
    }

    private static String productIdsJson(List<CartLine> cart) {
        JSONArray ids = new JSONArray();
        cart.forEach(line -> ids.put(String.valueOf(line.product().getId())));
        return ids.toString();
    }

    private static String quantitiesJson(List<CartLine> cart) {
        JSONArray quantities = new JSONArray();
        cart.forEach(line -> quantities.put(String.valueOf(line.quantity())));
        return quantities.toString();
    }

    /** Staff choose per delivery zone whether cash on delivery is offered there (V16). */
    private static void requirePayOnDeliveryInZone(DeliveryZone zone) {
        if (zone != null && !zone.isPayondelivery()) {
            throw new BadRequestException("Pay on delivery is not available for " + zone.getName()
                    + ". Please pay with M-Pesa.");
        }
    }

    @Override
    @Transactional
    public Order updateFulfilment(int orderId, String nextStatusValue, String note, String actor) {
        // Locked for the whole change, so a payment being settled for this order
        // at the same moment waits instead of being overwritten.
        Order order = orderRepository.findByIdForUpdate(orderId);
        if (order == null) {
            throw new EntityNotFoundException("The order does not exist");
        }

        FulfilmentStatus next = FulfilmentStatus.parse(nextStatusValue)
                .orElseThrow(() -> new BadRequestException("Unknown order status: " + nextStatusValue));
        FulfilmentStatus current = currentFulfilment(order);

        if (current == next) {
            throw new BadRequestException("This order is already marked " + next.label().toLowerCase(Locale.ROOT));
        }
        if (!current.canMoveTo(next)) {
            throw new BadRequestException("An order that is " + current.label().toLowerCase(Locale.ROOT)
                    + " cannot be marked " + next.label().toLowerCase(Locale.ROOT));
        }

        // A rider cannot mark an order delivered until the customer's delivery
        // code (or a manager's written override) has proven the handover
        // actually happened. See DeliveryConfirmation.
        if (next == FulfilmentStatus.DELIVERED && deliveryConfirmation.awaitingConfirmation(order)) {
            throw new BadRequestException("This order's delivery has not been confirmed yet. "
                    + "Enter the customer's delivery code (or use a manager override) before marking it delivered.");
        }

        // Goods must not be prepared or leave the store for an order nobody has
        // paid for. An expired M-Pesa order is marked failed and its stock is
        // put back on sale; letting staff push it on to "delivered" shipped it
        // unpaid while the shelf count still said the item was there.
        if (!next.releasesStock()) {
            int payment = order.getStatus();
            if (payment == PaymentSettlement.PAYMENT_RECEIVED && Boolean.TRUE.equals(order.getStockreleased())) {
                // Paid after it expired or was cancelled: staff were told to
                // "reinstate or refund". Reinstating takes the stock again (or
                // refuses, naming the item that has sold out meanwhile).
                paymentSettlement.reinstateStock(order);
                order = orderRepository.findById(orderId);
            } else if (Boolean.TRUE.equals(order.getStockreleased()) || payment == PaymentSettlement.PAYMENT_FAILED) {
                throw new BadRequestException("This order's payment failed or it expired, and its stock was "
                        + "released. It cannot be confirmed or shipped; ask the customer to order again.");
            }
            if (payment == PaymentSettlement.CREDIT_PENDING) {
                throw new BadRequestException("This is a retailer credit order that has not been approved yet. "
                        + "Approve it under Retailers first.");
            }
            if (payment == PaymentSettlement.AWAITING_FULL_PAYMENT || payment == PaymentSettlement.AWAITING_DEPOSIT) {
                throw new BadRequestException("This order has not been paid yet. Wait for the M-Pesa payment "
                        + "(or deposit) to be confirmed before moving it on.");
            }
        }

        // An approved retailer credit order is money the retailer owes. Cancelling
        // or returning it here would release its stock and silently drop it from
        // the retailer's outstanding balance, so it is done from Retailers instead,
        // where the balance rules are applied.
        if (next.releasesStock() && PaymentSettlement.isCreditOrder(order)
                && order.getStatus() == PaymentSettlement.CREDIT_APPROVED) {
            throw new BadRequestException("This is an approved retailer credit order. Cancel it from "
                    + "Retailers > Orders so the retailer's balance stays correct.");
        }

        String trimmedNote = note == null ? "" : note.trim();
        if (next.releasesStock() && trimmedNote.isEmpty()) {
            throw new BadRequestException("Give a reason when cancelling or returning an order");
        }

        Timestamp now = new Timestamp(System.currentTimeMillis());
        order.setFulfilmentstatus(next.name());
        order.setFulfilmentupdatedat(now);
        if (!trimmedNote.isEmpty()) {
            order.setFulfilmentnote(trimmedNote);
        }

        // Cancelling or accepting a return puts the goods back on the shelf,
        // but only once: a cancelled order that is later marked returned must
        // not credit the same stock twice.
        // Only stock this order actually took, and only once, even if a
        // payment failure or expiry is releasing it at the same moment.
        if (next.releasesStock()) {
            paymentSettlement.releaseStock(order, "order " + next.name().toLowerCase(Locale.ROOT));
            // A credit order cancelled before approval is simply over. One
            // cancelled or returned after approval keeps its status so any money
            // already received stays visible, but with its stock released it no
            // longer counts as owed (RetailerServiceImpl ignores released orders).
            if (PaymentSettlement.isCreditOrder(order) && order.getStatus() == PaymentSettlement.CREDIT_PENDING) {
                order.setStatus(PaymentSettlement.PAYMENT_FAILED);
            }
        }

        Order saved = orderRepository.save(order);
        if (next == FulfilmentStatus.DISPATCHED) {
            deliveryConfirmation.issue(saved);
        }
        recordStatusChange(saved, current, next, trimmedNote, actor);
        // After recordStatusChange, not before: trackingView() reads the status
        // history to work out which steps are "reached", so publishing early
        // would hand a tracking page a view one step behind the truth.
        // Built now, while the transaction is open; sent only once it commits, so
        // nobody is told about a status change that could still be rolled back.
        var tracking = trackingView(saved);
        afterCommit(() -> {
            orderEventPublisher.publishAdminEvent(saved);
            orderEventPublisher.publishTrackingUpdate(saved.getOrderid(), tracking);
        });
        notifyCustomer(saved, next, trimmedNote);

        log.info("Order {} moved from {} to {} by {}", saved.getOrderid(), current, next, actor);
        return saved;
    }

    @Override
    public List<OrderStatusHistory> findStatusHistory(int orderId) {
        return orderStatusHistoryRepository.findAllByOrderfkOrderByIdAsc(orderId);
    }

    @Override
    public Order findForTracking(String orderReference, String phone) {
        if (orderReference == null || orderReference.isBlank()) {
            throw new BadRequestException("Enter your order number");
        }

        String msisdn = normalizeKenyanPhone(phone);
        Order order = orderRepository.findFirstByOrderidIgnoreCase(orderReference.trim());

        // Not found under that number? It may be one V6 had to reissue.
        //
        // V6 put a unique index on the order number and, where two old orders
        // already shared one, kept the older and gave the newer a fresh
        // reference. Without this fallback the customer holding the old number
        // is told their own order does not exist, and nobody can explain why.
        // The phone check below still applies, so this widens what can be
        // found, never who can see it.
        if (order == null) {
            Integer repaired = referenceRepairRepository.orderIdForOldReference(orderReference.trim());
            if (repaired != null) {
                order = orderRepository.findById(repaired.intValue());
                if (order != null) {
                    log.info("Order {} was reached by its pre-V6 reference", order.getOrderid());
                }
            }
        }

        if (order == null) {
            throw new EntityNotFoundException("We could not find that order");
        }

        User owner = userRepository.findById(order.getUserfk()).orElse(null);
        if (owner == null || !msisdn.equals(owner.getPhone())) {
            // Deliberately the same message as "not found", so this endpoint
            // cannot be used to discover which order numbers exist.
            throw new EntityNotFoundException("We could not find that order");
        }

        return order;
    }

    @Override
    @Transactional(readOnly = true)
    public void publishTrackingUpdate(int orderId) {
        Order order = orderRepository.findById(orderId);
        if (order != null) {
            orderEventPublisher.publishTrackingUpdate(order.getOrderid(), trackingView(order));
        }
    }

    @Override
    public OrderTracking trackingView(Order order) {
        FulfilmentStatus current = currentFulfilment(order);
        List<OrderStatusHistory> history = findStatusHistory(order.getId());

        // The happy path a customer expects to walk. A cancelled or returned
        // order shows where it actually stopped instead of a fictional journey.
        List<FulfilmentStatus> journey = current.releasesStock()
                ? reachedStatuses(history, current)
                : List.of(FulfilmentStatus.PLACED, FulfilmentStatus.CONFIRMED, FulfilmentStatus.PACKED,
                        FulfilmentStatus.DISPATCHED, FulfilmentStatus.DELIVERED);

        Set<String> reached = new HashSet<>();
        Map<String, Timestamp> reachedAt = new HashMap<>();
        for (OrderStatusHistory row : history) {
            reached.add(row.getTostatus());
            reachedAt.putIfAbsent(row.getTostatus(), row.getChangedat());
        }
        reached.add(current.name());

        List<OrderTracking.Step> steps = new ArrayList<>();
        for (FulfilmentStatus status : journey) {
            steps.add(OrderTracking.Step.builder()
                    .status(status.name())
                    .label(status.label())
                    .reached(reached.contains(status.name()))
                    .current(status == current)
                    .reachedat(reachedAt.get(status.name()))
                    .build());
        }

        List<OrderTracking.Item> items = new ArrayList<>();
        for (OrderDetail detail : orderDetailRepository.findAllByOrderfk(order.getId())) {
            Product product = productRepository.findById(detail.getProductfk());
            if (product == null) {
                continue;
            }
            items.add(OrderTracking.Item.builder()
                    .productid(product.getId())
                    .name(product.getName())
                    .coverimage(product.getCoverimage())
                    .quantity(Math.max(detail.getQuantity(), 1))
                    // What it was sold at when the order recorded it (deals, V16), else today's price.
                    .unitprice(detail.getUnitprice() != null ? detail.getUnitprice()
                            : CheckoutPricing.unitPrice(product.getCost(), product.getDiscount()))
                    .build());
        }

        return OrderTracking.builder()
                .orderid(order.getOrderid())
                .status(current.name())
                .statusLabel(current.label())
                .statusMessage(current.customerMessage())
                .complete(current.isFinal())
                .note(order.getFulfilmentnote())
                .deliveryaddress(order.getDeliveryaddress())
                .paymenttag(order.getPaymenttag())
                .totalcost(order.getTotalcost())
                .deliveryfee(order.getDeliveryfee())
                .deliveryzone(order.getDeliveryzone())
                // What has actually been received, not what was asked for.
                .amountpaid(order.getAmountreceived() != null ? order.getAmountreceived()
                        : (order.getStatus() == PaymentSettlement.PAYMENT_RECEIVED ? order.getAmountpaid() : 0))
                .balance(order.getBalance())
                .orderdate(order.getOrderdate())
                .updatedat(order.getFulfilmentupdatedat())
                .awaitingDeliveryCode(order.getDeliverycodeissuedat() != null && order.getDeliveryconfirmedat() == null
                        && FulfilmentStatus.DISPATCHED.name().equals(order.getFulfilmentstatus()))
                .steps(steps)
                .items(items)
                .build();
    }

    /** The stages this order actually passed through, for an interrupted journey. */
    private List<FulfilmentStatus> reachedStatuses(List<OrderStatusHistory> history, FulfilmentStatus current) {
        List<FulfilmentStatus> statuses = new ArrayList<>();
        for (OrderStatusHistory row : history) {
            FulfilmentStatus.parse(row.getTostatus())
                    .filter(status -> !statuses.contains(status))
                    .ifPresent(statuses::add);
        }
        if (!statuses.contains(current)) {
            statuses.add(current);
        }
        return statuses;
    }

    /** The order's current stage, treating older orders with no value as newly placed. */
    private FulfilmentStatus currentFulfilment(Order order) {
        return FulfilmentStatus.parse(order.getFulfilmentstatus()).orElse(FulfilmentStatus.initial());
    }

    private void recordStatusChange(Order order, FulfilmentStatus from, FulfilmentStatus to, String note, String actor) {
        orderStatusHistoryRepository.save(OrderStatusHistory.builder()
                .orderfk(order.getId())
                .fromstatus(from == null ? null : from.name())
                .tostatus(to.name())
                .note(note == null || note.isBlank() ? null : note)
                .changedby(actor == null || actor.isBlank() ? "system" : actor)
                .changedat(new Timestamp(System.currentTimeMillis()))
                .build());
    }

    /** Tells the customer what just happened to their order. */
    private void notifyCustomer(Order order, FulfilmentStatus status, String note) {
        User customer = userRepository.findById(order.getUserfk()).orElse(null);
        if (customer == null || customer.getPhone() == null || customer.getPhone().isBlank()) {
            return;
        }

        StringBuilder message = new StringBuilder("Order ")
                .append(order.getOrderid())
                .append(": ")
                .append(status.customerMessage());

        if (status.releasesStock() && note != null && !note.isBlank()) {
            message.append(" Reason: ").append(note);
        }
        if (status == FulfilmentStatus.DISPATCHED && order.getBalance() > 0) {
            message.append(" Please have KES ").append(order.getBalance()).append(" ready.");
        }

        String phone = customer.getPhone();
        String text = message.toString();
        CompletableFuture.runAsync(() -> smsService.sendSms(phone, text))
                .exceptionally(exception -> {
                    log.error("Could not send fulfilment SMS for order {}", order.getOrderid(), exception);
                    return null;
                });
    }

    /**
     * Decrements stock for every line in a confirmed order. Called when the order
     * itself commits the stock (pay on delivery); prepaid orders are decremented
     * by {@code MpesaServiceImpl} once Safaricom confirms the payment.
     */
    /**
     * Takes the ordered stock off the shelf.
     *
     * The earlier check that the cart is servable is a courtesy to the shopper;
     * this is the one that counts. Reading a quantity, subtracting in Java and
     * saving the row let two customers checking out in the same second both
     * read the same number and both write the same smaller one, so the shop
     * cheerfully sold twenty of five. The decrement and the "is there enough"
     * test now happen in one statement, and a cart that loses the race is
     * refused rather than quietly clamped to zero.
     *
     * Throwing here rolls the whole order back, which is the point: an order
     * for stock that does not exist should not survive.
     */
    private void reserveStock(List<CartLine> cart, String orderId) {
        // Always in product-id order. Each reservation locks its product row
        // until the order commits; two carts holding the same products in
        // opposite orders, checking out at the same instant, each waited for the
        // other's lock and Postgres killed one of them with a deadlock - a 500
        // for a customer who had done nothing wrong. A single order of locking
        // makes that impossible.
        List<CartLine> ordered = new ArrayList<>(cart);
        ordered.sort(java.util.Comparator.comparingInt(line -> line.product().getId()));
        for (CartLine line : ordered) {
            int reserved = productRepository.reserveStock(line.product().getId(), line.quantity());
            if (reserved == 0) {
                log.warn("Order {} could not reserve {} of product {}; someone else took it first",
                        orderId, line.quantity(), line.product().getId());
                throw new BadRequestException(line.product().getName()
                        + " has just sold out. Please check your cart and try again.");
            }
            log.info("Order {} reserved {} of product {}", orderId, line.quantity(), line.product().getId());
        }
    }

    /**
     * Stops the cheap ways to abuse checkout now that every order reserves stock:
     *  - Lipa Mdogo Mdogo is credit. Only a signed-in customer whose application
     *    staff APPROVED may use it; anyone could previously pick it at checkout.
     *  - One phone number cannot hoard stock with a pile of orders it never pays
     *    for, or fill the shop with fake pay-on-delivery orders.
     */
    private void guardCheckout(User customer, String tag, Integer authenticatedUserId) {
        if (isInstalmentPlan(tag)) {
            if (authenticatedUserId == null || customer.getId() != authenticatedUserId) {
                throw new BadRequestException("Sign in to pay with Lipa Mdogo Mdogo");
            }
            if (customer.getLipamdogomdogo() != 2) {
                throw new BadRequestException("Lipa Mdogo Mdogo is available once your application is approved");
            }
        }
        boolean cash = "Pay on delivery".equalsIgnoreCase(tag);
        long open = cash
                ? orderRepository.countOpenCashOrders(customer.getId())
                : orderRepository.countOpenUnpaidOrders(customer.getId());
        int limit = cash ? maxOpenCash : maxOpenUnpaid;
        if (open >= limit) {
            throw new BadRequestException(cash
                    ? "You already have " + open + " pay-on-delivery orders on the way. Please wait for them to arrive, or contact us."
                    : "You have " + open + " unpaid orders waiting for M-Pesa. Complete or wait for them before starting another.");
        }
    }

    /** Staff switch pay on delivery off for a flash sale (checkout.pay_on_delivery_enabled). */
    private void requirePayOnDeliveryOpen() {
        if (!settingsService.flag("checkout.pay_on_delivery_enabled")) {
            throw new BadRequestException("Pay on delivery is not available right now. Please pay with M-Pesa.");
        }
    }

    /** Most orders any unpaged list returns. */
    private static final int MAX_UNPAGED_ORDERS = 500;

    /** The newest orders only, when a caller asks for "all" of them. */
    private List<Order> unpagedFallback() {
        long total = orderRepository.count();
        if (total <= MAX_UNPAGED_ORDERS) {
            return null;
        }
        log.warn("An unpaged order list was requested with {} orders in the shop; returning the newest {}. "
                + "Use /order/items for paging.", total, MAX_UNPAGED_ORDERS);
        return orderRepository.findAll(org.springframework.data.domain.PageRequest.of(
                0, MAX_UNPAGED_ORDERS, org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "id"))).getContent();
    }

    /** Runs the action once the current transaction commits (immediately if there is none). */
    private static void afterCommit(Runnable action) {
        AfterCommit.run(action);
    }

    private String normalizeKenyanPhone(String phone) {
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

    /**
     * Decides which account an order belongs to.
     *
     * When the shopper is signed in, the order is theirs, whatever number they
     * type for the M-Pesa prompt. People routinely pay from a second line, and
     * attributing the order to the typed number instead used to hide the order
     * from the person who actually placed and paid for it.
     *
     * Only a genuinely anonymous checkout falls back to matching on phone number.
     */
    private User resolveCustomer(String msisdn, Integer authenticatedUserId) {
        if (authenticatedUserId != null && authenticatedUserId > 0) {
            return userRepository.findById(authenticatedUserId)
                    .orElseThrow(() -> new EntityNotFoundException("The signed in account no longer exists"));
        }

        return findOrCreateCustomer(msisdn);
    }

    private User findOrCreateCustomer(String msisdn) {
        User existing = userRepository.findByPhone(msisdn);
        if (existing != null && existing.getStatus() == 1) {
            // A verified account's number typed into an anonymous checkout. Taking
            // the order would file it - and its stock hold, its prompt and its
            // place in the open-order limit - under somebody else's account;
            // anyone could fill a real customer's limit with fake orders and lock
            // them out of checkout. The owner signs in instead.
            throw new BadRequestException("This phone number has a KilaKitu account. Please sign in to order.");
        }
        if (existing != null) {
            return existing;
        }
        String temporaryPassword = Common.randomAlphabetic(10);
        User customer = User.builder()
                .name(msisdn)
                .email(msisdn)
                .phone(msisdn)
                .password(passwordEncoder.encode(temporaryPassword))
                .role(Role.USER)
                .roles(Role.USER.name())
                .otp(Common.randomAlphabetic(5))
                .paybillref(Common.randomAlphaNumeric(6))
                .status(-1)
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();
        return userRepository.save(customer);
    }

    private List<CartLine> parseCart(String[] productIds) {
        if (productIds == null || productIds.length == 0) {
            throw new BadRequestException("Your cart is empty");
        }
        List<CartLine> cart = new ArrayList<>();
        Set<Integer> productIdsSeen = new HashSet<>();
        for (String rawItem : productIds) {
            if (rawItem == null || !rawItem.matches("\\d+:\\d+")) {
                throw new BadRequestException("A cart item is invalid");
            }
            String[] item = rawItem.split(":", 2);
            int productId;
            int quantity;
            try {
                productId = Integer.parseInt(item[0]);
                quantity = Integer.parseInt(item[1]);
            } catch (NumberFormatException exception) {
                throw new BadRequestException("A cart item is invalid", exception);
            }
            if (quantity < 1) {
                throw new BadRequestException("Product quantity must be at least one");
            }
            if (quantity > maxQuantityPerItem) {
                throw new BadRequestException("You can order at most " + maxQuantityPerItem
                        + " of one item online. Contact us for larger orders.");
            }
            if (!productIdsSeen.add(productId)) {
                throw new BadRequestException("A product appears more than once in the cart");
            }
            Product product = productRepository.findById(productId);
            if (product == null || product.getStatus() != 1) {
                throw new EntityNotFoundException("A product is no longer available");
            }
            if (product.getQuantity() < quantity) {
                throw new BadRequestException(product.getName() + " does not have enough stock");
            }
            cart.add(new CartLine(product, quantity));
        }
        return cart;
    }

    private static boolean isInstalmentPlan(String paymentTag) {
        return CheckoutPricing.isInstalmentPlan(paymentTag);
    }

    private record CartLine(Product product, int quantity) {}

}
