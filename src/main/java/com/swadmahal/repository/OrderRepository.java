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

    @Modifying
    @Query(value = "UPDATE orders SET order_status = :status, " +
           "rider_id    = COALESCE(:riderId,    rider_id), " +
           "rider_name  = COALESCE(:riderName,  rider_name), " +
           "rider_phone = COALESCE(:riderPhone, rider_phone), " +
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
}
