package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.ProductCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface ProductCategoryRepository extends JpaRepository<ProductCategory, Integer> {
    ProductCategory findByName(String name);
    ProductCategory findByNameIgnoreCase(String name);
    List<ProductCategory> findAllByOrderByStatusAsc();
    List<ProductCategory> findAllByStatus(int status);
//    @Query("update  ")
//    ProductCategory saveSubCategory(String subcategory);
}
