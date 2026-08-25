package com.swadmahal.dto;

import lombok.Data;

import java.util.List;

/**
 * One row per day in the monthly report — purchases + revenue + profit/loss.
 */
@Data
public class DailyReportRow {

    private String date;
    private Double totalPurchaseCost;   // sum of (quantityBought * unitPrice) for the day
    private Double revenue;             // from daily_sales, null if not entered
    private Double profitLoss;          // revenue - totalPurchaseCost, null if revenue missing
    private List<PurchaseItem> purchases;

    @Data
    public static class PurchaseItem {
        private String itemName;
        private String unit;
        private Double quantityBought;
        private Double unitPrice;
        private Double cost;            // quantityBought * unitPrice
    }
}
