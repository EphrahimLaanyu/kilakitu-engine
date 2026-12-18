package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.RegisterRequest;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.dto.UpdateProfileRequest;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import com.nawiri.rentpesa.engine.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/user")
public class UserController {
    private final UserService userService;
    private final UserRepository userRepository;

    @GetMapping("/profile")
    public ResponseEntity<User> getProfile(Authentication authentication) {
        User current = actor(authentication);
        return ResponseEntity.ok(userService.getProfile(current.getId()));
    }

    @RequestMapping(value = "/profile", method = {RequestMethod.PATCH, RequestMethod.PUT})
    public ResponseEntity<User> updateProfile(
            @RequestBody UpdateProfileRequest request,
            Authentication authentication
    ) {
        User current = actor(authentication);
        return ResponseEntity.ok(userService.updateProfile(current.getId(), request));
    }

    @PostMapping("/create")
    public ResponseEntity<User> create(
            @RequestBody RegisterRequest request,
            Authentication authentication
    ) {
        // Managers used to be able to create administrators - a way to hand
        // themselves more power than they were given. Only an admin adds staff.
        requireAdmin(authentication, "Only an administrator can add staff accounts");
        log.info("Creating staff user account");
        return ResponseEntity.ok(userService.create(request));
    }
    @GetMapping("/findAll")
    public ResponseEntity<List<User>> findAll() {
        log.info("findAll");
        return ResponseEntity.ok(userService.findAll());
    }

    @GetMapping("/findAllUsers")
    public ResponseEntity<List<User>> findAllUsers() {
        log.info("findAll");
        return ResponseEntity.ok(userService.findAllUsers());
    }

    @GetMapping("/findAllCustomers")
    public ResponseEntity<List<User>> findAllCustomers() {
        log.info("findAll");
        return ResponseEntity.ok(userService.findAllCustomers());
    }

    @PutMapping("/edit")
    public ResponseEntity<User> edit(@RequestParam("id") int id,
                                     @RequestParam("firstname") String firstname,
                                     @RequestParam("lastname") String lastname,
                                     @RequestParam("email") String email,
                                     @RequestParam("phone") String phone,
                                     Authentication authentication
                                     ) {
        guardTarget(id, authentication, false);
        return ResponseEntity.ok(userService.edit(id, firstname, lastname, email, phone));
    }
    @DeleteMapping("/delete")
    public ResponseEntity<User> edit(@RequestParam("id") int id, Authentication authentication) {
        guardTarget(id, authentication, true);
        return ResponseEntity.ok(userService.delete(id));
    }


    /**
     * Admins may change anyone except remove themselves. Managers may change
     * customers only: editing a staff account's email was a route to taking it
     * over through password reset.
     */
    private void guardTarget(int targetId, Authentication authentication, boolean deleting) {
        User actor = actor(authentication);
        User target = userRepository.findById(targetId).orElse(null);
        if (target == null) {
            return; // the service answers "does not exist"
        }
        if (deleting && actor.getId() == target.getId()) {
            throw new AccessDeniedException("You cannot remove your own account");
        }
        if (actor.getRole() != Role.ADMIN && target.getRole() != Role.USER) {
            throw new AccessDeniedException("Only an administrator can change staff accounts");
        }
    }

    private void requireAdmin(Authentication authentication, String message) {
        if (actor(authentication).getRole() != Role.ADMIN) {
            throw new AccessDeniedException(message);
        }
    }

    private User actor(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in again");
        }
        return user;
    }
}
