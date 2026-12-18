package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.EditProduct;
import com.nawiri.rentpesa.engine.dto.PropertyPaginationDTO;
import com.nawiri.rentpesa.engine.dto.SaveProduct;
import com.nawiri.rentpesa.engine.entity.Blog;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.ProductCategory;
import com.nawiri.rentpesa.engine.service.BlogService;
import com.nawiri.rentpesa.engine.service.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/blog")
public class BlogController {
    private final BlogService blogService;

    @PostMapping("/save")
    public ResponseEntity<Blog> saveBlog(
            @RequestParam("username") String username,
            @RequestParam("title") String title,
            @RequestParam("subtitle") String subtitle,
            @RequestParam("description") String description,
            @RequestParam("articleimage") MultipartFile articleimage) {
        log.info("Saving blog article titled '{}' for {}", title, username);
        return ResponseEntity.ok(blogService.save(username, title, subtitle, description, articleimage));
    }

    @PutMapping("/edit")
    public ResponseEntity<Blog> saveBlog(
            @RequestParam("id") int id,
            @RequestParam("title") String title,
            @RequestParam("subtitle") String subtitle,
            @RequestParam("description") String description) {
        log.info("Updating blog article {}", id);
        return ResponseEntity.ok(blogService.edit(id, title, subtitle, description));
    }

    @GetMapping("/findAll")
    public ResponseEntity<List<Blog>> findAll() {
        return ResponseEntity.ok(blogService.findAll());
    }
    @GetMapping("/findAllApproved")
    public ResponseEntity<List<Blog>> findAllApproved() {
        return ResponseEntity.ok(blogService.findAllApproved());
    }

    @GetMapping("/findById")
    public ResponseEntity<Blog> findById(@RequestParam("id") int id) {
        log.info("findById {}", id);
        return ResponseEntity.ok(blogService.findById(id));
    }

    @DeleteMapping("/delete")
    public ResponseEntity<Blog> edit(@RequestParam("id") int id, @RequestParam("status") int status) {
        return ResponseEntity.ok(blogService.delete(id, status));
    }
}
