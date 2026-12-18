package com.nawiri.rentpesa.engine.serviceimpl;


import com.nawiri.rentpesa.engine.entity.*;
import com.nawiri.rentpesa.engine.repository.*;
import com.nawiri.rentpesa.engine.service.OrderLogService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.weaver.ast.Or;
import org.json.JSONArray;
import org.json.JSONObject;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderLogServiceImpl implements OrderLogService {
    private final OrderLogRepository orderLogRepository;
    private final ProductRepository productRepository;

    @Override
    public List<OrderLog> findAll() {
        // Abandoned-checkout log. It only ever grows, so the admin gets the
        // newest 500 rather than every row ever written.
        return orderLogRepository.findAll(org.springframework.data.domain.PageRequest.of(
                0, 500, org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "id"))).getContent();
    }

    @Override
    public OrderLog save(String phone, int amount, String[] products) {
        JSONObject jsonObject = new JSONObject();
        StringBuilder stringBuilder = new StringBuilder();
        JSONArray jsonArray = new JSONArray();
        for (String s : products){
            String[] parse = s.split(":");
            String idStr = parse[0];
            int id;
            try {
                id = Integer.parseInt(idStr);
            } catch (NumberFormatException exception) {
                throw new com.nawiri.rentpesa.engine.exception.BadRequestException(
                        "A product entry is invalid", exception);
            }
            Product product = productRepository.findById(id);
            if (product == null){
                throw new EntityNotFoundException("The product does not exist");
            }
            jsonArray.put(product.getName());
        }
        OrderLog orderLog = OrderLog.builder()
                .phone(phone)
                .amount(amount)
                .products(jsonArray.toString())
                .orderdate(new Date())
                .build();
        return orderLogRepository.save(orderLog);
    }
}
