package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Watch;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface WatchRepository extends JpaRepository<Watch, Integer> {

    List<Watch> findAllByUserfkOrderByIdDesc(int userfk);

    Watch findByUserfkAndProductfk(int userfk, int productfk);

    long countByUserfk(int userfk);

    long countByProductfk(int productfk);

    @Query("select count(distinct w.userfk) from Watch w")
    long countCustomers();

    /** Watches past :afterId, in id order: the alert job walks the table in batches. */
    @Query("select w from Watch w where w.id > :afterId and (w.notifyrestock = true or w.notifyprice = true) order by w.id asc")
    List<Watch> batchAfter(@Param("afterId") int afterId, Pageable page);

    /** [productId, watchers], most watched first. */
    @Query("select w.productfk, count(w) from Watch w group by w.productfk order by count(w) desc")
    List<Object[]> mostWatched(Pageable page);
}
