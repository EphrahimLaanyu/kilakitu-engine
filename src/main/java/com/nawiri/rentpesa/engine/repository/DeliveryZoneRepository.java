package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface DeliveryZoneRepository extends JpaRepository<DeliveryZone, Integer> {
    List<DeliveryZone> findAllByStatusOrderByPriorityAscFeeAsc(int status);
    DeliveryZone findByCodeIgnoreCase(String code);

    /** Everything, retired included, in the order the admin screen shows it. */
    List<DeliveryZone> findAllByOrderByPriorityAscFeeAsc();
}
