package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Paybill;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaybillRepository extends JpaRepository<Paybill, Integer> {
    /** Safaricom re-sends confirmations; a transaction id is only ever counted once. */
    boolean existsByTransid(String transid);
}
