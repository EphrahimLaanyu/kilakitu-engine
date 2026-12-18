package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.LandingPage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LandingPageRepository extends JpaRepository<LandingPage, Integer> {
    List<LandingPage> findAllByStatus(int status);
}
