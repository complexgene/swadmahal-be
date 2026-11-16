package com.swadmahal.model;

public enum OrderStatus {
    // ── Dine-in statuses ──────────────────────────────────────────────────────
    NEW,            // dine-in order just placed (QR scan), kitchen not yet acknowledged
    PREPARING,      // kitchen accepted and is preparing the order
    READY,          // food is ready at the counter / for serving
    SERVED,         // food delivered to the table

    // ── Delivery statuses (existing) ─────────────────────────────────────────
    PENDING,        // placed, waiting for rider assignment
    ASSIGNED,       // rider assigned, not yet accepted
    ACCEPTED,       // rider accepted, heading to restaurant
    PICKED_UP,      // rider picked up, heading to customer
    DELIVERED,      // successfully delivered
    CANCELLED       // cancelled (no rider found / timeout / customer request)
}
