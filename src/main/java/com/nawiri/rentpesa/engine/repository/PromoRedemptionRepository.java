package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.PromoRedemption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PromoRedemptionRepository extends JpaRepository<PromoRedemption, Integer> {

    @Query("select count(r) from PromoRedemption r where r.promofk = :promoId and r.userfk = :userId and r.released = false")
    long countLiveForUser(@Param("promoId") int promoId, @Param("userId") int userId);

    PromoRedemption findByOrderfk(int orderfk);

    List<PromoRedemption> findAllByPromofkOrderByIdDesc(int promofk);

    @Query("select coalesce(sum(r.discount), 0) from PromoRedemption r where r.promofk = :promoId and r.released = false")
    long totalDiscount(@Param("promoId") int promoId);
}
