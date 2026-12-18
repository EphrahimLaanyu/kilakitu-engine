package com.nawiri.rentpesa.engine.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

/**
 * An in-process cache for the catalogue reads the storefront makes on
 * essentially every page load.
 *
 * There was no caching at all: every visitor browsing products, and every
 * single product page, went straight to Postgres. That is the single biggest
 * lever for surviving a real traffic spike without touching the database
 * tier, so it comes first.
 *
 * Nothing that decides money, stock or order state reads through this cache.
 * OrderServiceImpl and the M-Pesa settlement path call ProductRepository
 * directly - never ProductService - and the stock reservation itself
 * (ProductRepository#reserveStock) is a single atomic UPDATE ... WHERE
 * quantity >= :quantity statement that always hits the real row. A customer
 * can never check out against a stale cached price or a stale cached stock
 * count; the worst a stale cache entry can do is show a product on the
 * browse page a few seconds after it changed.
 *
 * Entries also expire well before a human would notice the lag (60 seconds),
 * which matters because of one path that bypasses the application entirely:
 * deploy/fix-product-data.sql and similar hand-run SQL fixes write straight to
 * Postgres over psql, so nothing in this process gets a chance to evict a
 * cache entry for a row changed that way. The write paths inside the
 * application (ProductServiceImpl#save/edit/copy/delete/updateStatus/
 * editImage/uploadCsv) evict immediately, so admins editing a product in the
 * normal way see the change on the next request, not after 60 seconds - the
 * TTL is only the safety net for changes made outside the application.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    /** Backs ProductServiceImpl#findAllApproved(page, size) - the storefront's main browse/paging endpoint. */
    public static final String PRODUCTS_APPROVED_CACHE = "productsApproved";

    /** Backs ProductServiceImpl#findById(id) - the product detail page. */
    public static final String PRODUCT_BY_ID_CACHE = "productById";

    @Bean
    public CacheManager cacheManager() {
        CaffeineCacheManager manager = new CaffeineCacheManager(PRODUCTS_APPROVED_CACHE, PRODUCT_BY_ID_CACHE);
        manager.setCaffeine(Caffeine.newBuilder()
                .expireAfterWrite(60, TimeUnit.SECONDS)
                // The whole catalogue is at most a few hundred products (see
                // ProductServiceImpl.MAX_UNPAGED_RESULTS); this is comfortably
                // more entries than any real traffic pattern will produce, so
                // it is a safety ceiling against an unbounded page/size query,
                // not a limit that is expected to actually evict anything.
                .maximumSize(2_000));
        return manager;
    }
}
