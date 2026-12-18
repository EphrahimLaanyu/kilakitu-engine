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
public class VerifyEmailRequest {
    @NotBlank(message = "The verification code is required")
    private String otp;

    @NotBlank(message = "An email address is required")
    private String email;
}
