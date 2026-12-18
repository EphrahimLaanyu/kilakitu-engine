package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OrderPaymentStatus {
    private int orderid;
    private int orderStatus;
    private String paymentStatus;
    private String status;
    private String message;
    private String receipt;
    private String checkoutRequestId;
    private boolean confirmed;
    private boolean failed;
    private boolean pending;
}
