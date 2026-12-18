package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.ProductImages;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ProductImageRepository extends JpaRepository<ProductImages, Integer> {
    ProductImages findByName(String name);
    List<ProductImages> findByProductfk(int id);
}
