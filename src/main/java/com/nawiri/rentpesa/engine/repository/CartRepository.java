package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Cart;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.Optional;

public interface CartRepository extends JpaRepository<Cart, Integer> {

    /**
     * A guest cart by its token.
     *
     * {@code userfk IS NULL} is the security clause, not a filter: once a cart
     * belongs to an account, the token it was created with must stop working,
     * or anyone who saw that token while the shopper was browsing keeps access
     * after they sign in.
     */
    @Query("select c from Cart c where c.carttoken = :token and c.userfk is null")
    Optional<Cart> findGuestCart(@Param("token") String token);

    Optional<Cart> findByUserfk(Integer userfk);

    /** Sweeps guest carts nobody has touched in a long time. */
    @Transactional
    @Modifying
    @Query("delete from Cart c where c.userfk is null and c.updatedat < :cutoff")
    int deleteAbandonedGuestCarts(@Param("cutoff") Timestamp cutoff);
}
