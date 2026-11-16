package com.swadmahal.model;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "stock_needed")
public class StockNeeded {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    /**
     * JSON object mapping item name → free-text quantity to bring, e.g.
     * {"দুধ":"2 pkt","চীজ":"500g"}. Staff type the unit themselves (kg, g,
     * ml, L, box, pkt, ...) since units vary per item and don't always
     * match the stock catalog's own unit field. Stored as TEXT; parsed
     * manually like receivedItems. Defaults to "1" for legacy/unset rows.
     */
    @Column(name = "item_names", nullable = false, columnDefinition = "TEXT")
    private String itemNames;

    @Column(name = "item_count", nullable = false)
    private Integer itemCount;

    @Column(name = "noted_by")
    private String notedBy;

    /**
     * JSON object mapping item name → ISO datetime when it was received.
     * e.g. {"দুধ":"2026-08-17T09:15:30","চীজ":"2026-08-17T09:22:10"}
     * Stored as TEXT; parsed manually to avoid extra dependencies.
     */
    @Column(name = "received_items", columnDefinition = "TEXT")
    private String receivedItems = "{}";

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
