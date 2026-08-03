package org.example.apimock.service;

import jakarta.annotation.PostConstruct;
import org.example.apimock.entity.Category;
import org.example.apimock.entity.Product;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class ProductService {

    private final List<Product> products = new ArrayList<>();
    private final AtomicLong idCounter = new AtomicLong(1);

    @PostConstruct
    public void init() {
        products.add(new Product(idCounter.getAndIncrement(), "Laptop", "SKU-1001",
                "Gaming laptop", 4500.0, Category.ELECTRONICS, true));
        products.add(new Product(idCounter.getAndIncrement(), "T-Shirt", "SKU-1002",
                "Cotton t-shirt", 89.99, Category.CLOTHING, true));
        products.add(new Product(idCounter.getAndIncrement(), "Coffee", "SKU-1003",
                "Ground coffee 1kg", 55.0, Category.FOOD, false));
        products.add(new Product(idCounter.getAndIncrement(), "Clean Code", "SKU-1004",
                "Robert C. Martin", 150.0, Category.BOOKS, true));
    }

    public List<Product> findAll(Category category) {
        if (category == null) {
            return new ArrayList<>(products);
        }
        List<Product> result = new ArrayList<>();
        for (Product p : products) {
            if (p.getCategory() == category) {
                result.add(p);
            }
        }
        return result;
    }

    public Product findById(Long id) {
        for (Product p : products) {
            if (p.getId().equals(id)) {
                return p;
            }
        }
        return null;
    }

    public Product create(Product product) {
        product.setId(idCounter.getAndIncrement());
        products.add(product);
        return product;
    }

    public Product update(Long id, Product product) {
        Product existing = findById(id);
        if (existing == null) {
            return null;
        }
        existing.setName(product.getName());
        existing.setSku(product.getSku());
        existing.setDescription(product.getDescription());
        existing.setPrice(product.getPrice());
        existing.setCategory(product.getCategory());
        existing.setAvailable(product.getAvailable());
        return existing;
    }

    public boolean delete(Long id) {
        Product existing = findById(id);
        if (existing == null) {
            return false;
        }
        products.remove(existing);
        return true;
    }
}
