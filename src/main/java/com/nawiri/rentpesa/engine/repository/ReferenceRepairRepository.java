package com.nawiri.rentpesa.engine.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Looks up an order reference that V6 had to reissue.
 *
 * V6 added a unique index on the order number. Where two existing orders
 * already shared one, it kept the older and reissued the newer, recording both
 * values in {@code tbl_reference_repair}. That is the right call for the
 * database - but it changes a number a customer may already have been given,
 * and the first they would know of it is their own order saying "we could not
 * find that order".
 *
 * So tracking falls back to here. A customer quoting a reference that was
 * reissued still reaches their order; the phone check then applies exactly as
 * it would have done.
 *
 * Not a JPA entity on purpose: the table is created by a migration, nothing
 * writes to it from Java, and Hibernate runs in validate mode - a table it does
 * not know about is a table it cannot disagree with.
 */
@Repository
@RequiredArgsConstructor
@Slf4j
public class ReferenceRepairRepository {

    private final NamedParameterJdbcTemplate jdbc;

    /**
     * The order a reissued reference used to belong to.
     *
     * @return the order's id, or null if this reference was never reissued
     */
    public Integer orderIdForOldReference(String oldReference) {
        if (oldReference == null || oldReference.isBlank()) {
            return null;
        }
        try {
            return jdbc.queryForObject(
                    "SELECT orderfk FROM tbl_reference_repair " +
                    "WHERE field = 'orderid' AND lower(oldvalue) = lower(:ref) " +
                    "ORDER BY id DESC LIMIT 1",
                    new MapSqlParameterSource("ref", oldReference.trim()),
                    Integer.class);
        } catch (org.springframework.dao.EmptyResultDataAccessException notRepaired) {
            return null;
        } catch (RuntimeException exception) {
            // The table may not exist yet on a database that has not run V6.
            // Tracking should degrade to "not found", never to a 500.
            log.debug("Could not check the reference repair table", exception);
            return null;
        }
    }
}
