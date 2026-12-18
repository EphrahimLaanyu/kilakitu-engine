package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Classification;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ClassificationRepository extends JpaRepository<Classification, Integer> {
    List<Classification> findAllByStatusOrderByPriority(int status);
    Classification findByName(String name);
}
