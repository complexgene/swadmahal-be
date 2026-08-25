package com.swadmahal.controller;

import com.swadmahal.model.Product;
import com.swadmahal.repository.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/products")
@RequiredArgsConstructor
public class ProductController {

    private final ProductRepository productRepository;

    /** GET /v1/products/fetch/stocks/all — returns all active products for the given customer */
    @GetMapping("/fetch/stocks/all")
    public ResponseEntity<List<Product>> fetchProducts(
            @RequestHeader(value = "customerId", defaultValue = "SASTA_BAZAAR") String customerId) {
        return ResponseEntity.ok(productRepository.findAllByCustomerIdAndIsActiveTrue(customerId));
    }
}
