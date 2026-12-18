package com.nawiri.rentpesa.engine.repository;

import com.nawiri.rentpesa.engine.entity.Blog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BlogRepository extends JpaRepository<Blog, Integer> {
    Blog findById(int id);
    List<Blog> findAllByStatus(int status);
}
