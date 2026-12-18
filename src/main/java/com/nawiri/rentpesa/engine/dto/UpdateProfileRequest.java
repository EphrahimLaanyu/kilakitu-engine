package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Self-service profile update payload for the currently authenticated user.
 * All fields are optional so a customer can submit only their phone number
 * after Google Sign-In or update name and default delivery address together.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateProfileRequest {
    private String firstname;
    private String lastname;
    private String name;
    private String phone;

    @JsonAlias({"address", "deliveryAddress", "delivery_address", "default_delivery_address"})
    private String defaultDeliveryAddress;
}
