package com.nawiri.rentpesa.engine.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Asks for the sign-in code to be sent again. Carries only the challenge handed
 * out when the password was accepted, so no account detail travels with it.
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class ResendLoginCodeRequest {

    @NotBlank(message = "The sign-in challenge is required")
    private String challenge;
}
