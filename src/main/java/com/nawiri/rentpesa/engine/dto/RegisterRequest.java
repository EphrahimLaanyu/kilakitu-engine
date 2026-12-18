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
public class RegisterRequest {
    @NotBlank(message = "A first name is required")
    private String firstname;

    @NotBlank(message = "A last name is required")
    private String lastname;

    @NotBlank(message = "An email address is required")
    private String email;

    @NotBlank(message = "A phone number is required")
    private String phone;

    @NotBlank(message = "A password is required")
    private String password;

    @NotBlank(message = "Please confirm the password")
    private String cpassword;

    private Role role;
}
