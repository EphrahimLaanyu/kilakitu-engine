package com.nawiri.rentpesa.engine.dto.mpesa;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExpressRequest {
    private int userid;
    private int orderid;
    private String userphone;
    private String paymentreceipt;
    private String paymenttag;
    private int amount;
    private String platform;
    private String txnId;
}
