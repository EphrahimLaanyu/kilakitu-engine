package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.ReviewRequest;
import com.nawiri.rentpesa.engine.dto.ReviewSummary;
import com.nawiri.rentpesa.engine.entity.Review;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.serviceimpl.ReviewServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/kilakitu/v1/review")
@RequiredArgsConstructor
@Slf4j
public class ReviewController {

    private final ReviewServiceImpl reviewService;

    /**
     * Public. Anyone browsing sees the reviews; a signed-in shopper additionally
     * learns whether they may add one, and if not, why.
     */
    @GetMapping("/summary")
    public ResponseEntity<ReviewSummary> summary(@RequestParam("productId") int productId,
                                                 Authentication authentication) {
        return ResponseEntity.ok(reviewService.summaryFor(productId, signedInUserId(authentication)));
    }

    /** Requires a signed-in account with a delivered order for the product. */
    @PostMapping("/save")
    public ResponseEntity<Review> save(@RequestBody ReviewRequest request,
                                       Authentication authentication) {
        return ResponseEntity.ok(reviewService.save(request, signedInUser(authentication)));
    }

    /** Admin moderation queue: everything, published and hidden. */
    @GetMapping("/findAll")
    public ResponseEntity<List<Review>> findAll() {
        return ResponseEntity.ok(reviewService.findAll());
    }

    /** Hides or restores a review. Reviews are never deleted. */
    @PostMapping("/visibility")
    public ResponseEntity<Review> visibility(@RequestParam("reviewId") int reviewId,
                                             @RequestParam("visible") boolean visible) {
        return ResponseEntity.ok(reviewService.setVisibility(reviewId, visible));
    }

    private User signedInUser(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            return null;
        }
        return user;
    }

    private Integer signedInUserId(Authentication authentication) {
        User user = signedInUser(authentication);
        return user == null ? null : user.getId();
    }
}
