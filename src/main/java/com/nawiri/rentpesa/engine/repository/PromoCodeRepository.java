package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.PromoCode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.List;

public interface PromoCodeRepository extends JpaRepository<PromoCode, Integer> {

    PromoCode findByCode(String code);

    List<PromoCode> findAllByOrderByIdDesc();

    @Query("select p.uses from PromoCode p where p.id = :id")
    Integer uses(@Param("id") int id);

    /**
     * Takes one use, in one statement: refused when the code has been switched
     * off, is outside its dates or has no uses left. The row stays locked until
     * the order commits, so the last use goes to exactly one checkout.
     */
    @Modifying(flushAutomatically = true)
    @Query("update PromoCode p set p.uses = p.uses + 1 where p.id = :id and p.status = 1 "
            + "and p.startsat <= :now and p.endsat > :now and (p.maxuses is null or p.uses < p.maxuses)")
    int claimUse(@Param("id") int id, @Param("now") Timestamp now);

    @Modifying(flushAutomatically = true)
    @Query("update PromoCode p set p.uses = case when p.uses > 0 then p.uses - 1 else 0 end where p.id = :id")
    int giveBackUse(@Param("id") int id);

    /** A paid order is being reinstated: take its use again, whatever the limits now say. */
    @Modifying(flushAutomatically = true)
    @Query("update PromoCode p set p.uses = p.uses + 1 where p.id = :id")
    int retakeUse(@Param("id") int id);
}
