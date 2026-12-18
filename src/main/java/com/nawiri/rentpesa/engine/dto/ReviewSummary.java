package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nawiri.rentpesa.engine.entity.Review;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * Everything the product page needs in one call: the average, how many people
 * it is based on, whether this shopper may add one, and the reviews themselves.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ReviewSummary {

    /** Null when nobody has reviewed yet, so the page can stay silent rather than show zero stars. */
    @JsonProperty("average")
    private Double average;

    @JsonProperty("count")
    private long count;

    /** How many gave 5, 4, 3, 2, 1 — index 0 is five stars. */
    @JsonProperty("breakdown")
    private long[] breakdown;

    /** True when the signed-in shopper has a delivered order and has not reviewed yet. */
    @JsonProperty("can_review")
    private boolean canReview;

    /** Why not, in words the shopper can act on. Null when they can. */
    @JsonProperty("cannot_review_reason")
    private String cannotReviewReason;

    @JsonProperty("reviews")
    private List<Review> reviews;
}
