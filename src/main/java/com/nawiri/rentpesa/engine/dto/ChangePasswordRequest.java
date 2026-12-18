package com.nawiri.rentpesa.engine.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * Sent as a body, never as query parameters.
 *
 * A password in a URL is written into the nginx access log, the browser's
 * history, and any proxy between the two. The first version of this endpoint
 * took @RequestParam and would have put every admin's password into
 * /var/log/nginx/access.log in plain text.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"oldPassword", "newPassword", "confirmPassword"})
public class ChangePasswordRequest {
    @NotBlank(message = "Your current password is required")
    private String oldPassword;

    @NotBlank(message = "A new password is required")
    private String newPassword;

    @NotBlank(message = "Please confirm the new password")
    private String confirmPassword;
}
