package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.OrderLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderLogRepository extends JpaRepository<OrderLog, Integer> {
}
