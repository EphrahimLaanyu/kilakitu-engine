package com.nawiri.rentpesa.engine.dto.mpesa;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class C2BCallback {
    @JsonProperty("TransactionType")
    private String TransactionType;
    @JsonProperty("TransID")
    private String TransID;
    @JsonProperty("TransTime")
    private String TransTime;
    @JsonProperty("TransAmount")
    private String TransAmount;
    @JsonProperty("BusinessShortCode")
    private String BusinessShortCode;
    @JsonProperty("BillRefNumber")
    private String BillRefNumber;
    @JsonProperty("InvoiceNumber")
    private String InvoiceNumber;
    @JsonProperty("OrgAccountBalance")
    private String OrgAccountBalance;
    @JsonProperty("ThirdPartyTransID")
    private String ThirdPartyTransID;
    @JsonProperty("MSISDN")
    private String MSISDN;
    @JsonProperty("FirstName")
    private String FirstName;
}

//{
//        "TransactionType": "Pay Bill",
//        "TransID": "RJQ9KDWYWD",
//        "TransTime": "20231026160337",
//        "TransAmount": "1.00",
//        "BusinessShortCode": "4119835",
//        "BillRefNumber": "RENTPESA",
//        "InvoiceNumber": "",
//        "OrgAccountBalance": "21.00",
//        "ThirdPartyTransID": "",
//        "MSISDN": "2547 ***** 123",
//        "FirstName": "JOSEPH"
//        }
