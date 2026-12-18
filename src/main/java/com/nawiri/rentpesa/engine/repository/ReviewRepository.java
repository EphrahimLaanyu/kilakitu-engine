package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Review;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ReviewRepository extends JpaRepository<Review, Integer> {

    List<Review> findAllByProductfkAndStatusOrderByCreatedatDesc(int productfk, int status);

    List<Review> findAllByStatusOrderByCreatedatDesc(int status);

    boolean existsByProductfkAndUserfk(int productfk, int userfk);

    long countByProductfkAndStatus(int productfk, int status);

    /** Average of published reviews only, so a hidden one stops counting immediately. */
    @Query("select avg(r.rating) from Review r where r.productfk = :productfk and r.status = 1")
    Double averageRating(@Param("productfk") int productfk);
}
