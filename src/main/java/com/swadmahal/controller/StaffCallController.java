package com.swadmahal.controller;

import com.swadmahal.model.StaffCall;
import com.swadmahal.repository.StaffCallRepository;
import com.swadmahal.service.FcmService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/staff")
@RequiredArgsConstructor
@Slf4j
public class StaffCallController {

    private final StaffCallRepository staffCallRepository;
    private final FcmService fcmService;

    /**
     * Customer calls staff from the menu page.
     * POST /v1/staff/call
     * Body: { "tableNumber": 3, "message": "Call Staff" }
     */
    @PostMapping("/call")
    public ResponseEntity<Map<String, String>> callStaff(@RequestBody Map<String, Object> body) {
        Integer tableNumber = Integer.valueOf(body.get("tableNumber").toString());
        String message = body.getOrDefault("message", "Call Staff").toString();

        StaffCall call = new StaffCall();
        call.setTableNumber(tableNumber);
        call.setMessage(message);
        staffCallRepository.save(call);

        log.info("[StaffCall] Table {} called staff: {}", tableNumber, message);
        fcmService.sendToPartner("🔔 Staff Called — Table " + tableNumber, message);
        return ResponseEntity.ok(Map.of("status", "ok"));
    }

    /**
     * Partner app polls for pending staff calls.
     * GET /v1/staff/calls/pending
     */
    @GetMapping("/calls/pending")
    public ResponseEntity<List<StaffCall>> getPendingCalls() {
        return ResponseEntity.ok(staffCallRepository.findByResolvedFalseOrderByCalledAtAsc());
    }

    /**
     * Partner app dismisses a staff call after attending to it.
     * DELETE /v1/staff/calls/{id}
     */
    @DeleteMapping("/calls/{id}")
    public ResponseEntity<Map<String, String>> resolveCall(@PathVariable Long id) {
        int updated = staffCallRepository.resolveById(id);
        if (updated == 0) return ResponseEntity.notFound().build();
        log.info("[StaffCall] Call {} resolved", id);
        return ResponseEntity.ok(Map.of("status", "resolved"));
    }
}
