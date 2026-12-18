package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"token", "newPassword", "confirmPassword"})
public class ResetPasswordRequest {

    @NotBlank(message = "Reset token is required")
    private String token;

    @NotBlank(message = "A new password is required")
    @JsonAlias({"new_password", "newpassword"})
    private String newPassword;

    @NotBlank(message = "Please confirm the new password")
    @JsonAlias({"confirm_password", "confirmpassword"})
    private String confirmPassword;
}
