package com.nawiri.rentpesa.engine.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ListingDTO {
    private int id;
    private String name;
    private String location;
    private String category;
    private String subcategory;
    private String description;
    private int cost;
}
