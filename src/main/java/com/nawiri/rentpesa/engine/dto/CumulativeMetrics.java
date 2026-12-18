package com.nawiri.rentpesa.engine.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class CumulativeMetrics {
    long properties;
    long bookings;
    long payments;
    List<PaymentOverview> paymentOverview;
    List<BookingOverview> bookingOverview;
}
