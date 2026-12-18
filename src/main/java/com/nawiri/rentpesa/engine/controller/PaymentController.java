package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.Payment;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The payments list behind the admin's Payments screen.
 *
 * That screen has been calling /api/rentpesa/v2/payment/findAll since the
 * RentPesa days - a path this engine has never served - so it has always come
 * back empty. This is the endpoint it should have been calling.
 *
 * A payment record carries an amount, a phone number and an M-Pesa receipt, so
 * who may see which rows is decided here rather than by which screen asks:
 * staff see everything, a customer sees only their own, and "their own" is
 * taken from their token, never from the id in the request.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/payment")
public class PaymentController {

    private final PaymentRepository paymentRepository;

    /** Every payment, newest first. Staff only. */
    @GetMapping("/findAll")
    public ResponseEntity<List<Payment>> findAll(Authentication authentication) {
        User actor = actor(authentication);
        if (!isStaff(actor)) {
            // A customer asking for everyone's payments is not a mistake worth
            // quietly narrowing - it is answered with a refusal.
            throw new AccessDeniedException("Only staff can see all payments");
        }
        return ResponseEntity.ok(paymentRepository.findTop500ByOrderByIdDesc());
    }

    /**
     * One customer's payments. Staff may ask for anybody; a customer is given
     * their own regardless of the id they send, so changing the number in the
     * request does not read somebody else's payment history.
     */
    @GetMapping("/findAllById")
    public ResponseEntity<List<Payment>> findAllById(Authentication authentication,
                                                     @RequestParam("id") int id) {
        User actor = actor(authentication);
        int subject = isStaff(actor) ? id : actor.getId();
        if (!isStaff(actor) && id != actor.getId()) {
            log.warn("User {} asked for payments belonging to {}; served their own instead",
                     actor.getId(), id);
        }
        return ResponseEntity.ok(paymentRepository.findTop500ByUserfkOrderByIdDesc(subject));
    }

    private boolean isStaff(User user) {
        return user.getRole() == Role.ADMIN || user.getRole() == Role.MANAGER;
    }

    private User actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }
}
