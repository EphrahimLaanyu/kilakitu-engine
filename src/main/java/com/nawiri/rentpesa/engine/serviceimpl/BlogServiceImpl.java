package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Blog;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.BlogRepository;
import com.nawiri.rentpesa.engine.service.BlogService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class BlogServiceImpl implements BlogService {
    private final BlogRepository blogRepository;

    @Value("${upload.path}")
    private String UPLOAD_PATH;

    @Override
    public List<Blog> findAll() {
        return blogRepository.findAll();
    }

    @Override
    public List<Blog> findAllApproved() {
        return blogRepository.findAllByStatus(1);
    }

    @Override
    public Blog findById(int id) {
        Blog blog = blogRepository.findById(id);
        if (blog == null) throw new EntityNotFoundException("The blog is not found");
        return blog;
    }

    @Override
    public Blog save(String username, String title, String subtitle, String description, MultipartFile coverImage) {
        String cleanUsername = cleanRequired(username, "Author");
        String cleanTitle = cleanRequired(title, "Title");
        String cleanSubtitle = cleanRequired(subtitle, "Subtitle");
        String cleanDescription = cleanRequired(description, "Description");
        String coverImageName = storeArticleImage(coverImage);

        Blog blog = Blog.builder()
                .username(cleanUsername)
                .title(cleanTitle)
                .subtitle(cleanSubtitle)
                .description(cleanDescription)
                .status(0)
                .articleimage(coverImageName)
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();
        return blogRepository.save(blog);
    }

    @Override
    public Blog edit(int id, String title, String subtitle, String description) {
        Blog blog = blogRepository.findById(id);
        if (blog == null) throw new EntityNotFoundException("The blog is not found");

        blog.setTitle(cleanRequired(title, "Title"));
        blog.setSubtitle(cleanRequired(subtitle, "Subtitle"));
        blog.setDescription(cleanRequired(description, "Description"));

        return blogRepository.save(blog);
    }

    @Override
    public Blog delete(int id, int status) {
        Blog article = blogRepository.findById(id);
        if (article == null) throw new EntityNotFoundException("The article does not exist");
        article.setStatus(status);
        return blogRepository.save(article);
    }

    private String storeArticleImage(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 2_000_000) {
            throw new BadRequestException("The article image must be smaller than 2 MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw new BadRequestException("Only image files are supported");
        }

        String originalName = Optional.ofNullable(file.getOriginalFilename()).orElse("article-image");
        originalName = Paths.get(originalName).getFileName().toString()
                .replaceAll("[^A-Za-z0-9._-]", "");
        if (originalName.isBlank()) {
            originalName = "article-image";
        }

        String storedName = System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8)
                + "_" + originalName;
        Path uploadDirectory = Paths.get(UPLOAD_PATH).toAbsolutePath().normalize();
        Path destination = uploadDirectory.resolve(storedName).normalize();
        if (!destination.startsWith(uploadDirectory)) {
            throw new BadRequestException("The image filename is invalid");
        }

        try {
            Files.createDirectories(uploadDirectory);
            file.transferTo(destination);
        } catch (IOException exception) {
            log.error("Could not store article image {}", originalName, exception);
            throw new BadRequestException("The article image could not be stored");
        }
        return storedName;
    }

    private String cleanRequired(String value, String fieldName) {
        if (value == null || value.trim().isEmpty()) {
            throw new BadRequestException(fieldName + " is required");
        }
        return value.trim();
    }
}
