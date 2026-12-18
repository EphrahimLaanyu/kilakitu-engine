package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.DeliveryZoneRequest;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.service.DeliveryZoneService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Delivery zones: what a shopper may choose, and what it costs.
 *
 * The read endpoint is public because the storefront needs it before anybody
 * signs in. Everything that changes a fee is staff-only and checked twice - by
 * the URL rules in SecurityConfiguration and again here, because a zone's fee
 * goes straight onto a customer's bill and one guard is one mistake away from
 * none.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/delivery")
public class DeliveryZoneController {

    private final DeliveryZoneService deliveryZoneService;

    /** The delivery options a shopper can choose from at checkout. */
    @GetMapping("/zones")
    public ResponseEntity<List<DeliveryZone>> zones() {
        return ResponseEntity.ok(deliveryZoneService.findAllActive());
    }

    /** Every zone including retired ones, for the admin screen. */
    @GetMapping("/zones/manage")
    public ResponseEntity<List<DeliveryZone>> allZones(Authentication authentication) {
        requireStaff(authentication);
        return ResponseEntity.ok(deliveryZoneService.findAllForAdmin());
    }

    @PostMapping("/zones/manage")
    public ResponseEntity<DeliveryZone> create(Authentication authentication,
                                               @RequestBody DeliveryZoneRequest request) {
        User actor = requireStaff(authentication);
        log.info("{} is creating delivery zone '{}'", actor.getEmail(), request.getCode());
        return ResponseEntity.ok(deliveryZoneService.create(request));
    }

    @PutMapping("/zones/manage/{id}")
    public ResponseEntity<DeliveryZone> update(Authentication authentication,
                                               @PathVariable int id,
                                               @RequestBody DeliveryZoneRequest request) {
        User actor = requireStaff(authentication);
        log.info("{} is updating delivery zone {}", actor.getEmail(), id);
        return ResponseEntity.ok(deliveryZoneService.update(id, request));
    }

    /** Retires a zone. Never deletes it - past orders name the zone they used. */
    @DeleteMapping("/zones/manage/{id}")
    public ResponseEntity<DeliveryZone> retire(Authentication authentication,
                                               @PathVariable int id) {
        User actor = requireStaff(authentication);
        log.info("{} is retiring delivery zone {}", actor.getEmail(), id);
        return ResponseEntity.ok(deliveryZoneService.retire(id));
    }

    private User requireStaff(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        if (user.getRole() != Role.ADMIN && user.getRole() != Role.MANAGER) {
            throw new AccessDeniedException("Only staff can change delivery zones");
        }
        return user;
    }
}
