package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What a customer submits. The account is taken from the token, never the body. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ReviewRequest {

    private int productId;
    private int rating;
    private String title;
    private String body;
}
