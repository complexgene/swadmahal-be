package com.swadmahal.repository;

import com.swadmahal.model.Order;
import com.swadmahal.model.OrderStatus;
import com.swadmahal.model.OrderType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface OrderRepository extends JpaRepository<Order, Long> {
    List<Order> findByMobileNumberOrderByOrderDateDesc(String mobileNumber);
    Optional<Order> findByOrderId(String orderId);
    List<Order> findByOrderStatus(OrderStatus status);

    // Kitchen dashboard — all active (not yet served/cancelled) orders, newest first
    @Query("SELECT o FROM Order o WHERE o.orderStatus NOT IN " +
           "('SERVED', 'DELIVERED', 'CANCELLED') ORDER BY o.orderDate ASC")
    List<Order> findActiveOrders();

    // Active orders filtered by type (e.g. only DINE_IN for kitchen screen)
    @Query("SELECT o FROM Order o WHERE o.orderType = :type AND o.orderStatus NOT IN " +
           "('SERVED', 'DELIVERED', 'CANCELLED') ORDER BY o.orderDate ASC")
    List<Order> findActiveOrdersByType(@Param("type") OrderType type);

    // All orders for a specific table today (to show table's history during service)
    @Query("SELECT o FROM Order o WHERE o.tableNumber = :tableNumber " +
           "AND DATE(o.orderDate) = CURRENT_DATE ORDER BY o.orderDate ASC")
    List<Order> findTodayOrdersByTable(@Param("tableNumber") Integer tableNumber);

    // All orders for a specific date (for audit view)
    @Query("SELECT o FROM Order o WHERE DATE(o.orderDate) = :date ORDER BY o.orderDate ASC")
    List<Order> findByDate(@Param("date") java.time.LocalDate date);

    // All orders within a date-time range (for monthly audit report)
    @Query("SELECT o FROM Order o WHERE o.orderDate >= :from AND o.orderDate <= :to ORDER BY o.orderDate ASC")
    List<Order> findByDateRange(@Param("from") java.time.LocalDateTime from, @Param("to") java.time.LocalDateTime to);

    // Distinct customers who have placed at least one ONLINE order (excludes dine-in WALK-IN)
    @Query("SELECT COUNT(DISTINCT o.mobileNumber) FROM Order o WHERE o.orderType = 'ONLINE'")
    long countDistinctOnlineCustomers();

    long countByOrderStatus(OrderStatus status);

    /** Which order this is for the customer (1 = first ever), for the partner app's order tile. */
    long countByMobileNumberAndOrderDateLessThanEqual(String mobileNumber, java.time.LocalDateTime orderDate);

    // All distinct customer mobile numbers across every order (ONLINE + DINE_IN),
    // for the broadcast feature's "all customers" scope. Excludes the WALK-IN
    // placeholder and the common all-zeros junk value used when staff don't
    // capture a real number at the counter.
    @Query("SELECT DISTINCT o.mobileNumber FROM Order o WHERE o.mobileNumber NOT IN ('WALK-IN', '0000000000')")
    List<String> findAllDistinctCustomerMobileNumbers();

    // Orders whose delayed rider-broadcast is due (30% of prep time elapsed) and hasn't fired yet.
    // Matches PENDING/PREPARING/READY (not just PENDING) — a fast-moving order can race past
    // PENDING before its scheduled broadcast time arrives, which otherwise permanently hides it
    // from this query forever since riderBroadcastSent never flips to true. Restricted to ONLINE
    // orders only; DINE_IN orders never go through rider broadcast.
    @Query("SELECT o FROM Order o WHERE o.orderType = 'ONLINE' " +
           "AND o.orderStatus IN ('PENDING', 'PREPARING', 'READY') AND o.riderBroadcastSent = false " +
           "AND o.riderBroadcastAt IS NOT NULL AND o.riderBroadcastAt <= :now")
    List<Order> findDueForRiderBroadcast(@Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE Order o SET o.riderBroadcastSent = true WHERE o.id = :id")
    int markRiderBroadcastSent(@Param("id") Long id);

    @Modifying
    @Query(value = "UPDATE orders SET order_status = :status, " +
           "rider_id    = COALESCE(:riderId,    rider_id), " +
           "rider_name  = COALESCE(:riderName,  rider_name), " +
           "rider_phone = COALESCE(:riderPhone, rider_phone), " +
           "preparing_at = IF(:status = 'PREPARING', :now, preparing_at), " +
           "assigned_at  = IF(:status = 'ASSIGNED',  :now, assigned_at), " +
           "picked_up_at = IF(:status = 'PICKED_UP', :now, picked_up_at), " +
           "delivered_at = IF(:status = 'DELIVERED', :now, delivered_at) " +
           "WHERE order_id = :orderId",
           nativeQuery = true)
    int updateStatusDirect(@Param("orderId") String orderId,
                           @Param("status") String status,
                           @Param("riderId") Long riderId,
                           @Param("riderName") String riderName,
                           @Param("riderPhone") String riderPhone,
                           @Param("now") LocalDateTime now);

    /** As updateStatusDirect, but never touches a cancelled order (0 rows = cancelled or missing). */
    @Modifying
    @Query(value = "UPDATE orders SET order_status = :status, " +
           "rider_id    = COALESCE(:riderId,    rider_id), " +
           "rider_name  = COALESCE(:riderName,  rider_name), " +
           "rider_phone = COALESCE(:riderPhone, rider_phone), " +
           "preparing_at = IF(:status = 'PREPARING', :now, preparing_at), " +
           "assigned_at  = IF(:status = 'ASSIGNED',  :now, assigned_at), " +
           "picked_up_at = IF(:status = 'PICKED_UP', :now, picked_up_at), " +
           "delivered_at = IF(:status = 'DELIVERED', :now, delivered_at) " +
           "WHERE order_id = :orderId AND order_status <> 'CANCELLED'",
           nativeQuery = true)
    int updateStatusUnlessCancelled(@Param("orderId") String orderId,
                           @Param("status") String status,
                           @Param("riderId") Long riderId,
                           @Param("riderName") String riderName,
                           @Param("riderPhone") String riderPhone,
                           @Param("now") LocalDateTime now);

    /**
     * Online orders have no per-item kitchen taps, so their items follow the
     * order: READY / PICKED_UP → items READY, DELIVERED → items SERVED.
     * Never moves an item backwards (SERVED stays SERVED).
     */
    @Modifying
    @Query(value = "UPDATE order_items SET item_status = :itemStatus " +
           "WHERE order_id = :orderId AND item_status <> 'SERVED'",
           nativeQuery = true)
    int updateItemStatusForOrder(@Param("orderId") String orderId,
                                 @Param("itemStatus") String itemStatus);

    /** Account deletion: strip personal data but keep the order for sales records. */
    @Modifying
    @Query("UPDATE Order o SET o.mobileNumber = :placeholder, o.customerName = 'Deleted user', " +
           "o.deliveryAddress = '[deleted]', o.deliveryLatitude = NULL, o.deliveryLongitude = NULL " +
           "WHERE o.mobileNumber = :mobile")
    int anonymiseForMobile(@Param("mobile") String mobileNumber, @Param("placeholder") String placeholder);
}
