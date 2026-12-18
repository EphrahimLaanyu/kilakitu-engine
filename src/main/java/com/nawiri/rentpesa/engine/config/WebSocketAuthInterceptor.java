package com.nawiri.rentpesa.engine.config;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.TokenRepository;
import com.nawiri.rentpesa.engine.security.JwtService;
import com.nawiri.rentpesa.engine.service.OrderService;
import com.nawiri.rentpesa.engine.serviceimpl.OrderEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.stereotype.Component;

/**
 * Authenticates a live-update connection and decides what it may subscribe
 * to, since none of this travels through the normal HTTP filter chain: a
 * browser's WebSocket handshake cannot carry a custom Authorization header,
 * so the token instead arrives inside the STOMP CONNECT frame itself, and
 * every SUBSCRIBE is checked here before the broker hands it a single message.
 *
 * Two trust levels, matching what each channel is allowed to reveal:
 *
 * {@link OrderEventPublisher#ADMIN_TOPIC} carries the full order entity, so
 * only a signed-in ADMIN or MANAGER may subscribe to it - the same bar the
 * REST endpoints already hold the same data behind.
 *
 * A {@code /topic/tracking/<order reference>} channel carries only the public
 * {@link com.nawiri.rentpesa.engine.dto.OrderTracking} projection, and is
 * opened to whichever of two callers can already reach the equivalent public
 * REST endpoint today: the order's own signed-in customer, or anyone at all
 * who can also prove the order's phone number (an unauthenticated customer
 * tracking their order exactly as the existing public {@code /order/track}
 * endpoint already lets them). Neither path is a new hole - both already
 * exist as an HTTP endpoint; this only reaches the same decision over STOMP
 * headers instead of query parameters.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WebSocketAuthInterceptor implements ChannelInterceptor {

    private final JwtService jwtService;
    private final UserDetailsService userDetailsService;
    private final TokenRepository tokenRepository;
    private final OrderRepository orderRepository;
    private final OrderService orderService;

    @Override
    public Message<?> preSend(@NonNull Message<?> message, @NonNull MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            return message;
        }

        if (StompCommand.CONNECT.equals(accessor.getCommand())) {
            authenticate(accessor);
        } else if (StompCommand.SUBSCRIBE.equals(accessor.getCommand())) {
            authorizeSubscription(accessor);
        } else if (StompCommand.SEND.equals(accessor.getCommand())
                || StompCommand.MESSAGE.equals(accessor.getCommand())) {
            // Live updates only flow from the server out. Without this a
            // browser could SEND straight to /topic/... and the broker would
            // pass a forged order event to every admin screen or tracker.
            throw new AccessDeniedException("Clients cannot publish on this connection");
        }

        return message;
    }

    /**
     * A connection may arrive with no token at all - that is normal for a
     * customer tracking an order by phone number rather than being signed in
     * - so a missing or bad token leaves the session anonymous rather than
     * refusing the handshake. What that anonymous session may then subscribe
     * to is decided separately, in {@link #authorizeSubscription}.
     */
    private void authenticate(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return;
        }
        String token = authHeader.substring(7);
        try {
            String email = jwtService.extractUsername(token);
            UserDetails userDetails = userDetailsService.loadUserByUsername(email);
            boolean liveAccessToken = tokenRepository.findByToken(token)
                    .map(t -> !t.isExpired() && !t.isRevoked()
                            && t.getTokentype() == com.nawiri.rentpesa.engine.entity.TokenType.BEARER)
                    .orElse(false);
            if (liveAccessToken && jwtService.isTokenValid(token, userDetails) && userDetails.isEnabled()) {
                accessor.setUser(new UsernamePasswordAuthenticationToken(
                        userDetails, null, userDetails.getAuthorities()));
            }
        } catch (Exception unreadableOrRevoked) {
            log.debug("Ignoring an unusable bearer token on a WebSocket CONNECT: {}",
                    unreadableOrRevoked.getMessage());
        }
    }

    private void authorizeSubscription(StompHeaderAccessor accessor) {
        String destination = accessor.getDestination();
        if (destination == null) {
            throw new AccessDeniedException("No destination given");
        }

        if (destination.equals(OrderEventPublisher.ADMIN_TOPIC)) {
            if (!isStaff(accessor)) {
                throw new AccessDeniedException("Admin or manager sign-in required");
            }
            return;
        }

        if (destination.startsWith(OrderEventPublisher.TRACKING_TOPIC_PREFIX)) {
            String orderReference = destination.substring(OrderEventPublisher.TRACKING_TOPIC_PREFIX.length());
            if (ownsOrder(accessor, orderReference) || provesPhoneForOrder(accessor, orderReference)) {
                return;
            }
            throw new AccessDeniedException("Not authorized to track this order");
        }

        // Anything else is not a channel this interceptor knows about. Simple
        // broker has nothing else registered, so this is a caller guessing at
        // destinations - refuse rather than silently allow an unknown topic.
        throw new AccessDeniedException("Unknown destination");
    }

    private boolean isStaff(StompHeaderAccessor accessor) {
        return accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth
                && auth.getPrincipal() instanceof User user
                && (user.getRole() == Role.ADMIN || user.getRole() == Role.MANAGER);
    }

    private boolean ownsOrder(StompHeaderAccessor accessor, String orderReference) {
        if (!(accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth)
                || !(auth.getPrincipal() instanceof User user)) {
            return false;
        }
        if (user.getRole() == Role.ADMIN || user.getRole() == Role.MANAGER) {
            // Staff can already see every order on the admin topic; letting
            // them open a tracking channel too (e.g. previewing what the
            // customer sees) costs nothing extra to allow.
            return true;
        }
        Order order = orderRepository.findFirstByOrderidIgnoreCase(orderReference);
        return order != null && order.getUserfk() == user.getId();
    }

    /**
     * The same proof the public tracking endpoint already accepts from anyone
     * signed in or not: the order reference plus the phone number on it.
     */
    private boolean provesPhoneForOrder(StompHeaderAccessor accessor, String orderReference) {
        String phone = accessor.getFirstNativeHeader("phone");
        if (phone == null || phone.isBlank()) {
            return false;
        }
        try {
            orderService.findForTracking(orderReference, phone);
            return true;
        } catch (BadRequestException notAMatch) {
            return false;
        }
    }
}
