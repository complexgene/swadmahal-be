package com.swadmahal.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AddressRequest {

    @NotBlank
    private String title;

    @NotBlank
    private String fullAddress;

    private boolean isDefault = false;

    private Double latitude;

    private Double longitude;
}
