package com.swadmahal.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.AndroidConfig;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.Rider;
import com.swadmahal.repository.OrderRepository;
import com.swadmahal.repository.RiderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Polls PENDING orders every 10 seconds and assigns each to an AVAILABLE rider.
 *
 * Assignment is done in-process (no HTTP hop) — picks the first AVAILABLE rider,
 * marks them ON_DELIVERY, updates the order to ASSIGNED, and fires an FCM push
 * to the rider's device.
 *
 * ShedLock ensures only one pod runs this job per cycle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiderAssignmentScheduler {

    private final OrderRepository orderRepository;
    private final OrderService    orderService;
    private final RiderRepository riderRepository;

    @Scheduled(fixedDelay = 10000)
    @SchedulerLock(
        name = "RiderAssignmentScheduler_assignPendingOrders",
        lockAtLeastFor = "PT9S",
        lockAtMostFor = "PT29S"
    )
    public void assignPendingOrders() {
        List<Order> pending = orderRepository.findByOrderStatus(OrderStatus.PENDING);
        if (pending.isEmpty()) return;

        log.info("[Scheduler] {} pending order(s) to assign", pending.size());

        for (Order order : pending) {
            tryAssign(order);
        }
    }

    @Transactional
    protected void tryAssign(Order order) {
        try {
            // Pick first AVAILABLE rider
            List<Rider> available = riderRepository.findByStatus("AVAILABLE");
            if (available.isEmpty()) {
                log.debug("[Scheduler] No AVAILABLE riders for order {}", order.getOrderId());
                return;
            }

            Rider rider = available.get(0);

            // Mark rider ON_DELIVERY
            rider.setStatus("ON_DELIVERY");
            riderRepository.save(rider);

            // Mark order ASSIGNED with rider details
            orderService.updateStatus(
                order.getOrderId(),
                OrderStatus.ASSIGNED,
                rider.getId(),
                rider.getName(),
                rider.getPhone()
            );

            log.info("[Scheduler] Order {} assigned to rider {} ({})",
                    order.getOrderId(), rider.getName(), rider.getId());

            // Push FCM to rider
            pushToRider(rider, order);

        } catch (Exception e) {
            log.warn("[Scheduler] Failed to assign order {}: {}", order.getOrderId(), e.getMessage());
        }
    }

    private void pushToRider(Rider rider, Order order) {
        String token = rider.getFcmToken();
        if (token == null || token.isBlank()) {
            log.warn("[Scheduler] Rider {} has no FCM token — skipping push", rider.getId());
            return;
        }
        if (FirebaseApp.getApps().isEmpty()) {
            log.warn("[Scheduler] Firebase not initialized — skipping rider push");
            return;
        }
        try {
            Message msg = Message.builder()
                    .setToken(token)
                    .setAndroidConfig(AndroidConfig.builder()
                            .setPriority(AndroidConfig.Priority.HIGH)
                            .build())
                    .putData("type",            "NEW_ORDER")
                    .putData("orderId",         order.getOrderId())
                    .putData("customerName",    order.getCustomerName() != null ? order.getCustomerName() : "")
                    .putData("deliveryAddress", order.getDeliveryAddress() != null ? order.getDeliveryAddress() : "")
                    .putData("orderAmount",     String.valueOf(order.getOrderAmount()))
                    .build();
            String resp = FirebaseMessaging.getInstance().send(msg);
            log.info("[Scheduler] FCM push sent to rider {} → {}", rider.getId(), resp);
        } catch (Exception e) {
            log.error("[Scheduler] FCM push to rider {} failed: {}", rider.getId(), e.getMessage());
        }
    }
}
