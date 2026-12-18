package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.entity.LipaMdogo;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.service.LipaMdogoService;
import com.nawiri.rentpesa.engine.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import com.nawiri.rentpesa.engine.entity.User;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/lipamdogo")
public class LipaMdogoController {
    private final LipaMdogoService lipaMdogoService;

    @Autowired
    PasswordEncoder passwordEncoder;

    /**
     * A credit application carries a national ID, an employer, a home address
     * and a referee. It is filed against the signed-in account, and the phone
     * number on the form is ignored: an application in someone else's name is
     * identity fraud, and taking the number from the request body allowed it.
     */
    @PostMapping("/save")
    public ResponseEntity<LipaMdogo> save(
            @RequestParam("name") String name,
            @RequestParam(value = "phone", required = false) String phone,
            @RequestParam("placeofwork") String placeofwork,
            @RequestParam("residence") String residence,
            @RequestParam("refereephone") String refereephone,
            @RequestParam("institution") String institution,
            @RequestParam(value = "file") MultipartFile file,
            Authentication authentication) {
        String applicantPhone = ownPhone(authentication);
        log.info("Submitting Lipa Mdogo application for the signed-in account");
        return ResponseEntity.ok(lipaMdogoService.save(name, applicantPhone, placeofwork, residence,
                refereephone, institution, file));
    }

    /**
     * Whether the signed-in customer has a plan, and at what stage. Restricted
     * to their own number: answering for any number told a stranger who holds
     * credit and who has been refused it.
     */
    @GetMapping("/findByPhone")
    public ResponseEntity<?> findByPhone(@RequestParam(value = "phone", required = false) String phone,
                                         Authentication authentication){
        String ownPhone = ownPhone(authentication);
        log.info("Checking Lipa Mdogo application status for the signed-in account");
        LipaMdogo application = lipaMdogoService.findByPhone(ownPhone);
        return application == null
                ? ResponseEntity.ok().build()
                : ResponseEntity.ok(Map.of("status", application.getStatus()));
    }

    /** The phone number on the signed-in account, never one from the request. */
    private String ownPhone(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            throw new AccessDeniedException("Sign in to use Lipa Mdogo Mdogo");
        }
        String phone = user.getPhone();
        if (phone == null || phone.isBlank()) {
            throw new AccessDeniedException("Your account has no phone number on it");
        }
        return phone;
    }

    @PutMapping("/approvereject")
    public ResponseEntity<LipaMdogo> approveReject(@RequestParam("id") int id,
                                                   @RequestParam("status") int status){
        log.info("approveReject {} {}", id, status);
        return ResponseEntity.ok(lipaMdogoService.approveReject(id, status));
    }

    @GetMapping("/items")
    public Page<LipaMdogo> getItems(@RequestParam("start") int start,
                                @RequestParam("length") int length,
                                @RequestParam(value = "searchValue", required = false)
                                String searchValue,
                                @RequestParam(defaultValue = "id,desc") String[] sort) {
        log.info("getItems {} {} {} {}", start, length, searchValue, sort);
        // Unknown sort fields or directions used to answer 500. Fall back safely.
        String field = sort.length > 0 && java.util.List.of("id", "name", "status", "datecreated").contains(sort[0]) ? sort[0] : "id";
        Sort.Direction direction = sort.length > 1 && "asc".equalsIgnoreCase(sort[1]) ? Sort.Direction.ASC : Sort.Direction.DESC;
        Pageable pageable = PageRequest.of(Math.max(start, 0), Math.max(1, Math.min(length, 200)), Sort.by(direction, field));
        if (searchValue != null && !searchValue.isEmpty()) {
            return lipaMdogoService.findItem(searchValue, pageable);
        } else {
            return lipaMdogoService.findAll(pageable);
        }
    }
}
