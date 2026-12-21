package com.swadmahal.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MealNudgeServiceTest {

    @Test
    void fillWithName() {
        assertEquals("Khide peyeche, Ritam? 😋", MealNudgeService.fill("Khide peyeche, {name}? 😋", "Ritam", null));
        assertEquals("Chicken Biryani for dinner? 😍", MealNudgeService.fill("{fav} for dinner? 😍", null, "Chicken Biryani"));
    }

    @Test
    void fillTidiesMissingName() {
        assertEquals("Khide peyeche? 😋", MealNudgeService.fill("Khide peyeche, {name}? 😋", null, null));
        assertEquals("Pet e ki indur dourachhe? Garam bhaat-mangsho ready",
                MealNudgeService.fill("{name}, pet e ki indur dourachhe? Garam bhaat-mangsho ready", null, null));
        assertEquals("Garam chop, roll, momo ready — snack time!",
                MealNudgeService.fill("Garam chop, roll, momo ready — snack time, {name}!", null, null));
        assertEquals("Kitchen ekhono khola — ekta late-night order?",
                MealNudgeService.fill("Kitchen ekhono khola — {name}, ekta late-night order?", null, null));
    }

    @Test
    void oneSlotPerPersonPerDayAndItRotates() {
        List<String> slots = List.of("LUNCH", "SNACKS", "DINNER", "LATE");
        LocalDate day = LocalDate.of(2026, 12, 22);
        assertEquals(MealNudgeService.slotFor("9831924044", day, slots),
                MealNudgeService.slotFor("9831924044", day, slots));
        Map<String, Integer> spread = new HashMap<>();
        for (int i = 0; i < 400; i++) {
            spread.merge(MealNudgeService.slotFor("98" + (31000000 + i), day, slots), 1, Integer::sum);
        }
        assertEquals(4, spread.size());
        spread.values().forEach(n -> assertTrue(n > 60, "uneven spread " + spread));
    }

    @Test
    void shortDish() {
        assertEquals("Basonti Pulao with Chicken Kasha",
                MealNudgeService.shortDish("Basonti Pulao with Chicken Kasha [2 Pieces]"));
    }

    @Test
    void favMessagesOnlyWhenFavouriteKnown() {
        List<MealNudgeService.Message> pool = List.of(
                new MealNudgeService.Message(1, "DINNER", "{fav} for dinner?", "x", true),
                new MealNudgeService.Message(2, "DINNER", "Aaj ranna off", "y", true));
        for (int i = 0; i < 50; i++) {
            assertEquals(2, MealNudgeService.pick(pool, "v:" + i, LocalDate.now(), false).id());
        }
    }
}
