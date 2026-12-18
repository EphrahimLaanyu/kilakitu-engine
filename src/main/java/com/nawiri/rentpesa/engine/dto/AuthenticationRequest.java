package com.nawiri.rentpesa.engine.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AuthenticationRequest {
    @NotBlank(message = "An email address is required")
    private String email;

    @NotBlank(message = "A password is required")
    private String password;

    /** Device token from a previous successful sign-in, if the client has one. */
    private String deviceToken;
}
