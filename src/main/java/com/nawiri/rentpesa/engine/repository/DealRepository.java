package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Deal;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;

public interface DealRepository extends JpaRepository<Deal, Integer> {

    /** Deals live at :now for these products. At most one per product (DealService refuses overlaps). */
    @Query("select d from Deal d where d.status = 1 and d.productfk in :ids and d.startsat <= :now and d.endsat > :now")
    List<Deal> findLive(@Param("ids") Collection<Integer> ids, @Param("now") Timestamp now);

    /** Live, or starting before :until, or ended after :since: what the storefront and DealBook need. */
    @Query("select d from Deal d where d.status = 1 and d.endsat > :since and d.startsat < :until order by d.startsat asc, d.id asc")
    List<Deal> findWindow(@Param("since") Timestamp since, @Param("until") Timestamp until);

    /** Any other active deal for the product whose window overlaps [:start, :end). */
    @Query("select count(d) from Deal d where d.status = 1 and d.productfk = :productId and d.id <> :exceptId "
            + "and d.startsat < :end and d.endsat > :start")
    long countOverlapping(@Param("productId") int productId, @Param("start") Timestamp start,
                          @Param("end") Timestamp end, @Param("exceptId") int exceptId);

    List<Deal> findAllByOrderByStartsatDesc();

    /** [id, name, cost, discount, quantity, status, coverimage, category, brand] without loading images. */
    @Query("select p.id, p.name, p.cost, p.discount, p.quantity, p.status, p.coverimage, p.category, p.brand "
            + "from Product p where p.id in :ids")
    List<Object[]> productFacts(@Param("ids") Collection<Integer> ids);

    @Query("select d.soldunits from Deal d where d.id = :id")
    Integer soldUnits(@Param("id") int id);

    /**
     * Takes :quantity deal units, in one statement: refused (0 rows) when the
     * deal is no longer live or its cap would be passed. Holds the deal row's
     * lock until the order commits, so the last deal unit goes to one buyer.
     */
    @Modifying(flushAutomatically = true)
    @Query("update Deal d set d.soldunits = d.soldunits + :quantity where d.id = :id and d.status = 1 "
            + "and d.startsat <= :now and d.endsat > :now "
            + "and (d.maxunits is null or d.soldunits + :quantity <= d.maxunits)")
    int claim(@Param("id") int id, @Param("quantity") int quantity, @Param("now") Timestamp now);

    /** Puts units back (an order released its stock). Never below zero. */
    @Modifying(flushAutomatically = true)
    @Query("update Deal d set d.soldunits = case when d.soldunits >= :quantity then d.soldunits - :quantity else 0 end "
            + "where d.id = :id")
    int giveBack(@Param("id") int id, @Param("quantity") int quantity);

    /** Takes units again without the live/cap checks: a paid order is being reinstated. */
    @Modifying(flushAutomatically = true)
    @Query("update Deal d set d.soldunits = d.soldunits + :quantity where d.id = :id")
    int retake(@Param("id") int id, @Param("quantity") int quantity);
}
