package com.swadmahal.controller;

import com.swadmahal.model.Feedback;
import com.swadmahal.repository.FeedbackRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/feedback")
@RequiredArgsConstructor
@Slf4j
public class FeedbackController {

    private final FeedbackRepository feedbackRepo;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    /**
     * GET /v1/feedback/summary — {average, count} of customers' overall
     * ratings, for the rating badge on the customer app's home screen.
     */
    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> summary() {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT COUNT(service_rating) AS n, AVG(service_rating) AS avg FROM feedback WHERE service_rating > 0");
        long count = ((Number) row.get("n")).longValue();
        double avg = row.get("avg") == null ? 0 : ((Number) row.get("avg")).doubleValue();
        return ResponseEntity.ok(Map.of("average", Math.round(avg * 10) / 10.0, "count", count));
    }

    /**
     * GET /v1/feedback/riders?days=30 — each rider's average rating and the
     * latest comments, for the partner app's Riders screen.
     */
    @GetMapping("/riders")
    public ResponseEntity<List<Map<String, Object>>> riders(@RequestParam(defaultValue = "30") int days) {
        java.sql.Timestamp since = java.sql.Timestamp.valueOf(
                java.time.LocalDateTime.now(com.swadmahal.service.FunnelService.IST).minusDays(Math.max(1, days)));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT rider_name AS rider, COUNT(*) AS ratings, ROUND(AVG(rider_rating), 1) AS average, "
                        + "SUM(rider_rating <= 2) AS low FROM feedback "
                        + "WHERE rider_rating > 0 AND rider_name IS NOT NULL AND created_at >= ? "
                        + "GROUP BY rider_name ORDER BY average DESC", since);
        for (Map<String, Object> r : rows) {
            r.put("comments", jdbc.queryForList(
                    "SELECT rider_rating AS stars, rider_comment AS comment, order_id AS orderId, created_at AS at "
                            + "FROM feedback WHERE rider_name = ? AND rider_comment IS NOT NULL AND rider_comment <> '' "
                            + "AND created_at >= ? ORDER BY created_at DESC LIMIT 5", r.get("rider"), since));
        }
        return ResponseEntity.ok(rows);
    }

    /**
     * Save feedback from the partner billing screen.
     * POST /v1/feedback
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> saveFeedback(@RequestBody Feedback feedback) {
        for (Integer r : new Integer[]{feedback.getFoodRating(), feedback.getRiderRating(), feedback.getServiceRating()}) {
            if (r != null && (r < 0 || r > 5)) return ResponseEntity.badRequest().body(Map.of("error", "Ratings are 1-5"));
        }
        // Old apps send one "delivery" rating as serviceRating; new ones send the rider
        // separately. Keep serviceRating filled so existing reports still work.
        if (feedback.getServiceRating() == null && feedback.getRiderRating() != null) feedback.setServiceRating(feedback.getRiderRating());
        if (feedback.getServiceRating() == null && feedback.getFoodRating() != null) feedback.setServiceRating(feedback.getFoodRating());
        if (feedback.getRiderName() == null && feedback.getOrderId() != null) {
            try {
                feedback.setRiderName(jdbc.queryForObject("SELECT rider_name FROM orders WHERE order_id = ?", String.class, feedback.getOrderId()));
            } catch (Exception ignored) {
                // no rider on this order
            }
        }
        Feedback saved = feedbackRepo.save(feedback);
        log.info("[Feedback] Saved id={} orderId={} mobile={} service={} atmosphere={}",
                saved.getId(), saved.getOrderId(), saved.getMobileNumber(),
                saved.getServiceRating(), saved.getAtmosphereRating());
        return ResponseEntity.ok(Map.of("id", saved.getId(), "saved", true));
    }

    /**
     * List all feedback (for admin/campaign use, and the partner app's
     * "Historical" feedback view).
     * GET /v1/feedback
     */
    @GetMapping
    public ResponseEntity<List<Feedback>> getAllFeedback() {
        return ResponseEntity.ok(feedbackRepo.findAllByOrderByCreatedAtDesc());
    }

    /**
     * Feedback submitted on a specific day (dine-in + online together —
     * distinguish via tableNumber being non-null). Used by the partner app's
     * Feedback tab for the daily view.
     * GET /v1/feedback/today
     * Optional ?date=YYYY-MM-DD to fetch a specific date.
     */
    @GetMapping("/today")
    public ResponseEntity<List<Feedback>> getFeedbackForDate(
            @RequestParam(required = false) String date) {
        LocalDate d = date != null ? LocalDate.parse(date) : LocalDate.now();
        return ResponseEntity.ok(feedbackRepo.findByCreatedAtBetweenOrderByCreatedAtDesc(
                d.atStartOfDay(), d.plusDays(1).atStartOfDay()));
    }

    /**
     * Feedback by mobile number.
     * GET /v1/feedback/mobile/{mobile}
     */
    @GetMapping("/mobile/{mobile}")
    public ResponseEntity<List<Feedback>> getByMobile(@PathVariable String mobile) {
        return ResponseEntity.ok(feedbackRepo.findByMobileNumberOrderByCreatedAtDesc(mobile));
    }

    /**
     * Whether feedback has already been submitted for an order — used by the
     * customer app to decide whether to still show the "rate your order" prompt.
     * GET /v1/feedback/order/{orderId}/exists
     */
    @GetMapping("/order/{orderId}/exists")
    public ResponseEntity<Map<String, Boolean>> existsForOrder(@PathVariable String orderId) {
        return ResponseEntity.ok(Map.of("exists", feedbackRepo.existsByOrderId(orderId)));
    }

    /**
     * The feedback submitted for a specific order, if any — used by the partner
     * app to show the customer's rating/review on a completed order.
     * GET /v1/feedback/order/{orderId}
     */
    @GetMapping("/order/{orderId}")
    public ResponseEntity<Feedback> getByOrderId(@PathVariable String orderId) {
        return feedbackRepo.findByOrderId(orderId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}
