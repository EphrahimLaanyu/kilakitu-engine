package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.Blog;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface BlogService {
    List<Blog> findAll();
    List<Blog> findAllApproved();
    Blog findById(int id);
    Blog save(String username, String title, String subtitle, String description, MultipartFile articleImage);
    Blog edit(int id, String title, String subtitle, String description);

    Blog delete(int id, int status);
}
