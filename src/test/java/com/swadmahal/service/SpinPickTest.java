package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SpinPickTest {
    private static SpinService.Prize p(long id, int w) {
        return new SpinService.Prize(id, "P" + id, "FLAT", 40, 0, 199, w, true, 0, "#000");
    }

    @Test
    void picksByWeight() {
        List<SpinService.Prize> wheel = List.of(p(1, 30), p(2, 0), p(3, 68), p(4, 2));
        Map<Long, Integer> n = new HashMap<>();
        for (int roll = 0; roll < 100; roll++) n.merge(SpinService.pick(wheel, roll).id(), 1, Integer::sum);
        assertEquals(30, n.get(1L));
        assertNull(n.get(2L), "weight 0 never wins");
        assertEquals(68, n.get(3L));
        assertEquals(2, n.get(4L));
    }
}
