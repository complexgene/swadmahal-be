package com.swadmahal.dto;

import com.swadmahal.model.StockItem;
import lombok.Data;

@Data
public class StockItemResponse {

    private Long id;
    private String name;
    private String category;
    private String unit;
    private Double thresholdQuantity;
    private Double unitPrice;
    private String notes;

    public static StockItemResponse from(StockItem s) {
        StockItemResponse r = new StockItemResponse();
        r.id = s.getId();
        r.name = s.getName();
        r.category = s.getCategory();
        r.unit = s.getUnit();
        r.thresholdQuantity = s.getThresholdQuantity();
        r.unitPrice = s.getUnitPrice();
        r.notes = s.getNotes();
        return r;
    }
}
