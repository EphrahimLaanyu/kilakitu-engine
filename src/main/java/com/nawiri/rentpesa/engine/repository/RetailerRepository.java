package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.sql.Timestamp;
import java.util.List;

/**
 * The retailer side of tbl_user.
 *
 * User maps the retailer columns read-only (see User), so every change to them
 * goes through one of these targeted UPDATEs. A whole-row save of a User loaded
 * earlier in some other request can therefore never undo an approval or a
 * limit change.
 *
 * clearAutomatically: after one of these updates the persistence context still
 * holds the User as it was before, with the old retailer values. Clearing it
 * makes the next read in the same transaction see what was just written.
 */
public interface RetailerRepository extends Repository<User, Integer> {

    /**
     * The account, locked until the transaction ends. Placing a credit order and
     * approving one both take this lock, so two orders sent at the same moment
     * are checked one after the other against the same limit instead of both
     * passing a check that only one of them should.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    User lockById(@Param("id") int id);

    @Query("select u from User u where u.id = :id")
    User findById(@Param("id") int id);

    @Query("select u from User u where u.retailerstatus is not null order by u.retailerappliedat desc nulls last, u.id desc")
    List<User> findAllRetailers();

    @Query("select u from User u where u.retailerstatus = :status order by u.retailerappliedat desc nulls last, u.id desc")
    List<User> findAllByRetailerStatus(@Param("status") String status);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_user set retailerstatus = 'PENDING', retailerbusiness = :business, "
            + "retailerappliedat = :now, retailernote = null where id = :id", nativeQuery = true)
    int apply(@Param("id") int id, @Param("business") String business, @Param("now") Timestamp now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_user set retailerstatus = 'APPROVED', creditlimit = :limit, "
            + "retailerapprovedat = :now, retailerapprovedby = :by, retailernote = null where id = :id",
            nativeQuery = true)
    int approve(@Param("id") int id, @Param("limit") int limit, @Param("now") Timestamp now, @Param("by") String by);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_user set retailerstatus = :status, retailernote = nullif(:note, '') where id = :id",
            nativeQuery = true)
    int setStatus(@Param("id") int id, @Param("status") String status, @Param("note") String note);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update tbl_user set creditlimit = :limit where id = :id", nativeQuery = true)
    int setLimit(@Param("id") int id, @Param("limit") int limit);
}
