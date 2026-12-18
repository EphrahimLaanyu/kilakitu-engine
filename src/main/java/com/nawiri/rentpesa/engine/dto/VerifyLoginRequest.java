package com.nawiri.rentpesa.engine.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** Second step of sign-in: the code sent to the customer's registered number. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class VerifyLoginRequest {
    /** The opaque challenge handle returned by the first step. */
    @NotBlank(message = "The sign-in challenge is required")
    private String challenge;

    @NotBlank(message = "The sign-in code is required")
    private String code;

    /** When true, this device is remembered so the code is not asked for again. */
    private boolean rememberDevice;

    /** Shown back to the customer in their device list. */
    private String deviceLabel;
}
