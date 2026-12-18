package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.OrderLog;

import java.util.List;

public interface OrderLogService {
    List<OrderLog> findAll();
    OrderLog save(String phone, int amount, String[] products);
}
