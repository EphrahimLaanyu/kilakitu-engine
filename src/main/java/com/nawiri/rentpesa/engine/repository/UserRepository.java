package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Integer> {
    Optional<User> findByEmail(String email);
    User findByPhone(String phone);
    Optional<User> findByEmailAndOtp(String email, String otp);

    List<User> findAllByRolesAndStatus(String role, int status);

    /** Every customer, whatever their verification state. */
    List<User> findAllByRoles(String role);

    /** Counting without loading every row - the dashboard used to fetch them all. */
    long countByRolesAndStatus(String roles, int status);

    long countByRoleIn(Collection<Role> roles);
}
