package com.swadmahal.dto;

import lombok.Data;

@Data
public class StockItemRequest {
    private String name;
    private String category;
    private String unit;
    private Double thresholdQuantity;
    private Double unitPrice;
    private String notes;
}
