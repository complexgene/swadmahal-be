package com.swadmahal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PlaceNameServiceTest {

    @Test
    void parsesNamedPlacesAndSkipsUnnamed() throws Exception {
        List<PlaceNameService.Place> places = PlaceNameService.parse(new ObjectMapper().readTree("""
                {"features":[
                  {"geometry":{"coordinates":[88.012,22.981]},"properties":{"name":"Dashghara","osm_value":"town"}},
                  {"geometry":{"coordinates":[88.0,22.9]},"properties":{"osm_value":"hamlet"}}
                ]}"""));
        assertEquals(List.of(new PlaceNameService.Place("Dashghara", 22.981, 88.012)), places);
    }
}
