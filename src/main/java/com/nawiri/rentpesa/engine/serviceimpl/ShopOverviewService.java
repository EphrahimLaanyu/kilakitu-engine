package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import com.nawiri.rentpesa.engine.service.DeliveryZoneService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One page that tells staff whether the shop is OK right now (V16): orders
 * waiting on someone, stock running out, deals and promo codes that are about
 * to misbehave, where pay on delivery is allowed, retailer applications and
 * credit waiting for a decision, and whether watchlist texts are going out.
 *
 * Every figure is read fresh from the database; nothing here is cached, so it
 * is the place to look during a flash sale. Each problem comes with the admin
 * page that fixes it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShopOverviewService {

    private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");

    private final JdbcTemplate jdbc;
    private final SettingsService settingsService;
    private final DeliveryZoneService deliveryZoneService;
    private final DealService dealService;
    private final PromoService promoService;
    private final WatchlistService watchlistService;

    @Transactional(readOnly = true)
    public ShopDtos.Overview overview() {
        long nowMs = System.currentTimeMillis();
        List<ShopDtos.Check> checks = new ArrayList<>();

        // ---- orders ----
        Map<String, Object> orders;
        try {
            Timestamp midnight = Timestamp.from(LocalDate.now(NAIROBI).atStartOfDay(NAIROBI).toInstant());
            orders = new LinkedHashMap<>();
            orders.put("today", count("select count(*) from tbl_order where orderdate >= ? and coalesce(paymenttag, '') <> 'Retailer credit'", midnight));
            orders.put("todayValue", count("select coalesce(sum(totalcost), 0) from tbl_order where orderdate >= ? "
                    + "and status in (2, 4) and coalesce(paymenttag, '') <> 'Retailer credit'", midnight));
            // Only orders that took stock (stockreserved). Unpaid orders placed before
            // the upgrade never reserved any, so they are not holding anything.
            long awaitingMpesa = count("select count(*) from tbl_order where status in (1, 3) and stockreserved = true "
                    + "and (stockreleased is null or stockreleased = false)");
            orders.put("awaitingMpesa", awaitingMpesa);
            int holdMinutes = settingsService.number("checkout.unpaid_hold_minutes");
            Timestamp overdue = new Timestamp(nowMs - Duration.ofMinutes(holdMinutes + 15L).toMillis());
            // The same orders PaymentReconciler expires: past the hold, still holding
            // stock, and no payment that might yet succeed. Any left here mean the
            // reconciler is not getting to them.
            long stuck = count("select count(*) from tbl_order o where o.status in (1, 3) and o.stockreserved = true "
                    + "and (o.stockreleased is null or o.stockreleased = false) and o.orderdate < ? "
                    + "and not exists (select 1 from tbl_payment p where p.orderfk = o.id "
                    + "and lower(coalesce(p.paymentstatus, '')) in ('pending', 'unverified', 'success', ?))",
                    overdue, MpesaServiceImpl.UNCONFIRMED_PUSH.toLowerCase(java.util.Locale.ROOT));
            orders.put("unpaidPastHold", stuck);
            long podOpen = count("select count(*) from tbl_order where status = 2 "
                    + "and coalesce(fulfilmentstatus, 'PLACED') not in ('DELIVERED', 'CANCELLED', 'RETURNED')");
            orders.put("payOnDeliveryOpen", podOpen);
            long toShip = count("select count(*) from tbl_order where status = 4 and coalesce(paymenttag, '') <> 'Retailer credit' "
                    + "and coalesce(fulfilmentstatus, 'PLACED') in ('PLACED', 'CONFIRMED', 'PACKED')");
            orders.put("paidToDispatch", toShip);
            long oldToShip = count("select count(*) from tbl_order where status = 4 and coalesce(paymenttag, '') <> 'Retailer credit' "
                    + "and coalesce(fulfilmentstatus, 'PLACED') in ('PLACED', 'CONFIRMED', 'PACKED') and orderdate < ?",
                    new Timestamp(nowMs - Duration.ofDays(2).toMillis()));
            orders.put("paidToDispatchOver2Days", oldToShip);
            if (stuck > 0) {
                checks.add(new ShopDtos.Check("problem", "Orders", stuck + " unpaid M-Pesa order(s) are still holding stock "
                        + "past the " + holdMinutes + "-minute hold. The payment check may not be running.", "/orders"));
            }
            if (oldToShip > 0) {
                checks.add(new ShopDtos.Check("warning", "Orders", oldToShip + " paid order(s) have waited over 2 days "
                        + "to be dispatched.", "/orders"));
            } else if (toShip > 0) {
                checks.add(new ShopDtos.Check("info", "Orders", toShip + " paid order(s) are waiting to be packed or dispatched.",
                        "/orders"));
            }
        } catch (RuntimeException exception) {
            log.error("Overview: orders section failed", exception);
            orders = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Orders", "Could not load order figures right now.", "/orders"));
        }

        // ---- stock ----
        Map<String, Object> stock;
        try {
            int low = settingsService.lowStockThreshold();
            stock = new LinkedHashMap<>();
            long outOfStock = count("select count(*) from tbl_product where status = 1 and quantity <= 0");
            stock.put("outOfStock", outOfStock);
            stock.put("lowThreshold", low);
            List<Map<String, Object>> lowList = jdbc.queryForList("select id, name, quantity from tbl_product "
                    + "where status = 1 and quantity > 0 and quantity <= ? order by quantity asc, id desc limit 10", low);
            stock.put("low", lowList);
            stock.put("lowCount", count("select count(*) from tbl_product where status = 1 and quantity > 0 and quantity <= ?", low));
            if (!lowList.isEmpty()) {
                checks.add(new ShopDtos.Check("warning", "Stock", stock.get("lowCount") + " product(s) at or below "
                        + low + " units, e.g. " + lowList.get(0).get("name") + " (" + lowList.get(0).get("quantity") + " left).",
                        "/stocklevels"));
            }
        } catch (RuntimeException exception) {
            log.error("Overview: stock section failed", exception);
            stock = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Stock", "Could not load stock figures right now.", "/stocklevels"));
        }

        // ---- deals ----
        Map<String, Object> deals;
        try {
            List<ShopDtos.DealRow> live = dealService.list("LIVE");
            List<ShopDtos.DealRow> upcoming = dealService.list("UPCOMING");
            deals = new LinkedHashMap<>();
            deals.put("live", live);
            deals.put("upcoming", upcoming);
            deals.put("unitsSoldLive", live.stream().mapToInt(ShopDtos.DealRow::soldUnits).sum());
            for (ShopDtos.DealRow d : live) {
                for (String w : d.warnings()) {
                    checks.add(new ShopDtos.Check("warning", "Deals", d.productName() + ": " + w, "/deals"));
                }
                if (d.left() > 0 && d.left() <= 3) {
                    checks.add(new ShopDtos.Check("info", "Deals", d.productName() + " has only " + d.left()
                            + " left at the deal price.", "/deals"));
                }
            }
            for (ShopDtos.DealRow d : upcoming) {
                for (String w : d.warnings()) {
                    checks.add(new ShopDtos.Check("warning", "Deals", "Upcoming deal on " + d.productName() + ": " + w, "/deals"));
                }
            }
        } catch (RuntimeException exception) {
            log.error("Overview: deals section failed", exception);
            deals = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Deals", "Could not load deals right now.", "/deals"));
        }

        // ---- promo codes ----
        Map<String, Object> promos;
        try {
            List<ShopDtos.PromoRow> promoRows = promoService.list();
            promos = new LinkedHashMap<>();
            List<ShopDtos.PromoRow> active = promoRows.stream().filter(p -> "ACTIVE".equals(p.state())).toList();
            promos.put("enabled", settingsService.flag("promo.enabled"));
            promos.put("active", active);
            promos.put("scheduled", promoRows.stream().filter(p -> "SCHEDULED".equals(p.state())).count());
            promos.put("discountGivenActive", active.stream().mapToLong(ShopDtos.PromoRow::totalDiscount).sum());
            if (!settingsService.flag("promo.enabled") && !active.isEmpty()) {
                checks.add(new ShopDtos.Check("warning", "Promo codes", "Promo codes are switched off in Settings, so "
                        + active.size() + " active code(s) are refused at checkout.", "/setting"));
            }
            for (ShopDtos.PromoRow p : active) {
                if (p.maxUses() != null && p.maxUses() - p.uses() <= Math.max(3, p.maxUses() / 10)) {
                    checks.add(new ShopDtos.Check("info", "Promo codes", p.code() + " has " + (p.maxUses() - p.uses())
                            + " use(s) left of " + p.maxUses() + ".", "/promos"));
                }
                if (p.endsAt().toEpochMilli() - nowMs < Duration.ofHours(24).toMillis()) {
                    checks.add(new ShopDtos.Check("info", "Promo codes", p.code() + " expires within 24 hours.", "/promos"));
                }
            }
        } catch (RuntimeException exception) {
            log.error("Overview: promo codes section failed", exception);
            promos = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Promo codes", "Could not load promo codes right now.", "/promos"));
        }

        // ---- pay on delivery ----
        Map<String, Object> pod;
        try {
            pod = new LinkedHashMap<>();
            boolean podOn = settingsService.flag("checkout.pay_on_delivery_enabled");
            List<String> allowed = new ArrayList<>();
            List<String> blocked = new ArrayList<>();
            for (DeliveryZone z : deliveryZoneService.findAllActive()) {
                (z.isPayondelivery() ? allowed : blocked).add(z.getName());
            }
            pod.put("shopWide", podOn);
            pod.put("allowedZones", allowed);
            pod.put("blockedZones", blocked);
            if (!podOn) {
                checks.add(new ShopDtos.Check("info", "Pay on delivery", "Pay on delivery is OFF for the whole shop "
                        + "(Settings). Every customer must pay by M-Pesa.", "/setting"));
            } else if (allowed.isEmpty()) {
                checks.add(new ShopDtos.Check("warning", "Pay on delivery", "Pay on delivery is on in Settings but no "
                        + "delivery zone allows it, so nobody can use it.", "/deliveryzones"));
            }
        } catch (RuntimeException exception) {
            log.error("Overview: pay-on-delivery section failed", exception);
            pod = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Pay on delivery", "Could not load pay-on-delivery settings right now.", "/deliveryzones"));
        }

        // ---- retailers ----
        Map<String, Object> retailers;
        try {
            retailers = new LinkedHashMap<>();
            boolean retailOn = settingsService.flag("retailer.enabled");
            long applications = count("select count(*) from tbl_user where retailerstatus = 'PENDING'");
            long approved = count("select count(*) from tbl_user where retailerstatus = 'APPROVED'");
            long pendingCredit = count("select count(*) from tbl_order where paymenttag = 'Retailer credit' and status = 5 "
                    + "and (stockreleased is null or stockreleased = false)");
            long owed = count("select coalesce(sum(balance), 0) from tbl_order where paymenttag = 'Retailer credit' "
                    + "and status = 6 and (stockreleased is null or stockreleased = false)");
            long overdueCredit = count("select count(*) from tbl_order where paymenttag = 'Retailer credit' and status = 6 "
                    + "and balance > 0 and (stockreleased is null or stockreleased = false) and orderdate < ?",
                    new Timestamp(nowMs - Duration.ofDays(30).toMillis()));
            retailers.put("enabled", retailOn);
            retailers.put("applicationsWaiting", applications);
            retailers.put("approvedRetailers", approved);
            retailers.put("creditOrdersWaiting", pendingCredit);
            retailers.put("creditOwed", owed);
            retailers.put("creditOver30Days", overdueCredit);
            if (applications > 0) {
                checks.add(new ShopDtos.Check("warning", "Retailers", applications + " retailer application(s) waiting for a decision.",
                        "/retailers"));
            }
            if (pendingCredit > 0) {
                checks.add(new ShopDtos.Check("warning", "Retailers", pendingCredit + " credit order(s) waiting for approval. "
                        + "Their stock is held until approved or rejected.", "/retailers"));
            }
            if (overdueCredit > 0) {
                checks.add(new ShopDtos.Check("warning", "Retailers", overdueCredit + " approved credit order(s) still owe "
                        + "money after 30 days.", "/retailers"));
            }
            if (!retailOn) {
                checks.add(new ShopDtos.Check("info", "Retailers", "The retailer programme is switched off in Settings.", "/setting"));
            }
        } catch (RuntimeException exception) {
            log.error("Overview: retailers section failed", exception);
            retailers = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Retailers", "Could not load retailer figures right now.", "/retailers"));
        }

        // ---- watchlist ----
        Map<String, Object> watchlist;
        try {
            ShopDtos.WatchlistStats watch = watchlistService.stats();
            watchlist = new LinkedHashMap<>();
            watchlist.put("stats", watch);
            watchlist.put("lastRun", watchlistService.lastRun());
            if (!watch.smsEnabled() && watch.watches() > 0) {
                checks.add(new ShopDtos.Check("info", "Watchlist", "Watchlist texts are off in Settings; " + watch.watches()
                        + " watch(es) are waiting.", "/setting"));
            }
        } catch (RuntimeException exception) {
            log.error("Overview: watchlist section failed", exception);
            watchlist = new LinkedHashMap<>();
            checks.add(new ShopDtos.Check("problem", "Watchlist", "Could not load watchlist figures right now.", "/setting"));
        }

        if (checks.stream().noneMatch(c -> c.level().equals("problem") || c.level().equals("warning"))) {
            checks.add(0, new ShopDtos.Check("ok", "Shop", "Nothing needs attention right now.", "/dashboard"));
        }
        checks.sort((a, b) -> Integer.compare(rank(a.level()), rank(b.level())));
        return new ShopDtos.Overview(Instant.ofEpochMilli(nowMs), checks, orders, stock, deals, promos, pod,
                retailers, watchlist);
    }

    private static int rank(String level) {
        return switch (level) {
            case "problem" -> 0;
            case "warning" -> 1;
            case "info" -> 2;
            default -> 3;
        };
    }

    private long count(String sql, Object... args) {
        Number n = jdbc.queryForObject(sql, Number.class, args);
        return n == null ? 0 : n.longValue();
    }
}
