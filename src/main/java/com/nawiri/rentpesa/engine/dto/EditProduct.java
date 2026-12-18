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
public class EditProduct {
    int id;
    String name;
    String category;
    String classification;
    String subcategory;
    String color;
    String brand;
    String memory;
    String storage;
    String condition;
    int cost;
    int rating;
    int discount;
    int quantity;
    String description;
    String about;
    String warranty;
    String processor;
    String screenSize;
    String sellerNotes;
    String deliveryEstimate;
    String returnPolicy;
    String compatibleModel;
    /**
     * The stock figure the admin's edit dialog opened with. The engine applies
     * quantity - originalQuantity to the live stock, so units sold while the
     * dialog was open are not put back. Absent (an older client): stock is left alone.
     */
    Integer originalQuantity;
}
