package com.swadmahal.service;

import com.swadmahal.model.FunnelEvent;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import com.swadmahal.repository.FunnelEventRepository;
import com.swadmahal.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The customer ordering funnel for the partner app, Zomato-style: people who
 * opened the app → browsed the menu → added to cart → tapped checkout →
 * orders placed → delivered. The first four are unique app installs per day,
 * reported by the customer app; the last two are online orders from the
 * orders table. Each day is compared with the same weekday a week earlier.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FunnelService {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final FunnelEventRepository funnelRepo;
    private final OrderRepository orderRepo;

    public record Step(String key, String label, long count, long previous) {}

    public record Funnel(LocalDate date, LocalDate comparedWith, List<Step> steps) {}

    /** Records a stage for a visitor today; repeats on the same day are ignored. */
    public void record(String visitorId, FunnelEvent.Stage stage, String platform) {
        LocalDate today = LocalDate.now(IST);
        if (funnelRepo.existsByDayAndStageAndVisitorId(today, stage, visitorId)) return;
        FunnelEvent e = new FunnelEvent();
        e.setDay(today);
        e.setStage(stage);
        e.setVisitorId(visitorId);
        e.setPlatform(platform);
        e.setCreatedAt(LocalDateTime.now(IST));
        try {
            funnelRepo.save(e);
        } catch (DataIntegrityViolationException dup) {
            // Same event arrived twice at once — the unique key already has it.
        }
    }

    @Transactional(readOnly = true)
    public Funnel funnel(LocalDate date) {
        LocalDate compare = date.minusDays(7);
        Map<String, Long> now = counts(date);
        Map<String, Long> before = counts(compare);
        List<Step> steps = new ArrayList<>();
        String[][] labels = {
                {"APP_OPEN", "App opens"},
                {"MENU_BROWSE", "Menu browsed"},
                {"ADD_TO_CART", "Cart builds"},
                {"CHECKOUT", "Checkout taps"},
                {"ORDER_PLACED", "Orders placed"},
                {"DELIVERED", "Delivered orders"},
        };
        for (String[] l : labels) {
            steps.add(new Step(l[0], l[1], now.getOrDefault(l[0], 0L), before.getOrDefault(l[0], 0L)));
        }
        return new Funnel(date, compare, steps);
    }

    private Map<String, Long> counts(LocalDate day) {
        Map<String, Long> m = new java.util.HashMap<>();
        Map<FunnelEvent.Stage, Long> stages = new EnumMap<>(FunnelEvent.Stage.class);
        for (Object[] row : funnelRepo.countByStage(day)) {
            stages.put((FunnelEvent.Stage) row[0], (Long) row[1]);
        }
        stages.forEach((s, n) -> m.put(s.name(), n));

        // order_date is written in the server's zone (UTC); select the IST day.
        LocalDateTime from = day.atStartOfDay(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime to = day.plusDays(1).atStartOfDay(IST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
                .minusNanos(1);
        List<Order> online = orderRepo.findByDateRange(from, to).stream()
                .filter(o -> o.getOrderType() == OrderType.ONLINE)
                .toList();
        m.put("ORDER_PLACED", (long) online.size());
        m.put("DELIVERED", online.stream().filter(o -> o.getOrderStatus() == OrderStatus.DELIVERED).count());
        return m;
    }
}
