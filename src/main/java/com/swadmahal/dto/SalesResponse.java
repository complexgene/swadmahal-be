package com.swadmahal.dto;

import com.swadmahal.model.DailySales;
import lombok.Data;

@Data
public class SalesResponse {
    private Long id;
    private String entryDate;
    private Double revenue;
    private String source;
    private String note;
    private String submittedBy;

    public static SalesResponse from(DailySales s) {
        SalesResponse r = new SalesResponse();
        r.id = s.getId();
        r.entryDate = s.getEntryDate().toString();
        r.revenue = s.getRevenue();
        r.source = s.getSource();
        r.note = s.getNote();
        r.submittedBy = s.getSubmittedBy();
        return r;
    }
}
