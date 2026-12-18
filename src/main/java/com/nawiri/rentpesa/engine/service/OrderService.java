package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import com.nawiri.rentpesa.engine.dto.OrderTracking;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;

public interface OrderService {
    List<Order> findAll();
    List<Order> findAllByStatus(int status);
    List<Order> findAllByUserId(int id);
    List<Order> findAllByUserIdAndStatus(int id, int status);

    Page<Order> findAll(Pageable pageable);
    Page<Order> findItem(String search, Pageable pageable);
    List<Order> findAllById(int id);
    /** promoCode: optional; checked and applied by the server (PromoService). */
    Order save(int userid, String[] productId, String paybillref, int totalcost, int amountpaid, int balance, String tag, int status, String platform, String promoCode);

    default Order save(int userid, String[] productId, String paybillref, int totalcost, int amountpaid, int balance, String tag, int status, String platform) {
        return save(userid, productId, paybillref, totalcost, amountpaid, balance, tag, status, platform, null);
    }
    Order saveIncognito(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag, int status, String saleAgent, int offer, String deliveryaddress, String deliveryzone, String platform, Integer authenticatedUserId, String promoCode);

    default Order saveIncognito(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag, int status, String saleAgent, int offer, String deliveryaddress, String deliveryzone, String platform, Integer authenticatedUserId) {
        return saveIncognito(phone, productId, totalcost, amountpaid, balance, tag, status, saleAgent, offer, deliveryaddress, deliveryzone, platform, authenticatedUserId, null);
    }
    Order saveIncognitoCash(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag, int status, String saleAgent, String deliveryaddress, String deliveryzone, String platform, Integer authenticatedUserId, String promoCode);

    default Order saveIncognitoCash(String phone, String[] productId, int totalcost, int amountpaid, int balance, String tag, int status, String saleAgent, String deliveryaddress, String deliveryzone, String platform, Integer authenticatedUserId) {
        return saveIncognitoCash(phone, productId, totalcost, amountpaid, balance, tag, status, saleAgent, deliveryaddress, deliveryzone, platform, authenticatedUserId, null);
    }

    /**
     * Moves an order to the next stage of fulfilment, recording who did it and
     * why, notifying the customer, and returning stock when the order is
     * cancelled or returned.
     */
    Order updateFulfilment(int orderId, String nextStatus, String note, String actor);

    /** Every fulfilment transition for one order, oldest first. */
    List<OrderStatusHistory> findStatusHistory(int orderId);

    /**
     * Looks up one order for public tracking. Both the order reference and the
     * phone number must match, so an order number alone is not enough to read
     * somebody else's delivery address.
     */
    Order findForTracking(String orderReference, String phone);

    /** The customer-facing view of one order, including its progress so far. */
    OrderTracking trackingView(Order order);

    /** Pushes the order's current tracking view to anyone watching its tracking page. */
    void publishTrackingUpdate(int orderId);
}
