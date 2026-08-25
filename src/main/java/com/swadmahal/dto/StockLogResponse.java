package com.swadmahal.dto;

import com.swadmahal.model.StockLog;
import lombok.Data;

@Data
public class StockLogResponse {

    private Long id;
    private Long stockItemId;
    private String stockItemName;
    private String category;
    private String unit;
    private Double quantity;
    private Double quantityBought;
    private Double threshold;
    private Boolean belowThreshold;
    private Double unitPrice;
    private Double totalCost;       // quantity * unitPrice, null if unitPrice not set
    private Double purchaseCost;    // quantityBought * unitPrice, null if either missing
    private String submittedBy;
    private String note;
    private String entryDate;

    public static StockLogResponse from(StockLog log) {
        StockLogResponse r = new StockLogResponse();
        r.id = log.getId();
        r.stockItemId = log.getStockItem().getId();
        r.stockItemName = log.getStockItem().getName();
        r.category = log.getStockItem().getCategory();
        r.unit = log.getStockItem().getUnit();
        r.quantity = log.getQuantity();
        r.quantityBought = log.getQuantityBought();
        r.threshold = log.getStockItem().getThresholdQuantity();
        r.belowThreshold = log.getQuantity() <= log.getStockItem().getThresholdQuantity();
        r.unitPrice = log.getStockItem().getUnitPrice();
        r.totalCost = log.getStockItem().getUnitPrice() != null
                ? log.getQuantity() * log.getStockItem().getUnitPrice()
                : null;
        r.purchaseCost = (log.getQuantityBought() != null && log.getStockItem().getUnitPrice() != null)
                ? log.getQuantityBought() * log.getStockItem().getUnitPrice()
                : null;
        r.submittedBy = log.getSubmittedBy();
        r.note = log.getNote();
        r.entryDate = log.getEntryDate().toString();
        return r;
    }
}
