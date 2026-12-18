package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.web.bind.annotation.RequestParam;

@NoArgsConstructor
@AllArgsConstructor
@Data
@Builder
public class SaveProduct {
    String name;
    String category;
    String subcategory;
    int classification;
    String color;
    String brand;
    String memory;
    String storage;
    int cost;
    int rating;
    int discount;
    int quantity;
    String condition;
    String description;
    String about;
    String warranty;
    String processor;
    String screenSize;
    String sellerNotes;
    String deliveryEstimate;
    String returnPolicy;
    String compatibleModel;
}
