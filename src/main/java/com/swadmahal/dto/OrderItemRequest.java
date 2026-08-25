package com.swadmahal.dto;

import lombok.Data;

@Data
public class OrderItemRequest {
    private String productId;
    private String productName;
    private Integer quantity;
    private Double unitPrice;
    private Double totalPrice;
    private String deliveryType; // TABLE | PARCEL (optional, defaults to TABLE)
}
