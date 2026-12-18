package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.dto.PropertyPaginationDTO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface ProductService {
    List<Product> findAll();
    List<Product> findAllApproved();
    List<Product> findAllApproved(int page, int size);
    List<Product> findAllByClassification(int classification);
    List<Product> findAllById(int id);
    Product findById(int id);
    Product findByName(String name);
    Product delete(int id);
    PropertyPaginationDTO findAllPagination(int page, int size);

    List<Product> findAllByType(String type);
    List<Product> findAllByLocation(double latitude, double longitude);
    List<Product> findAllByLocationAndType(double latitude, double longitude, String type);
    List<Product> findAllProductsBySubcategory(String name);
    Product save(String name, String category, String subcategory, int classification, String color,
                 String brand, String memory, String storage, int cost, int rating, int discount, int quantity,
                 String condition, String description, String about, String warranty, String processor,
                 String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                 String compatibleModel, MultipartFile coverImage, MultipartFile[] files);

    Product edit(int id, String name, String category, String subcategory, String classification, String color,
                 String brand, String memory, String storage, String condition, int cost, int rating, int discount,
                 int quantity, String description, String about, String warranty, String processor,
                 String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                 String compatibleModel, Integer originalQuantity);
    Product copy(int id, String name, String category, String subcategory, String classification, String color,
                 String brand, String memory, String storage, String condition, int cost, int rating, int discount,
                 int quantity, String description, String about, String warranty, String processor,
                 String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                 String compatibleModel);
    List<Product> uploadCsv(MultipartFile file);
    Product editImage(int id, MultipartFile image, String img, int tag);
    Product updateStatus(int id, int status);
    List<Product> findAllByCategoryExcludingId(int id, String category);
    List<Product> findAllBySubCategoryExcludingId(int id, String subcategory);

    List<Product> search(String name);
    List<String> search2(String name);
    List<Product> findByCategory(String name);
}
