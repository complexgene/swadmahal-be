package com.swadmahal.repository;

import com.swadmahal.model.Product;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Long> {

    List<Product> findAllByCustomerIdAndIsActiveTrue(String customerId);
}
