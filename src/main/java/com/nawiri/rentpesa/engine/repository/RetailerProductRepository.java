package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Product;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * The wholesale side of tbl_product. Product maps wholesalecost read-only and
 * never serialises it, so the margin stays out of every public endpoint and an
 * admin product edit can never wipe a wholesale price it did not know about.
 */
public interface RetailerProductRepository extends Repository<Product, Integer> {

    /** What an approved retailer can order: live, with a wholesale price. */
    @Query("select p from Product p where p.status = 1 and p.wholesalecost is not null order by p.name asc")
    List<Product> findRetailCatalogue();

    /** Every live product, for staff setting wholesale prices. */
    @Query("select p from Product p where p.status = 1 order by p.name asc")
    List<Product> findAllLive();

    @Query("select p from Product p where p.id = :id")
    Product findById(@Param("id") int id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_product set wholesalecost = :cost where id = :id", nativeQuery = true)
    int setWholesaleCost(@Param("id") int id, @Param("cost") int cost);

    /** Separate from setWholesaleCost: a bound NULL has no type, and Postgres refuses it for an integer column. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_product set wholesalecost = null where id = :id", nativeQuery = true)
    int clearWholesaleCost(@Param("id") int id);
}
