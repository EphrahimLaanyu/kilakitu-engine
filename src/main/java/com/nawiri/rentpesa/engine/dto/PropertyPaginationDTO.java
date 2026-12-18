package com.nawiri.rentpesa.engine.dto;

import com.nawiri.rentpesa.engine.entity.Product;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PropertyPaginationDTO {
    private List<Product> properties;
    private long elements;
    private long pages;
}
