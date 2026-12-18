package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Setting;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.SettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The shop's own settings.
 *
 * Every key this shop may set is listed in ALLOWED below, with the kind of
 * value it takes. A settings endpoint that writes whatever keys arrive is a
 * settings endpoint that writes whatever an attacker sends, and a free-text
 * "true" that nothing validates is a switch that silently stops working the day
 * somebody types "yes".
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SettingsService {

    private final SettingRepository settingRepository;

    private enum Kind { TEXT, FLAG, NUMBER }

    /** The only keys that may be written, and what each accepts. */
    private static final Map<String, Kind> ALLOWED = new LinkedHashMap<>();
    static {
        ALLOWED.put("shop.name", Kind.TEXT);
        ALLOWED.put("shop.phone", Kind.TEXT);
        ALLOWED.put("shop.email", Kind.TEXT);
        ALLOWED.put("shop.address", Kind.TEXT);
        ALLOWED.put("stock.low_threshold", Kind.NUMBER);
        ALLOWED.put("notify.order.sms", Kind.FLAG);
        ALLOWED.put("notify.order.email", Kind.FLAG);
        ALLOWED.put("notify.lowstock.email", Kind.FLAG);
        // Flash-sale levers (V15).
        ALLOWED.put("checkout.pay_on_delivery_enabled", Kind.FLAG);
        ALLOWED.put("checkout.unpaid_hold_minutes", Kind.NUMBER);
        // Retailer credit (V13/V14).
        ALLOWED.put("retailer.enabled", Kind.FLAG);
        ALLOWED.put("retailer.default_credit_limit", Kind.NUMBER);
        ALLOWED.put("retailer.max_units_per_line", Kind.NUMBER);
        ALLOWED.put("retailer.pending_hold_hours", Kind.NUMBER);
        // Promo codes and watchlist texts (V16).
        ALLOWED.put("promo.enabled", Kind.FLAG);
        ALLOWED.put("watchlist.sms_enabled", Kind.FLAG);
        ALLOWED.put("watchlist.max_sms_per_run", Kind.NUMBER);
    }

    /**
     * Allowed range for each NUMBER setting. The 1-500 that suited a low-stock
     * threshold is meaningless for a credit limit in shillings, so each number
     * says what makes sense for it.
     */
    private static final Map<String, int[]> RANGES = new LinkedHashMap<>();
    static {
        RANGES.put("stock.low_threshold", new int[]{1, 500});
        // Below 5 minutes a customer cannot finish the M-Pesa prompt; above two
        // hours an abandoned order sits on stock for most of a flash sale.
        RANGES.put("checkout.unpaid_hold_minutes", new int[]{5, 120});
        // 0 is allowed: an approved retailer with no limit cannot order yet.
        RANGES.put("retailer.default_credit_limit", new int[]{0, 10_000_000});
        RANGES.put("retailer.max_units_per_line", new int[]{1, 1000});
        RANGES.put("retailer.pending_hold_hours", new int[]{1, 720});
        // Every watchlist text is paid for; 0 sends none without losing the lists.
        RANGES.put("watchlist.max_sms_per_run", new int[]{0, 5000});
    }

    /** Used when a key has never been written. Never "off" by accident. */
    private static final Map<String, String> DEFAULTS = new LinkedHashMap<>();
    static {
        DEFAULTS.put("shop.name", "KilaKitu");
        DEFAULTS.put("shop.phone", "");
        DEFAULTS.put("shop.email", "");
        DEFAULTS.put("shop.address", "");
        DEFAULTS.put("stock.low_threshold", "5");
        DEFAULTS.put("notify.order.sms", "true");
        DEFAULTS.put("notify.order.email", "true");
        DEFAULTS.put("notify.lowstock.email", "false");
        DEFAULTS.put("checkout.pay_on_delivery_enabled", "true");
        DEFAULTS.put("checkout.unpaid_hold_minutes", "30");
        DEFAULTS.put("retailer.enabled", "true");
        DEFAULTS.put("retailer.default_credit_limit", "25000");
        DEFAULTS.put("retailer.max_units_per_line", "50");
        DEFAULTS.put("retailer.pending_hold_hours", "48");
        DEFAULTS.put("promo.enabled", "true");
        DEFAULTS.put("watchlist.sms_enabled", "true");
        DEFAULTS.put("watchlist.max_sms_per_run", "200");
    }

    @Transactional(readOnly = true)
    public Map<String, String> all() {
        Map<String, String> out = new LinkedHashMap<>(DEFAULTS);
        // Keys in the table that are no longer in ALLOWED are ignored rather
        // than returned: an old key still being served is a setting the shop
        // thinks it has and the code no longer reads.
        for (Setting s : settingRepository.findAll()) {
            if (ALLOWED.containsKey(s.getSkey())) {
                out.put(s.getSkey(), s.getSvalue() == null ? "" : s.getSvalue());
            }
        }
        return out;
    }

    @Transactional(readOnly = true)
    public int lowStockThreshold() {
        try {
            int v = Integer.parseInt(all().getOrDefault("stock.low_threshold", "5").trim());
            // A threshold of 0 would mean nothing is ever low; 1000 would mean
            // everything is. Both make the warning useless.
            return Math.min(Math.max(v, 1), 500);
        } catch (NumberFormatException bad) {
            return 5;
        }
    }

    /**
     * A NUMBER setting, clamped to its allowed range. A value that is somehow
     * unreadable (edited by hand in the table) falls back to the default
     * rather than breaking checkout.
     */
    @Transactional(readOnly = true)
    public int number(String key) {
        int[] range = RANGES.getOrDefault(key, new int[]{Integer.MIN_VALUE, Integer.MAX_VALUE});
        String fallback = DEFAULTS.getOrDefault(key, "0");
        int v;
        try {
            v = Integer.parseInt(all().getOrDefault(key, fallback).trim());
        } catch (NumberFormatException bad) {
            v = Integer.parseInt(fallback);
        }
        return Math.min(Math.max(v, range[0]), range[1]);
    }

    @Transactional(readOnly = true)
    public boolean flag(String key) {
        return "true".equalsIgnoreCase(all().getOrDefault(key, "false").trim());
    }

    @Transactional
    public Map<String, String> save(Map<String, String> incoming, String actor) {
        if (incoming == null || incoming.isEmpty()) {
            throw new BadRequestException("No settings were sent to change");
        }
        Timestamp now = new Timestamp(System.currentTimeMillis());
        for (Map.Entry<String, String> e : incoming.entrySet()) {
            String key = e.getKey();
            Kind kind = ALLOWED.get(key);
            if (kind == null) {
                throw new BadRequestException("'" + key + "' is not a setting this shop has");
            }
            String value = validated(key, kind, e.getValue());
            settingRepository.save(Setting.builder()
                    .skey(key).svalue(value).updatedat(now).updatedby(actor).build());
            log.info("Setting {} changed by {}", key, actor);
        }
        return all();
    }

    private String validated(String key, Kind kind, String raw) {
        String value = raw == null ? "" : raw.trim();
        switch (kind) {
            case FLAG:
                if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                    throw new BadRequestException(key + " must be on or off");
                }
                return value.toLowerCase();
            case NUMBER:
                try {
                    int n = Integer.parseInt(value);
                    int[] range = RANGES.getOrDefault(key, new int[]{1, 500});
                    if (n < range[0] || n > range[1]) {
                        throw new BadRequestException(key + " must be between " + range[0] + " and " + range[1]);
                    }
                    return String.valueOf(n);
                } catch (NumberFormatException bad) {
                    throw new BadRequestException(key + " must be a whole number");
                }
            default:
                if (value.length() > 500) {
                    throw new BadRequestException(key + " is too long (500 characters at most)");
                }
                if (key.equals("shop.email") && !value.isEmpty() && !value.contains("@")) {
                    throw new BadRequestException("That does not look like an email address");
                }
                return value;
        }
    }
}
