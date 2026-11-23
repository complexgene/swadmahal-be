package com.swadmahal.repository;

import com.swadmahal.model.OrderEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface OrderEventRepository extends JpaRepository<OrderEvent, Long> {

    List<OrderEvent> findByOrderIdOrderByAtAscIdAsc(String orderId);

    /** Status before a change — read straight from the table since updateStatus writes with a native UPDATE. */
    @Query(value = "SELECT order_status FROM orders WHERE order_id = :orderId", nativeQuery = true)
    Optional<String> currentStatus(@Param("orderId") String orderId);
}
