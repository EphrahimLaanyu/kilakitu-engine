package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Setting;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SettingRepository extends JpaRepository<Setting, String> {
}
