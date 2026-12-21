package com.swadmahal.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;

@Data
@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "order_id", referencedColumnName = "order_id", nullable = false)
    @JsonIgnore
    private Order order;

    @Column(name = "product_id", nullable = false)
    private String productId;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(name = "quantity", nullable = false)
    private Integer quantity;

    @Column(name = "unit_price", nullable = false)
    private Double unitPrice;

    @Column(name = "total_price", nullable = false)
    private Double totalPrice;

    /** Price before discounts (struck-through MRP) at order time — bill breakdown. */
    @Column(name = "unit_mrp")
    private Double unitMrp;

    /** Packing charge per unit at order time (online orders; 0 otherwise). */
    @Column(name = "unit_packing")
    private Double unitPacking;

    /**
     * Cost snapshotted from MenuItem.costPrice at order-creation time — same
     * reasoning as unitPrice/totalPrice above: a later cost-price edit must
     * not retroactively change profit on past orders. Null if the menu item
     * had no cost price set when this order was placed.
     */
    @Column(name = "unit_cost")
    private Double unitCost;

    @Column(name = "total_cost")
    private Double totalCost;

    /** Per-item kitchen status: NEW | READY | SERVED */
    @Column(name = "item_status", nullable = false)
    private String itemStatus = "NEW";

    /** Delivery type: TABLE | PARCEL */
    @Column(name = "delivery_type", nullable = false)
    private String deliveryType = "TABLE";

    /** Outlet (brand) the item was sold under, snapshotted at order time. null = "swadmahal". */
    @Column(name = "outlet_id", length = 32)
    private String outletId;
}
