package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.dto.PaymentOverview;
import com.nawiri.rentpesa.engine.entity.Payment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Payment findByMpesaexpressmerchantrequestid(String mpesaExpressMerchantRequestId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.mpesaexpressmerchantrequestid = :merchantId")
    Payment findByMpesaexpressmerchantrequestidForUpdate(@org.springframework.data.repository.query.Param("merchantId") String merchantId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Payment findByMpesaexpresscheckoutrequestid(String mpesaExpressCheckoutRequestid);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.transactionid = :txnId")
    Payment findByTransactionidForUpdate(@org.springframework.data.repository.query.Param("txnId") String txnId);
    Payment findFirstByTransactionidOrderByIdDesc(String transactionid);
    Payment findTopByOrderfkOrderByIdDesc(int orderfk);

    /** Lock-free read, for cheap checks made before talking to Safaricom. */
    Payment findFirstByMpesaexpresscheckoutrequestidOrderByIdDesc(String mpesaExpressCheckoutRequestid);

    /**
     * STK pushes whose outcome we never learned (the request timed out or its
     * reply was unreadable), so they have no checkout request id yet. A
     * callback Safaricom later sends for one of them is matched by amount.
     */
    List<Payment> findTop10ByPaymentstatusAndMpesaexpresscheckoutrequestidIsNullAndAmountAndCreatedatAfterOrderByIdDesc(
            String paymentstatus, int amount, java.sql.Timestamp after);

    /**
     * Attaches a verified checkout request to an unconfirmed push, only if
     * nothing has attached one yet. Two copies of the same callback (Safaricom
     * does resend) both used to read the row and both "adopt" it; the second
     * save then wrote its stale copy back and the payment was credited twice.
     * Here the database decides: one update wins, the other changes 0 rows.
     */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Payment p set p.mpesaexpresscheckoutrequestid = :checkoutId, p.paymentstatus = 'pending' "
            + "where p.id = :id and p.paymentstatus = 'unconfirmed' and p.mpesaexpresscheckoutrequestid is null")
    int claimUnconfirmedPush(@org.springframework.data.repository.query.Param("id") int id,
                             @org.springframework.data.repository.query.Param("checkoutId") String checkoutId);

    /** Fails an unconfirmed push only if nothing has matched it meanwhile. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("update Payment p set p.paymentstatus = 'failed', p.status = 'No M-Pesa payment arrived for this prompt' "
            + "where p.id = :id and p.paymentstatus = 'unconfirmed' and p.mpesaexpresscheckoutrequestid is null")
    int failUnconfirmedPush(@org.springframework.data.repository.query.Param("id") int id);

    /** The same, once they are too old for any callback to still arrive. */
    List<Payment> findTop50ByPaymentstatusAndMpesaexpresscheckoutrequestidIsNullAndCreatedatBeforeOrderByIdAsc(
            String paymentstatus, java.sql.Timestamp before);

    /**
     * The payments list the admin screen shows. Capped in the method name
     * rather than by a caller: an unbounded findAll() on this table is fine at
     * 21 rows and is a slow page and a large response at 200,000.
     */
    List<Payment> findTop500ByOrderByIdDesc();

    /** One customer's own payments, newest first. */
    List<Payment> findTop500ByUserfkOrderByIdDesc(Integer userfk);

    /** STK payments still waiting on Safaricom, oldest first, for the reconciler. */
    List<Payment> findTop50ByPaymentstatusAndCreatedatBeforeOrderByIdAsc(String paymentstatus, java.sql.Timestamp before);

    /**
     * Pending STK payments the reconciler may ask about now: old enough to have
     * had their callback, not checked within the minimum gap, least recently
     * checked first. Filtering here, not in the loop, stops 50 stubborn old
     * payments from hiding every newer one.
     */
    @Query("select p from Payment p where p.paymentstatus = 'pending' and p.createdat < :before "
            + "and p.mpesaexpresscheckoutrequestid is not null "
            + "and (p.lastcheckedat is null or p.lastcheckedat < :checkedBefore) "
            + "order by case when p.lastcheckedat is null then 0 else 1 end, "
            + "coalesce(p.lastcheckedat, p.createdat) asc, p.id asc")
    List<Payment> findDueForReconciliation(@org.springframework.data.repository.query.Param("before") java.sql.Timestamp before,
                                           @org.springframework.data.repository.query.Param("checkedBefore") java.sql.Timestamp checkedBefore,
                                           org.springframework.data.domain.Pageable page);

    @Query("select coalesce(sum(p.amount), 0) from Payment p where p.orderfk = :orderfk and p.paymentstatus = 'success'")
    long sumVerified(@org.springframework.data.repository.query.Param("orderfk") int orderfk);
    long countByUserfk(int userfk);

    @Query("SELECT new com.nawiri.rentpesa.engine.dto.PaymentOverview(paymentstatus, count(paymentstatus)) from Payment group by paymentstatus")
    List<PaymentOverview> adminPaymentOverview();

    @Query("SELECT new com.nawiri.rentpesa.engine.dto.PaymentOverview(paymentstatus, count(paymentstatus)) from Payment where userfk=:id group by paymentstatus")
    List<PaymentOverview> userPaymentOverview(int id);
}
