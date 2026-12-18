package com.nawiri.rentpesa.engine.dto;

import jakarta.validation.constraints.NotBlank;

public record PasswordRecoveryRequest(
        String email,
        String phone,
        @NotBlank(message = "The verification code is required") String otp,
        @NotBlank(message = "A new password is required") String newpassword,
        @NotBlank(message = "Please confirm the new password") String confirmpassword
) {
    /** Prefers email for email-based OTP reset, falling back to phone for backwards compatibility. */
    public String identifier() {
        if (email != null && !email.isBlank()) {
            return email.trim();
        }
        return phone == null ? "" : phone.trim();
    }
}
