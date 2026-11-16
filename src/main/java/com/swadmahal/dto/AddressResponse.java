package com.swadmahal.dto;

import com.swadmahal.model.CustomerAddress;
import lombok.Data;

@Data
public class AddressResponse {

    private Long id;
    private String title;
    private String fullAddress;
    private boolean isDefault;
    private Double latitude;
    private Double longitude;

    public static AddressResponse from(CustomerAddress a) {
        AddressResponse r = new AddressResponse();
        r.id = a.getId();
        r.title = a.getTitle();
        r.fullAddress = a.getFullAddress();
        r.isDefault = a.isDefault();
        r.latitude = a.getLatitude();
        r.longitude = a.getLongitude();
        return r;
    }
}
