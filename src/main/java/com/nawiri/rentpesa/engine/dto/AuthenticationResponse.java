package com.nawiri.rentpesa.engine.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.nawiri.rentpesa.engine.entity.User;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class AuthenticationResponse {

    @JsonProperty("access_token")
    private String accessToken;
    @JsonProperty("refresh_token")
    private String refreshToken;
    @JsonProperty("user")
    private User user;

    /**
     * True when the password was right but this device is not yet trusted, so a
     * code has been sent and no token is issued until it is confirmed.
     */
    @JsonProperty("two_factor_required")
    private boolean twoFactorRequired;

    /** Where the code went, masked, so the screen can say "ending 5678". */
    @JsonProperty("sent_to")
    private String sentTo;

    /** Opaque handle for the pending challenge; the client returns it with the code. */
    @JsonProperty("challenge")
    private String challenge;

    /** Issued once a device is trusted. The client stores it and sends it next time. */
    @JsonProperty("device_token")
    private String deviceToken;

    /**
     * Seconds until another code may be requested. The screen counts this down
     * on its resend button so nobody is left tapping a button that will not act.
     */
    @JsonProperty("retry_after_seconds")
    private long retryAfterSeconds;
}
