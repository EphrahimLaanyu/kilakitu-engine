package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.CartItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface CartItemRepository extends JpaRepository<CartItem, Integer> {

    List<CartItem> findAllByCartfkOrderByIdAsc(int cartfk);

    Optional<CartItem> findByCartfkAndProductfk(int cartfk, int productfk);

    @Transactional
    @Modifying
    @Query("delete from CartItem i where i.cartfk = :cartfk and i.productfk = :productfk")
    int removeLine(@Param("cartfk") int cartfk, @Param("productfk") int productfk);

    @Transactional
    @Modifying
    @Query("delete from CartItem i where i.cartfk = :cartfk")
    int clearCart(@Param("cartfk") int cartfk);
}
