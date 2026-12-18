package com.nawiri.rentpesa.engine.dto;

import com.nawiri.rentpesa.engine.entity.LandingPage;
import com.nawiri.rentpesa.engine.entity.Product;
import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class LandingPageCumulative {
    LandingPage sliders;
    LandingPage bestSellers;
    //LandingPage product;
    List<Product> products1;
    List<Product> products2;
    List<Product> products3;
    List<Product> products4;
    List<Product> printers;
    List<Product> tablets;
    List<Product> headphonesearbuds;
    List<Product> gaming;
}
