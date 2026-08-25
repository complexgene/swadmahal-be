package com.swadmahal.controller;

import com.swadmahal.model.Feedback;
import com.swadmahal.repository.FeedbackRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/feedback")
@RequiredArgsConstructor
@Slf4j
public class FeedbackController {

    private final FeedbackRepository feedbackRepo;

    /**
     * Save feedback from the partner billing screen.
     * POST /v1/feedback
     */
    @PostMapping
    public ResponseEntity<Map<String, Object>> saveFeedback(@RequestBody Feedback feedback) {
        Feedback saved = feedbackRepo.save(feedback);
        log.info("[Feedback] Saved id={} orderId={} mobile={} service={} atmosphere={}",
                saved.getId(), saved.getOrderId(), saved.getMobileNumber(),
                saved.getServiceRating(), saved.getAtmosphereRating());
        return ResponseEntity.ok(Map.of("id", saved.getId(), "saved", true));
    }

    /**
     * List all feedback (for admin/campaign use).
     * GET /v1/feedback
     */
    @GetMapping
    public ResponseEntity<List<Feedback>> getAllFeedback() {
        return ResponseEntity.ok(feedbackRepo.findAllByOrderByCreatedAtDesc());
    }

    /**
     * Feedback by mobile number.
     * GET /v1/feedback/mobile/{mobile}
     */
    @GetMapping("/mobile/{mobile}")
    public ResponseEntity<List<Feedback>> getByMobile(@PathVariable String mobile) {
        return ResponseEntity.ok(feedbackRepo.findByMobileNumberOrderByCreatedAtDesc(mobile));
    }
}
