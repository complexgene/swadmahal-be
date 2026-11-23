package com.swadmahal.service;

import com.swadmahal.model.OrderEvent;
import com.swadmahal.repository.OrderEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * Writes the order audit trail. Runs inside the caller's transaction, so an
 * event is recorded exactly when the change it describes is committed.
 */
@Service
@RequiredArgsConstructor
public class OrderEventService {

    private final OrderEventRepository repo;

    public void record(String orderId, OrderEvent.Type type, OrderEvent.Actor actor,
                       String fromStatus, String toStatus, String detail) {
        OrderEvent e = new OrderEvent();
        e.setOrderId(orderId);
        e.setAt(LocalDateTime.now());
        e.setType(type);
        e.setActor(actor);
        e.setFromStatus(fromStatus);
        e.setToStatus(toStatus);
        e.setDetail(detail != null && detail.length() > 1000 ? detail.substring(0, 1000) : detail);
        repo.save(e);
    }

    public String currentStatus(String orderId) {
        return repo.currentStatus(orderId).orElse(null);
    }
}
