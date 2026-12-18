package com.nawiri.rentpesa.engine.dto.paystack;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

public final class PaystackDtos {

    private PaystackDtos() {}

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InitializeRequest {
        private Integer orderId;
        private String email;
        private String paybillRef;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class InitializeResponse {
        @JsonProperty("access_code")
        private String accessCode;
        private String reference;
        /** Payable amount in whole KES shillings, computed server-side from the order. */
        private int amount;
        /** Payable amount in minor subunits (KES cents / kobo) sent to Paystack. */
        private long amountSubunits;
        private String currency;
        @JsonProperty("authorization_url")
        private String authorizationUrl;
        private int orderId;
        private String orderRef;
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class VerifyResponse {
        private String reference;
        private int orderId;
        private String orderRef;
        private String status;
        private boolean paid;
        private int amount;
        private String currency;
        private String channel;
        private String gatewayResponse;
        private int orderStatus;
        private String message;
    }
}
