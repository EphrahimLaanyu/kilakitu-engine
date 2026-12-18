package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class SmsRequest {
    private String apikey;
    private String partnerID;
    private String message;
    private String shortcode;
    private String mobile;
}
