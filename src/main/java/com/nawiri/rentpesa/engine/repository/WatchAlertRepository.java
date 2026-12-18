package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.WatchAlert;
import org.springframework.data.jpa.repository.JpaRepository;

import java.sql.Timestamp;

public interface WatchAlertRepository extends JpaRepository<WatchAlert, Integer> {

    long countBySentatAfter(Timestamp since);

    long countByKindAndSentatAfter(String kind, Timestamp since);
}
