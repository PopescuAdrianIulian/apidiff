package org.example.apimock.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@AllArgsConstructor
@NoArgsConstructor
@Data
public class Product {

    private Long id;
    private String name;
    private String sku;
    private String description;
    private Double price;
    private Category category;
    private Boolean available;


}