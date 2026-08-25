package com.swadmahal.dto;

import lombok.Data;

import java.util.List;

@Data
public class StockEntryRequest {

    private String submittedBy;
    private String entryDate; // yyyy-MM-dd, defaults to today if null

    private List<EntryRow> entries;

    @Data
    public static class EntryRow {
        private Long stockItemId;
        private Double quantity;
        private Double quantityBought; // optional — how much was purchased/received today
        private String note;
    }
}
