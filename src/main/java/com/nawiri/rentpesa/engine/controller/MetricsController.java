package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.CumulativeMetrics;
import com.nawiri.rentpesa.engine.service.MetricsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.nawiri.rentpesa.engine.dto.ShopMetrics;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.ShopMetricsService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/metrics")
public class MetricsController {

    private static User staff(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }

    private static void requireStaff(Authentication authentication) {
        User user = staff(authentication);
        if (user.getRole() != Role.ADMIN && user.getRole() != Role.MANAGER) {
            throw new AccessDeniedException("Only staff can see shop figures");
        }
    }

    private final MetricsService metricsService;
    private final ShopMetricsService shopMetricsService;


    /**
     * The dashboard. Staff only: it carries revenue, customer counts and the
     * last ten orders with customer names on them.
     */
    @GetMapping("/shop")
    public ResponseEntity<ShopMetrics> shop(Authentication authentication) {
        requireStaff(authentication);
        return ResponseEntity.ok(shopMetricsService.shopMetrics());
    }

    @GetMapping("/adminmetrics")
    public ResponseEntity<CumulativeMetrics> adminMetrics(){
        log.info("adminMetrics");
        return ResponseEntity.ok(metricsService.adminMetrics());
    }

    @GetMapping("/usermetrics")
    public ResponseEntity<CumulativeMetrics> userMetrics(@RequestParam("id") int id){
        log.info("usermetrics {}", id);
        return ResponseEntity.ok(metricsService.userMetrics(id));
    }
}
