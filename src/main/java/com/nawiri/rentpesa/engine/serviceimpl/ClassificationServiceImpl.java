package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Classification;
import com.nawiri.rentpesa.engine.repository.ClassificationRepository;
import com.nawiri.rentpesa.engine.service.ClassificationService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ClassificationServiceImpl implements ClassificationService {
    private final ClassificationRepository classificationRepository;
    private final JdbcTemplate jdbcTemplate;

    /**
     * Storefront collections a product can be placed in. Saving a product
     * requires one to exist, and nothing in the application can create one, so
     * on an empty database the shop could never list its first item.
     *
     * These are exactly the collections on the live shop (read from
     * /api/kilakitu/v1/classification/findAll on 19 Sep 2026), ids included,
     * so imported products land in the same collections. The ids must not
     * change: the admin defaults new products to 3, the storefront strikes
     * through the price for 4, and priority 0 ("None") is hidden from the
     * storefront.
     *
     * ON CONFLICT DO NOTHING makes this safe to run on every boot and from two
     * engines at once, and means existing rows are never touched.
     */
    private static final Object[][] DEFAULTS = {
            {1, "None", "fa fa-cog left", 0},
            {2, "Featured", "fa fa-thumb-tack left", 1},
            {3, "Hot Deals", "fa fa-thumb-tack left", 2},
            {4, "Discounts", "fa fa-unlock-alt left", 3},
            {5, "Top Picks", "fa fa-paper-plane-o left", 4},
            {6, "Best Selling", "fa fa-shopping-bag left", 5},
            {7, "Most Reviews", "fa fa-clone left", 6},
            {8, "Frequently Searched", "fa fa-search left", 7},
    };

    @PostConstruct
    void seedDefaultClassifications() {
        // This method speaks PostgreSQL on purpose: ON CONFLICT so two engines
        // booting at once cannot collide, and setval so the identity sequence
        // ends up past the explicit ids. Neither exists in the in-memory H2 the
        // unit tests run against, where the schema comes from ddl-auto and
        // there is no shop to seed, so there is nothing to do there.
        if (!databaseIsPostgres()) {
            log.debug("Not PostgreSQL; skipping default storefront collections");
            return;
        }
        if (classificationRepository.count() > 0) {
            return;
        }
        int added = 0;
        for (Object[] c : DEFAULTS) {
            added += jdbcTemplate.update(
                    "INSERT INTO tbl_classification (id, name, icon, priority, status) VALUES (?, ?, ?, ?, 1) "
                            + "ON CONFLICT (id) DO NOTHING",
                    c[0], c[1], c[2], c[3]);
        }
        // Rows were inserted with explicit ids, so move the identity sequence
        // past them or the first classification created later would collide.
        jdbcTemplate.queryForObject(
                "SELECT setval(pg_get_serial_sequence('tbl_classification', 'id'), "
                        + "(SELECT COALESCE(MAX(id), 1) FROM tbl_classification))", Long.class);
        if (added > 0) {
            log.info("Seeded {} default storefront collections", added);
        }
    }

    /**
     * True only when the connection really is PostgreSQL. H2 in PostgreSQL
     * compatibility mode still reports itself as H2, which is what we want:
     * the mode does not implement ON CONFLICT or setval.
     */
    private boolean databaseIsPostgres() {
        try {
            String product = jdbcTemplate.execute((ConnectionCallback<String>) connection ->
                    connection.getMetaData().getDatabaseProductName());
            return product != null && product.toLowerCase().contains("postgresql");
        } catch (Exception e) {
            log.warn("Could not read the database product name; skipping default collections. Cause: {}",
                    e.getMessage());
            return false;
        }
    }


    @Override
    public List<Classification> findAll() {
        return classificationRepository.findAll();
    }

    @Override
    public List<Classification> findAllByStatus() {
        return classificationRepository.findAllByStatusOrderByPriority(1).
                stream().
                filter(e -> e.getPriority() != 0).collect(Collectors.toList());
    }
}

