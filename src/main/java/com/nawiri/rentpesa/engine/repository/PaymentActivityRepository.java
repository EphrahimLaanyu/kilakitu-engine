package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.PaymentActivity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentActivityRepository extends JpaRepository<PaymentActivity, Long> {
    // Every STK push adds a row, so an order can have several; settle the newest.
    PaymentActivity findTopByOrderfkOrderByIdDesc(int orderFk);
}
