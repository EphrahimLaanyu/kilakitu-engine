package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Classification;
import com.nawiri.rentpesa.engine.entity.Product;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.nawiri.rentpesa.engine.dto.PropertyDTO;

import java.util.List;

public interface ProductRepository extends JpaRepository<Product, Integer> {
    List<Product> findAll();
    @Query("SELECT p FROM Product p ORDER BY p.id DESC")
    List<Product> getLandingPageProducts(Pageable pageable);
    Product findById(int id);

    /**
     * Takes stock off the shelf, atomically.
     *
     * Reading the quantity, subtracting in Java and saving the row loses
     * updates the moment two customers check out at the same second: both read
     * the same number, both write the same smaller one, and the shop sells
     * stock it does not have. Doing the arithmetic and the check in a single
     * statement makes the database the referee.
     *
     * @return 1 when the stock was reserved, 0 when there was not enough.
     */
    @Modifying(flushAutomatically = true)
    @Query("update Product p set p.quantity = p.quantity - :quantity "
         + "where p.id = :id and p.quantity >= :quantity")
    int reserveStock(@Param("id") int id, @Param("quantity") int quantity);

    /** Puts stock back in one statement, so two releases cannot overwrite each other. */
    @Modifying(flushAutomatically = true)
    @Query("update Product p set p.quantity = p.quantity + :quantity where p.id = :id")
    int restoreStock(@Param("id") int id, @Param("quantity") int quantity);

    /**
     * An admin's stock correction, applied as a change rather than a new total,
     * so sales made while the edit dialog was open still count.
     * @return 1 when applied, 0 when it would take stock below zero.
     */
    @Modifying(flushAutomatically = true)
    @Query("update Product p set p.quantity = p.quantity + :delta where p.id = :id and p.quantity + :delta >= 0")
    int adjustStock(@Param("id") int id, @Param("delta") int delta);

    /** Stock as it is in the database right now, not as a loaded copy remembers it. */
    @Query("select p.quantity from Product p where p.id = :id")
    Integer currentStock(@Param("id") int id);
    Product findByName(String name);

    /** Duplicate-name check that ignores case and deleted products. */
    Product findFirstByNameIgnoreCaseAndStatusNot(String name, int status);
    Page<Product> findAllByOrderById(Pageable pageable);
    @Query("SELECT p FROM Product p WHERE p.status = ?1 ORDER BY p.id ASC")
    List<Product> findAllByOrderByIdAsc(int id);
    List<Product> findAllByStatusOrderByIdDesc(int status, Pageable pageable);
    List<Product> findAllByStatusNotOrderByIdAsc(int id);
    List<Product> findAllByOrderByIdAsc();
    List<Product> findAllByClassificationAndStatus(Classification classification, int status);
    List<Product> findAllByCategory(String category);
    List<Product> findAllBySubcategoryIgnoreCase(String subCategory);
    List<Product> findAllByCategoryIgnoreCaseAndStatus(String category, int status);
    List<Product> findAllBySubcategoryIgnoreCaseAndStatus(String subCategory, int status);
    List<Product> findAllByNameContainingIgnoreCaseAndStatus(String name, int status);
    @Query(value = "select * from tbl_product where id != ?1 and category = ?2 and status = 1 order by id desc limit 4",nativeQuery = true)
    List<Product> findAllByCategoryExcludingId(int id, String category);

    @Query(value = "select * from tbl_product where id != ?1 and subcategory = ?2 and status = 1 order by id desc limit 12",nativeQuery = true)
    List<Product> findAllBySubCategoryExcludingId(int id, String subcategory);

    @Query(value = "SELECT e.name FROM tbl_product e WHERE e.name ilike %?1% and status = 1",
            nativeQuery = true)
    List<String> search2(String name);
    List<Product> findByCategory(String category);

}
