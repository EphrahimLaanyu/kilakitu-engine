package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.OrderStatusHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OrderStatusHistoryRepository extends JpaRepository<OrderStatusHistory, Integer> {
    List<OrderStatusHistory> findAllByOrderfkOrderByIdAsc(int orderfk);
}
