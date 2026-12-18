package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.LipaMdogo;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface LipaMdogoRepository extends JpaRepository<LipaMdogo, Integer> {

    LipaMdogo findByPhone(String phone);

    @Query("SELECT i FROM LipaMdogo i WHERE lower(i.name) LIKE lower(concat('%', :name, '%'))")
    Page<LipaMdogo> findByNameIgnoreCase(String name, Pageable pageable);
}
