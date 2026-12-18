package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Order;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.List;

/**
 * Retailer credit orders. They live in tbl_order like every other order (so
 * fulfilment, tracking and payments all work on them unchanged) and are told
 * apart by their payment tag, PaymentSettlement.RETAILER_CREDIT.
 *
 * An order whose stock has been released (cancelled, returned, expired) is
 * never "open": its balance is not owed and it does not block a new order.
 */
public interface RetailerOrderRepository extends Repository<Order, Integer> {

    @Query("select o from Order o where o.userfk = :userfk and o.paymenttag = 'Retailer credit' "
            + "and o.status in (5, 6) and (o.stockreleased is null or o.stockreleased = false) order by o.id desc")
    List<Order> findOpenCreditOrders(@Param("userfk") int userfk);

    @Query("select o from Order o where o.userfk = :userfk and o.paymenttag = 'Retailer credit' order by o.id desc")
    List<Order> findCreditOrdersByUser(@Param("userfk") int userfk);

    @Query("select o from Order o where o.paymenttag = 'Retailer credit' order by o.id desc")
    List<Order> findAllCreditOrders();

    @Query("select o from Order o where o.paymenttag = 'Retailer credit' and o.status = :status order by o.id desc")
    List<Order> findAllCreditOrdersByStatus(@Param("status") int status);

    /** Pending (status 5) credit orders placed before the cut-off, still holding stock. */
    @Query("select o from Order o where o.paymenttag = 'Retailer credit' and o.status = 5 "
            + "and (o.stockreleased is null or o.stockreleased = false) and o.orderdate < :before order by o.id asc")
    List<Order> findPendingCreditBefore(@Param("before") Timestamp before);

    /** The order, locked until the transaction ends (staff approval vs. expiry vs. a second approval click). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Order lockById(@Param("id") int id);
}
