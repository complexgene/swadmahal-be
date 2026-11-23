package com.swadmahal.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RoadDistanceServiceTest {

    private OptionalDouble parse(String json) throws Exception {
        return RoadDistanceService.shortestKm(new ObjectMapper().readTree(json));
    }

    @Test
    void takesShortestAlternativeNotFastest() throws Exception {
        // OSRM lists the fastest route first; the second is shorter by distance.
        assertEquals(OptionalDouble.of(8.8), parse(
                "{\"code\":\"Ok\",\"routes\":[{\"distance\":10827.1},{\"distance\":8812.4}]}"));
    }

    @Test
    void noRouteIsEmpty() throws Exception {
        assertEquals(OptionalDouble.empty(), parse("{\"code\":\"NoRoute\",\"routes\":[]}"));
        assertEquals(OptionalDouble.empty(), parse("{\"code\":\"Ok\",\"routes\":[]}"));
    }
}
