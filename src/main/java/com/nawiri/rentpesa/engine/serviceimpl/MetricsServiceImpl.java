package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.BookingOverview;
import com.nawiri.rentpesa.engine.dto.CumulativeMetrics;
import com.nawiri.rentpesa.engine.dto.PaymentOverview;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.PaymentRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.MetricsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class MetricsServiceImpl implements MetricsService {

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    PaymentRepository paymentRepository;

    @Autowired
    UserRepository userRepository;

    @Override
    public CumulativeMetrics adminMetrics() {
        long bookingCount = orderRepository.count();
        long paymentCount = paymentRepository.count();
        long propertyCount = userRepository.countByRolesAndStatus("USER", 1);
        List<PaymentOverview> paymentOverview = paymentRepository.adminPaymentOverview();
        // Top 20 customers by orders, not every customer who ever bought.
        List<BookingOverview> bookingOverview = orderRepository.adminBookingOverview(
                org.springframework.data.domain.PageRequest.of(0, 20));
        CumulativeMetrics cumulativeMetrics = CumulativeMetrics.
                builder().
                payments(paymentCount).
                properties(propertyCount).
                bookings(bookingCount).
                paymentOverview(paymentOverview).
                bookingOverview(bookingOverview).
                build();
        log.info("cumulativeAdminMetrics {}", cumulativeMetrics);
        return cumulativeMetrics;
    }

    @Override
    public CumulativeMetrics userMetrics(int id) {
        long bookingCount = orderRepository.countByUserfk(id);
        long paymentCount = paymentRepository.countByUserfk(id);
        List<PaymentOverview> paymentOverview = paymentRepository.userPaymentOverview(id);
        List<BookingOverview> bookingOverview = orderRepository.userBookingOverview(id);
        return CumulativeMetrics.builder()
                .payments(paymentCount)
                .properties(0)
                .bookings(bookingCount)
                .paymentOverview(paymentOverview)
                .bookingOverview(bookingOverview)
                .build();
    }
}
