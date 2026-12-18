package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.SettingsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The shop's settings.
 *
 * Reading is staff-only and writing is ADMIN-only: the low-stock threshold
 * decides when anybody is warned to reorder, and the notification switches
 * decide whether customers are told their order shipped. Neither should move
 * because somebody was given a manager login for the week.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/settings")
public class SettingsController {

    private final SettingsService settingsService;

    @GetMapping
    public ResponseEntity<Map<String, String>> all(Authentication authentication) {
        User actor = actor(authentication);
        if (actor.getRole() != Role.ADMIN && actor.getRole() != Role.MANAGER) {
            throw new AccessDeniedException("Only staff can see shop settings");
        }
        return ResponseEntity.ok(settingsService.all());
    }

    @PutMapping
    public ResponseEntity<Map<String, String>> save(Authentication authentication,
                                                    @RequestBody Map<String, String> changes) {
        User actor = actor(authentication);
        if (actor.getRole() != Role.ADMIN) {
            throw new AccessDeniedException("Only an administrator can change shop settings");
        }
        return ResponseEntity.ok(settingsService.save(changes, actor.getEmail()));
    }

    private User actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }
}
