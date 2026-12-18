package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.AdminOrderEvent;
import com.nawiri.rentpesa.engine.dto.OrderTracking;
import com.nawiri.rentpesa.engine.entity.Order;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Pushes an order's changes to whoever's already watching it, so the admin
 * dashboard and a customer's tracking page update live instead of on the
 * next manual refresh.
 *
 * No dependency on {@link OrderService} here on purpose: {@link OrderServiceImpl}
 * and {@link DeliveryConfirmation} already depend on each other, and adding
 * this into that cycle would give Spring a bean graph it can't build.
 * Callers just build whatever view they want published (the raw entity for
 * staff, the public {@link OrderTracking} projection for customers) and hand
 * it over.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OrderEventPublisher {

    /** Everything staff are allowed to see, in full, as the entity itself. */
    public static final String ADMIN_TOPIC = "/topic/admin/orders";

    /** One customer's own order, as the public tracking page already renders it. */
    public static final String TRACKING_TOPIC_PREFIX = "/topic/tracking/";

    private final SimpMessagingTemplate messagingTemplate;

    /** Status-change notification for every connected staff dashboard. New orders use the CREATED overload below. */
    public void publishAdminEvent(Order order) {
        publishAdminEvent(order, AdminOrderEvent.STATUS_CHANGED);
    }

    /** Notifies every connected staff dashboard, tagged so a client can tell a new order (sound/toast) from a routine status update. */
    public void publishAdminEvent(Order order, String eventType) {
        try {
            messagingTemplate.convertAndSend(ADMIN_TOPIC, new AdminOrderEvent(eventType, order));
        } catch (RuntimeException broadcastFailed) {
            // A missed broadcast shouldn't fail the order change itself -
            // dashboards fall back to a manual reload.
            log.warn("Could not publish admin order event for order {}", order.getOrderid(), broadcastFailed);
        }
    }

    /** Tells whoever is tracking this specific order that its status moved on. */
    public void publishTrackingUpdate(String orderReference, OrderTracking tracking) {
        try {
            messagingTemplate.convertAndSend(TRACKING_TOPIC_PREFIX + orderReference, tracking);
        } catch (RuntimeException broadcastFailed) {
            log.warn("Could not publish tracking update for order {}", orderReference, broadcastFailed);
        }
    }
}
