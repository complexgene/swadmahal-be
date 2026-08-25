package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "products")
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    @Column(name = "id")
    private Long id;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "modified_at")
    private LocalDateTime modifiedAt;

    @Column(name = "modified_by")
    private String modifiedBy;

    /** Identifies the tenant/store, e.g. "SASTA_BAZAAR". */
    @Column(name = "customer_id")
    private String customerId;

    @Column(name = "product_name")
    private String productName;

    @Column(name = "product_name_translated")
    private String productNameTranslated;

    @Column(name = "unit_price")
    private Float unitPrice;

    @Column(name = "product_buy_price")
    private Float buyPrice;

    @Column(name = "discounted_unit_price")
    private Float discountedUnitPrice;

    @Column(name = "product_desc")
    private String productDescription;

    @Column(name = "product_image_url")
    private String productImageUrl;

    @Column(name = "product_expiry_date")
    private LocalDate productExpiryDate;

    @Column(name = "product_barcode_id")
    private String productBarcodeId;

    /** Values: KG, LITRE, PIECE, GRAMS, ML, NA */
    @Column(name = "product_unit_type")
    private String unitType;

    /** Values: Grocery, Cafe, Fashion */
    @Column(name = "product_category")
    private String productCategory;

    @Column(name = "product_sub_category")
    private String productSubCategory;

    @Column(name = "stock_left", columnDefinition = "INTEGER DEFAULT 0")
    private Integer stockLeft;

    @Column(name = "is_active", columnDefinition = "BOOLEAN DEFAULT TRUE")
    private Boolean isActive;
}
