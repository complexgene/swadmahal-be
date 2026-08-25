package com.swadmahal.dto;

import lombok.Data;

@Data
public class SalesRequest {
    private String entryDate;   // yyyy-MM-dd, defaults to today if null
    private Double revenue;
    private String note;
    private String submittedBy;
}
