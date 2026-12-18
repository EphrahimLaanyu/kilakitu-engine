package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.OrderDetail;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OrderDetailRepository extends JpaRepository<OrderDetail, Integer> {
    List<OrderDetail> findAllByOrderfk(int orderfk);
}
