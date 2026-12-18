package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.TrustedDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

@Repository
public interface TrustedDeviceRepository extends JpaRepository<TrustedDevice, Integer> {
    TrustedDevice findByTokenhash(String tokenhash);

    List<TrustedDevice> findAllByUserfkOrderByLastusedatDesc(int userfk);

    // Derived delete queries run no transaction of their own. Without this they
    // throw at runtime, and a caller that swallows the error would look like it
    // had cleared the devices when it had not.
    @Transactional
    void deleteAllByExpiresatBefore(Timestamp cutoff);

    /** Used when an account is recovered: every previously trusted device loses that trust. */
    @Transactional
    void deleteAllByUserfk(int userfk);
}
