package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.dto.BookingOverview;
import com.nawiri.rentpesa.engine.entity.Order;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Integer> {
    List<Order> findAllByUserfk(int id);

    long countByUserfk(int userfk);
    List<Order> findAllByUserfkAndStatusNotOrderByIdDesc(int id, int status);
    List<Order> findAllByStatus(int id);
    Order findById(int id);

    /**
     * The order, locked until the transaction ends. Payment settlement and staff
     * fulfilment both read an order, change it and save the whole row; without
     * the lock a staff cancel landing in the same instant as a verified payment
     * overwrote the payment (or the payment resurrected an order whose stock had
     * just been released). With it they happen one after the other.
     */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Order findByIdForUpdate(@Param("id") int id);
    Order findByPaybillref(String ref);

    /**
     * Claims the one-time right to put this order's stock back. Returns 1 for
     * exactly one caller, 0 for everyone else, so a cancellation racing a
     * payment failure (or a double click) can never restock twice.
     */
    @Modifying(flushAutomatically = true)
    @Query("update Order o set o.stockreleased = true where o.id = :id "
         + "and (o.stockreleased = false or o.stockreleased is null)")
    int claimStockRelease(@Param("id") int id);

    /** Prepaid orders by this customer still waiting for payment and holding stock. */
    @Query("select count(o) from Order o where o.userfk = :userfk and o.status in (1, 3) "
         + "and o.stockreserved = true and (o.stockreleased = false or o.stockreleased is null)")
    long countOpenUnpaidOrders(@Param("userfk") int userfk);

    /** Pay-on-delivery orders by this customer not yet delivered, cancelled or returned. */
    @Query("select count(o) from Order o where o.userfk = :userfk and o.status = 2 "
         + "and (o.fulfilmentstatus is null or o.fulfilmentstatus in ('PLACED', 'CONFIRMED', 'PACKED', 'DISPATCHED')) "
         + "and (o.stockreleased = false or o.stockreleased is null)")
    long countOpenCashOrders(@Param("userfk") int userfk);

    /** Prepaid orders still holding stock without a confirmed payment. */
    @Query("select o from Order o where o.status in (1, 3) and o.stockreserved = true "
         + "and (o.stockreleased = false or o.stockreleased is null) and o.orderdate < :before")
    List<Order> findUnpaidHoldingStock(@Param("before") java.sql.Timestamp before);

    /** Exact lookup on the customer-facing order number, used by tracking. */
    Order findFirstByOrderidIgnoreCase(String orderid);

    List<Order> findAllByFulfilmentstatusOrderByIdDesc(String fulfilmentstatus);

    /**
     * Delivered orders we have not yet asked about, inside a window.
     *
     * The window matters: without an upper bound, switching this feature on for
     * the first time would text every customer who ever received an order.
     */
    List<Order> findAllByFulfilmentstatusAndReviewrequestedatIsNullAndFulfilmentupdatedatBetweenOrderByFulfilmentupdatedatAsc(
            String fulfilmentstatus, java.sql.Timestamp notBefore, java.sql.Timestamp notAfter);

    /**
     * Customers with the most orders. Paged: one row per customer meant the
     * admin dashboard grew with the customer list until it was unusable.
     */
    @Query("SELECT new com.nawiri.rentpesa.engine.dto.BookingOverview(u.name, count(b.userfk)) from Order b "
         + "inner join User u on b.userfk=u.id group by b.userfk, u.id order by count(b.userfk) desc")
    List<BookingOverview> adminBookingOverview(Pageable pageable);

    @Query("SELECT new com.nawiri.rentpesa.engine.dto.BookingOverview(u.name, count(b.userfk)) from Order b inner join User u on b.userfk=u.id where u.id=:id group by b.userfk, u.id ")
    List<BookingOverview> userBookingOverview(int id);

    @Query("SELECT i FROM Order i WHERE lower(i.orderid) LIKE lower(concat('%', :orderid, '%'))")
    Page<Order> findByOrderidIgnoreCase(String orderid, Pageable pageable);

    /** True when an order already carries this reference. Used to retry a clash. */
    boolean existsByOrderidIgnoreCase(String orderid);

    /** True when an order already carries this paybill account number. */
    boolean existsByPaybillref(String paybillref);
}
