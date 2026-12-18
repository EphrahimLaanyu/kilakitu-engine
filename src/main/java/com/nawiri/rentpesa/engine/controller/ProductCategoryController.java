package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.RegisterRequest;
import com.nawiri.rentpesa.engine.dto.RegisterResponse;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.ProductCategory;
import com.nawiri.rentpesa.engine.entity.ProductSubCategory;
import com.nawiri.rentpesa.engine.service.OrderService;
import com.nawiri.rentpesa.engine.service.ProductCategoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/productcategory")
public class ProductCategoryController {
    private final ProductCategoryService productCategoryService;

    @PostMapping("/create")
    public ResponseEntity<ProductCategory> create(@RequestParam("category") String category,
    @RequestParam("subcategories") String subcategories) {
        return ResponseEntity.ok(productCategoryService.create(category, subcategories));
    }

    @PutMapping("/edit")
    public ResponseEntity<ProductCategory> edit(@RequestParam("id") int id,
                                                  @RequestParam("subcategories") String subcategories) {
        return ResponseEntity.ok(productCategoryService.edit(id, subcategories));
    }

    @GetMapping("/findAll")
    public ResponseEntity<List<ProductCategory>> findAll() {
        log.info("findAll");
        return ResponseEntity.ok(productCategoryService.findAll());
    }

    @GetMapping("/findAllSubcategories")
    public ResponseEntity<List<ProductSubCategory>> findAllSubcategories() {
        log.info("findAllSubcategories");
        return ResponseEntity.ok(productCategoryService.findAllSubcategories());
    }


    @GetMapping("/findByName")
    public ResponseEntity<ProductCategory> findByName(@RequestParam("name") String name){
        log.info("findByName {}", name);
        return ResponseEntity.ok(productCategoryService.findByName(name));
    }

    @DeleteMapping("/delete")
    public ResponseEntity<ProductCategory> edit(@RequestParam("id") int id, @RequestParam("status") int status) {
        return ResponseEntity.ok(productCategoryService.delete(id, status));
    }
}
