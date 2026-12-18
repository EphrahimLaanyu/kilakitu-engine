package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.ProductCategory;
import com.nawiri.rentpesa.engine.entity.ProductSubCategory;

import java.util.List;

public interface ProductCategoryService {
    List<ProductCategory> findAll();
    List<ProductSubCategory> findAllSubcategories();
    ProductCategory create(String category, String subcategory);
    ProductCategory edit(int id, String subcategories);
    ProductCategory findByName(String name);
    ProductCategory delete(int id, int status);
}
