package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.ProductCategory;
import com.nawiri.rentpesa.engine.entity.ProductSubCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductSubCategoryRepository extends JpaRepository<ProductSubCategory, Integer> {
    ProductSubCategory findByName(String name);
    List<ProductSubCategory> findAllByStatusNotOrderByPriorityAsc(int status);
}
