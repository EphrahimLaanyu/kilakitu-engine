package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.ShopMetrics;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * The figures behind the admin dashboard.
 *
 * Written as plain SQL rather than through the repositories on purpose: every
 * one of these queries was run against a copy of the live database and its
 * answer checked by hand before it was put here. The screen this replaces
 * reported "Stock Levels Below 5 Units: 0" while 194 products were down to
 * their last few, and nobody could tell because the number came from somewhere
 * nobody could point at.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ShopMetricsService {

    @PersistenceContext
    private EntityManager em;

    private final SettingsService settingsService;

    /** Orders whose fulfilment has not started. Historic rows hold no status,
     *  so they count as placed - which is what they are. */
    private static final String NOT_STARTED =
            "coalesce(fulfilmentstatus,'PLACED') in ('PLACED','CONFIRMED')";

    private static final String FINISHED =
            "('DISPATCHED','DELIVERED','CANCELLED','RETURNED')";

    @Transactional(readOnly = true)
    public ShopMetrics shopMetrics() {
        return ShopMetrics.builder()
                .ordersToday(count("from tbl_order where orderdate >= date_trunc('day', now())"))
                .ordersThisWeek(count("from tbl_order where orderdate >= date_trunc('week', now())"))
                .ordersThisMonth(count("from tbl_order where orderdate >= date_trunc('month', now())"))

                // amountreceived, not totalcost: money Safaricom confirmed, not
                // money somebody was asked for. The difference is the whole
                // reason the payment work happened.
                .revenueToday(sum("amountreceived", "from tbl_order where orderdate >= date_trunc('day', now())"))
                .revenueThisWeek(sum("amountreceived", "from tbl_order where orderdate >= date_trunc('week', now())"))
                .revenueThisMonth(sum("amountreceived", "from tbl_order where orderdate >= date_trunc('month', now())"))

                .ordersAwaitingAction(count("from tbl_order where " + NOT_STARTED))
                .ordersPaidNotDispatched(count(
                        "from tbl_order where coalesce(amountreceived,0) > 0 "
                        + "and coalesce(fulfilmentstatus,'PLACED') not in " + FINISHED))
                .paymentsPending(count("from tbl_payment where lower(coalesce(paymentstatus,'')) in ('pending','unconfirmed')"))

                .productsVisible(count("from tbl_product where status = 1"))
                .productsOutOfStock(count("from tbl_product where status = 1 and quantity <= 0"))
                // The threshold is a setting now, not a 5 written into the
                // code. A shop selling laptops and a shop selling cables do not
                // agree on what "nearly out" means.
                .productsLowStock(count("from tbl_product where status = 1 and quantity between 1 and "
                        + settingsService.lowStockThreshold()))
                .lowStockThreshold(settingsService.lowStockThreshold())
                .productsWithoutImage(count(
                        "from tbl_product p where p.status = 1 and not exists ("
                        + "select 1 from tbl_product_images i where i.productfk = p.id "
                        + "and i.name is not null and btrim(i.name) <> '')"))

                .customersTotal(count("from tbl_user where roles = 'USER'"))
                .customersVerified(count("from tbl_user where roles = 'USER' and status = 1"))
                // Someone who filled in the form, never finished, and never
                // bought. Not a guest-checkout placeholder - those have orders.
                .customersStalledAtVerification(count(
                        "from tbl_user u where u.roles = 'USER' and u.status <> 1 "
                        + "and u.email is not null and btrim(u.email) <> '' "
                        + "and not exists (select 1 from tbl_order o where o.userfk = u.id)"))

                // How people are paying. Cash and pay-on-delivery orders show
                // nothing received because nothing has been received yet - the
                // screen says so rather than letting the shop look unpaid.
                .ordersByMpesa(count("from tbl_order where lower(coalesce(paymenttag,'')) like '%mpesa%'"))
                .ordersByCash(count("from tbl_order where lower(coalesce(paymenttag,'')) = 'cash'"))
                .ordersByPayOnDelivery(count("from tbl_order where lower(coalesce(paymenttag,'')) like '%delivery%'"))

                .recentOrders(recentOrders())
                .topCustomers(topCustomers())
                .newCustomers(newCustomers())
                .stalledCustomers(stalledCustomers())
                .build();
    }

    private List<ShopMetrics.RecentOrder> recentOrders() {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(
                "select o.orderid, coalesce(nullif(btrim(u.name),''), u.phone, 'unknown'), "
                + "       o.totalcost, coalesce(o.amountreceived,0), "
                + "       coalesce(o.paymenttag,''), coalesce(o.fulfilmentstatus,'PLACED'), "
                + "       to_char(o.orderdate, 'DD Mon HH24:MI') "
                + "from tbl_order o left join tbl_user u on u.id = o.userfk "
                + "order by o.id desc limit 10").getResultList();

        List<ShopMetrics.RecentOrder> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(ShopMetrics.RecentOrder.builder()
                    .orderid(str(r[0]))
                    .customer(str(r[1]))
                    .total(num(r[2]))
                    .received(num(r[3]))
                    .paymentTag(str(r[4]))
                    .fulfilment(str(r[5]))
                    .placedAt(str(r[6]))
                    .build());
        }
        return out;
    }

    // ---- customers -------------------------------------------------------

    /** Ranked by money confirmed, not by what was ordered. */
    private List<ShopMetrics.Customer> topCustomers() {
        return customers(
            "select u.id, coalesce(nullif(btrim(u.name),''),'') , coalesce(u.phone,''), "
            + "       coalesce(u.email,''), (u.status = 1), "
            + "       count(o.id), coalesce(sum(o.amountreceived),0), coalesce(sum(o.totalcost),0), "
            + "       to_char(u.datecreated,'DD Mon YYYY') "
            + "from tbl_user u join tbl_order o on o.userfk = u.id "
            + "group by u.id, u.name, u.phone, u.email, u.status, u.datecreated "
            + "order by coalesce(sum(o.amountreceived),0) desc, count(o.id) desc limit 8");
    }

    private List<ShopMetrics.Customer> newCustomers() {
        return customers(
            "select u.id, coalesce(nullif(btrim(u.name),''),''), coalesce(u.phone,''), "
            + "       coalesce(u.email,''), (u.status = 1), "
            + "       (select count(*) from tbl_order o where o.userfk = u.id), "
            + "       (select coalesce(sum(o.amountreceived),0) from tbl_order o where o.userfk = u.id), "
            + "       (select coalesce(sum(o.totalcost),0) from tbl_order o where o.userfk = u.id), "
            + "       to_char(u.datecreated,'DD Mon YYYY') "
            + "from tbl_user u where u.roles = 'USER' order by u.id desc limit 8");
    }

    /**
     * The people the shop lost at the door. Newest first, because a sign-up
     * from yesterday is still worth a phone call and one from last year is not.
     */
    private List<ShopMetrics.Customer> stalledCustomers() {
        return customers(
            "select u.id, coalesce(nullif(btrim(u.name),''),''), coalesce(u.phone,''), "
            + "       coalesce(u.email,''), false, 0, 0, 0, "
            + "       to_char(u.datecreated,'DD Mon YYYY') "
            + "from tbl_user u where u.roles = 'USER' and u.status <> 1 "
            + "  and u.email is not null and btrim(u.email) <> '' "
            + "  and not exists (select 1 from tbl_order o where o.userfk = u.id) "
            + "order by u.datecreated desc nulls last limit 12");
    }

    private List<ShopMetrics.Customer> customers(String sql) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery(sql).getResultList();
        List<ShopMetrics.Customer> out = new ArrayList<>();
        for (Object[] r : rows) {
            String name = str(r[1]);
            out.add(ShopMetrics.Customer.builder()
                    .id((int) num(r[0]))
                    // A guest-checkout account has only a phone number. Showing
                    // it beats showing an empty cell.
                    .name(name.isEmpty() ? str(r[2]) : name)
                    .phone(str(r[2]))
                    .email(str(r[3]))
                    .verified(Boolean.TRUE.equals(r[4]))
                    .orders(num(r[5]))
                    .received(num(r[6]))
                    .owed(num(r[7]))
                    .joined(str(r[8]))
                    .build());
        }
        return out;
    }

    private long count(String fromWhere) {
        return num(em.createNativeQuery("select count(*) " + fromWhere).getSingleResult());
    }

    private long sum(String column, String fromWhere) {
        return num(em.createNativeQuery(
                "select coalesce(sum(" + column + "),0) " + fromWhere).getSingleResult());
    }

    private static long num(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString();
    }
}
