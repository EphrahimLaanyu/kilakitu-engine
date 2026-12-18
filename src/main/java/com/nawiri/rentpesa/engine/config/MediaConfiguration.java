package com.nawiri.rentpesa.engine.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Serves uploaded product, blog and application images over HTTP.
 *
 * Until now nothing did. Uploads were written to the directory named by
 * upload.path and then never exposed, while the browser asked for them at the
 * site root. That only appeared to work while the web root and the upload
 * directory happened to be the same folder, which also meant every deployment
 * that replaced the site deleted the shop's photographs.
 *
 * The route sits under the existing /api prefix on purpose: whatever already
 * proxies the API to this application now carries the images too, so no web
 * server configuration has to change for them to load.
 */
@Configuration
public class MediaConfiguration implements WebMvcConfigurer {

    public static final String MEDIA_PATTERN = "/api/kilakitu/v1/media/**";

    private final String uploadPath;

    public MediaConfiguration(@Value("${upload.path:./uploads}") String uploadPath) {
        this.uploadPath = uploadPath;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path directory = Paths.get(uploadPath).toAbsolutePath().normalize();
        // Path.toUri() only appends the trailing separator for a directory that
        // already exists, and on a fresh server it does not yet. Without that
        // separator Spring reads the last segment as a filename prefix and every
        // image 404s, so the separator is added here rather than assumed.
        String location = directory.toUri().toString();
        if (!location.endsWith("/")) {
            location = location + "/";
        }
        registry.addResourceHandler(MEDIA_PATTERN)
                .addResourceLocations(location)
                // Stored names carry a timestamp and a random suffix, so a given
                // URL always denotes the same bytes and can be cached hard.
                .setCacheControl(CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic())
                .resourceChain(true)
                .addResolver(new ProductImagesOnly());
    }

    /**
     * Serves product photographs and nothing else.
     *
     * Lipa Mdogo Mdogo applications used to write the applicant's national ID
     * or payslip into this same directory. New applications go somewhere
     * private, but documents already written there on a running server cannot
     * be moved by a code change, so they are refused here by name as well.
     *
     * The extension allowlist is the same idea from the other direction: only
     * things that are meant to be pictures leave this directory, so a stray
     * file dropped in it - a database dump, an .env, a backup - is never served.
     */
    static final class ProductImagesOnly extends PathResourceResolver {

        /** The prefix Lipa Mdogo Mdogo documents were stored under. */
        private static final String APPLICATION_DOCUMENT_PREFIX = "application_";

        private static final Set<String> IMAGE_EXTENSIONS =
                Set.of("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp", "svg");

        @Override
        protected Resource getResource(String resourcePath, Resource location) throws IOException {
            if (!isServable(resourcePath)) {
                return null;
            }
            return super.getResource(resourcePath, location);
        }

        private boolean isServable(String resourcePath) {
            if (resourcePath == null || resourcePath.isBlank()) {
                return false;
            }
            String name = resourcePath.substring(resourcePath.lastIndexOf('/') + 1)
                    .toLowerCase(Locale.ROOT);
            if (name.startsWith(APPLICATION_DOCUMENT_PREFIX)) {
                return false;
            }
            int dot = name.lastIndexOf('.');
            return dot > 0 && IMAGE_EXTENSIONS.contains(name.substring(dot + 1));
        }
    }
}
