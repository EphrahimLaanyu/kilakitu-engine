package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.FulfilmentStatus;
import com.nawiri.rentpesa.engine.dto.ReviewRequest;
import com.nawiri.rentpesa.engine.dto.ReviewSummary;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.Review;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.ReviewRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Reviews, restricted to people who actually received the thing.
 *
 * The rule that makes the whole feature worth having is in {@link #deliveredOrderFor}:
 * without a delivered order containing the product, nothing can be written. That
 * is what separates a rating a shopper can rely on from a number someone typed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReviewServiceImpl {

    private static final int PUBLISHED = 1;
    private static final int HIDDEN = 0;
    private static final int MAX_TITLE = 120;
    private static final int MAX_BODY = 2000;

    private final ReviewRepository reviewRepository;
    private final OrderRepository orderRepository;
    private final OrderDetailRepository orderDetailRepository;
    private final ProductRepository productRepository;

    /** The product page's single call: summary, permission and the reviews themselves. */
    public ReviewSummary summaryFor(int productId, Integer signedInUserId) {
        List<Review> published =
                reviewRepository.findAllByProductfkAndStatusOrderByCreatedatDesc(productId, PUBLISHED);

        long[] breakdown = new long[5];
        for (Review review : published) {
            int stars = Math.min(Math.max(review.getRating(), 1), 5);
            breakdown[5 - stars] += 1;
        }

        Double average = published.isEmpty() ? null : reviewRepository.averageRating(productId);
        if (average != null) {
            average = Math.round(average * 10.0) / 10.0;
        }

        String reason = null;
        boolean canReview = false;
        if (signedInUserId == null) {
            reason = "Sign in to review something you have bought";
        } else if (reviewRepository.existsByProductfkAndUserfk(productId, signedInUserId)) {
            reason = "You have already reviewed this";
        } else if (deliveredOrderFor(productId, signedInUserId).isEmpty()) {
            reason = "Only customers who have received this can review it";
        } else {
            canReview = true;
        }

        return ReviewSummary.builder()
                .average(average)
                .count(published.size())
                .breakdown(breakdown)
                .canReview(canReview)
                .cannotReviewReason(reason)
                .reviews(published)
                .build();
    }

    /** Writes a review, or explains exactly why it cannot be written. */
    public Review save(ReviewRequest request, User user) {
        if (user == null) {
            throw new BadRequestException("Sign in to leave a review");
        }
        if (request == null || request.getProductId() <= 0) {
            throw new BadRequestException("We could not tell which product this is about");
        }
        if (request.getRating() < 1 || request.getRating() > 5) {
            throw new BadRequestException("Choose a rating from 1 to 5 stars");
        }

        String body = safeText(request.getBody(), MAX_BODY);
        if (body.length() < 10) {
            throw new BadRequestException("Tell other shoppers a little more — at least a sentence");
        }

        Product product = productRepository.findById(request.getProductId());
        if (product == null) {
            throw new BadRequestException("That product no longer exists");
        }

        if (reviewRepository.existsByProductfkAndUserfk(product.getId(), user.getId())) {
            throw new BadRequestException("You have already reviewed this product");
        }

        Order order = deliveredOrderFor(product.getId(), user.getId())
                .orElseThrow(() -> new BadRequestException(
                        "Only customers who have received this product can review it"));

        Review review = reviewRepository.save(Review.builder()
                .productfk(product.getId())
                .userfk(user.getId())
                .orderfk(order.getId())
                .rating(request.getRating())
                .title(safeText(request.getTitle(), MAX_TITLE))
                .body(body)
                .reviewername(displayName(user))
                .status(PUBLISHED)
                .createdat(new Timestamp(System.currentTimeMillis()))
                .build());

        refreshProductRating(product.getId());
        log.info("Review {} written for product {} by account {}",
                review.getId(), product.getId(), user.getId());
        return review;
    }

    /** Everything published, newest first — the moderation queue. */
    public List<Review> findAll() {
        List<Review> all = new ArrayList<>(reviewRepository.findAllByStatusOrderByCreatedatDesc(PUBLISHED));
        all.addAll(reviewRepository.findAllByStatusOrderByCreatedatDesc(HIDDEN));
        return all;
    }

    /**
     * Hides or restores a review. Nothing is ever deleted: a shop that can make
     * criticism disappear without trace is a shop whose ratings mean nothing.
     */
    public Review setVisibility(int reviewId, boolean visible) {
        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new BadRequestException("That review no longer exists"));
        review.setStatus(visible ? PUBLISHED : HIDDEN);
        reviewRepository.save(review);
        refreshProductRating(review.getProductfk());
        log.info("Review {} {}", reviewId, visible ? "restored" : "hidden");
        return review;
    }

    /**
     * Keeps the average on the product itself, so listing pages showing dozens of
     * products do not each trigger their own aggregate query.
     */
    private void refreshProductRating(int productId) {
        try {
            Product product = productRepository.findById(productId);
            if (product == null) {
                return;
            }
            Double average = reviewRepository.averageRating(productId);
            long count = reviewRepository.countByProductfkAndStatus(productId, PUBLISHED);
            product.setRatingaverage(average == null ? null : Math.round(average * 10.0) / 10.0);
            product.setRatingcount((int) count);
            productRepository.save(product);
        } catch (Exception exception) {
            // A stale average is a cosmetic problem; losing the review is not.
            log.error("Could not refresh the rating for product {}", productId, exception);
        }
    }

    /** The delivered order containing this product for this account, if there is one. */
    private Optional<Order> deliveredOrderFor(int productId, int userId) {
        for (Order order : orderRepository.findAllByUserfk(userId)) {
            if (!FulfilmentStatus.DELIVERED.name().equalsIgnoreCase(order.getFulfilmentstatus())) {
                continue;
            }
            for (OrderDetail detail : orderDetailRepository.findAllByOrderfk(order.getId())) {
                if (detail.getProductfk() == productId) {
                    return Optional.of(order);
                }
            }
        }
        return Optional.empty();
    }

    /** "Asha O." — enough to feel like a person, not enough to identify one. */
    private String displayName(User user) {
        String name = user.getName() == null ? "" : user.getName().trim();
        if (name.isEmpty()) {
            return "KilaKitu customer";
        }
        String[] parts = name.split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[0] + " " + parts[parts.length - 1].charAt(0) + ".";
    }

    /** Trims, caps the length, and strips anything that could carry markup. */
    private String safeText(String value, int max) {
        String text = value == null ? "" : value.replaceAll("[<>]", "").trim();
        return text.length() > max ? text.substring(0, max) : text;
    }
}
