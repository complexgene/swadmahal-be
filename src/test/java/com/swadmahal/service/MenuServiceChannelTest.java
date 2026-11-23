package com.swadmahal.service;

import com.swadmahal.model.MenuConfig;
import com.swadmahal.model.MenuItem;
import com.swadmahal.repository.MenuConfigRepository;
import com.swadmahal.repository.MenuItemRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MenuServiceChannelTest {

    private static MenuItem item(String id, int dineIn, Integer online, boolean onOnline, boolean onDineIn) {
        MenuItem m = new MenuItem();
        m.setId(id);
        m.setName("Item " + id);
        m.setCategory("Starters");
        m.setBasePrice(dineIn);
        m.setOnlinePrice(online);
        m.setAvailableOnline(onOnline);
        m.setAvailableDineIn(onDineIn);
        return m;
    }

    private final MenuItem both = item("1", 170, 349, true, true);
    private final MenuItem sameOnBoth = item("2", 40, null, true, true);
    private final MenuItem dineInOnly = item("3", 25, null, false, true);

    private MenuService service() {
        MenuItemRepository items = mock(MenuItemRepository.class);
        MenuConfigRepository config = mock(MenuConfigRepository.class);
        MenuConfig cfg = new MenuConfig();
        cfg.setGlobalDiscountPercent(0);
        cfg.setGlobalMarkupPercent(0);
        when(config.findById(1)).thenReturn(Optional.of(cfg));
        when(items.findByActiveTrueOrderByCategoryAscNameAsc()).thenReturn(List.of(both, sameOnBoth, dineInOnly));
        when(items.findById("1")).thenReturn(Optional.of(both));
        when(items.findById("2")).thenReturn(Optional.of(sameOnBoth));
        when(items.findById("3")).thenReturn(Optional.of(dineInOnly));
        return new MenuService(items, config);
    }

    @Test
    void onlineOrdersPayTheOnlinePriceAndDineInPaysBasePrice() {
        MenuService s = service();
        assertEquals(349, s.effectivePrice("1", true));
        assertEquals(170, s.effectivePrice("1", false));
        assertEquals(40, s.effectivePrice("2", true)); // no online price → same as dine-in
    }

    @Test
    void eachMenuListsOnlyItsItemsAtItsPrices() {
        MenuService s = service();
        List<Map<String, Object>> online = s.getMenuForCustomer(true);
        assertEquals(List.of("1", "2"), online.stream().map(r -> r.get("id")).toList());
        assertEquals(349, online.get(0).get("price"));
        List<Map<String, Object>> dineIn = s.getMenuForCustomer(false);
        assertEquals(List.of("1", "2", "3"), dineIn.stream().map(r -> r.get("id")).toList());
        assertEquals(170, dineIn.get(0).get("price"));
    }

    @Test
    void ordersOnTheWrongMenuAreFlagged() {
        MenuService s = service();
        assertEquals("Item 3", s.unavailableItemName("3", true));
        assertNull(s.unavailableItemName("3", false));
        assertNull(s.unavailableItemName("1", true));
    }
}
