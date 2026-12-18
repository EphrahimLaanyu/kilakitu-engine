package com.nawiri.rentpesa.engine.serviceimpl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.dto.retailer.RetailerDtos;
import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.DeliveryZone;
import com.nawiri.rentpesa.engine.entity.Order;
import com.nawiri.rentpesa.engine.entity.OrderDetail;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.entity.Watch;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.DealRepository;
import com.nawiri.rentpesa.engine.repository.DeliveryZoneRepository;
import com.nawiri.rentpesa.engine.repository.OrderDetailRepository;
import com.nawiri.rentpesa.engine.repository.OrderRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.PromoCodeRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.repository.WatchRepository;
import com.nawiri.rentpesa.engine.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Timed deals, promo codes, pay on delivery per zone, catalogue filters, the
 * watchlist and the admin overview (V16), end to end on real repositories (H2).
 * SMS is the only thing replaced, so the watchlist's texts can be counted.
 */
@SpringBootTest(properties = {"app.payments.reconcile-enabled=false", "app.watchlist.initial-delay-ms=3600000",
        "app.deals.refresh-initial-ms=3600000"})
class ShopFeaturesIntegrationTest {

    @Autowired DealService deals;
    @Autowired DealBook dealBook;
    @Autowired DealRepository dealRepository;
    @Autowired PromoService promos;
    @Autowired PromoCodeRepository promoRepository;
    @Autowired WatchlistService watchlist;
    @Autowired WatchRepository watchRepository;
    @Autowired CatalogueService catalogue;
    @Autowired ShopOverviewService overview;
    @Autowired RetailerServiceImpl retailers;
    @Autowired PaymentSettlement settlement;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orders;
    @Autowired OrderDetailRepository details;
    @Autowired ProductRepository products;
    @Autowired UserRepository users;
    @Autowired DeliveryZoneRepository zones;
    @Autowired SettingsService settings;
    @Autowired ObjectMapper json;
    @Autowired TransactionTemplate tx;
    @Autowired org.springframework.cache.CacheManager caches;
    @MockBean SmsServiceImpl sms;

    private User staff;
    private static final AtomicInteger PHONE = new AtomicInteger(10_000_000);

    @BeforeEach
    void setUp() {
        if (staff == null) {
            staff = user(Role.ADMIN);
        }
    }

    // ---- helpers ----------------------------------------------------------------

    private User user(Role role) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        return users.save(User.builder().name("Shop " + tag).email("s" + tag + "@example.com")
                .phone("2547" + PHONE.incrementAndGet()).password("x").role(role).roles(role.name()).status(1)
                .datecreated(new Timestamp(System.currentTimeMillis())).build());
    }

    private Product product(int cost, int stock) {
        return product(cost, stock, "Brand" + UUID.randomUUID().toString().substring(0, 4), "128GB", "Black");
    }

    private Product product(int cost, int stock, String brand, String storage, String color) {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        return products.save(Product.builder().name("Phone " + tag).category("Phones").subcategory("Smartphones")
                .brand(brand).storage(storage).color(color).condition("New")
                .cost(cost).discount(0).quantity(stock).rating(4).status(1).latitude(0.1).longitude(0.1)
                .weight(0).datecreated(new Timestamp(System.currentTimeMillis())).build());
    }

    /** A fresh guest phone each time: the shop allows two open cash orders per phone. */
    private static String guestPhone() {
        return "07" + PHONE.incrementAndGet();
    }

    private Order cashOrder(String phone, String promo, Object... pairs) {
        return orderService.saveIncognitoCash(phone, cart(pairs), 0, 0, 0, "Pay on delivery", 2, "", "Test street",
                "nairobi-cbd", "web", null, promo);
    }

    private static String[] cart(Object... pairs) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            items.add(((Product) pairs[i]).getId() + ":" + pairs[i + 1]);
        }
        return items.toArray(String[]::new);
    }

    private int stock(Product p) {
        return products.findById(p.getId()).getQuantity();
    }

    private ShopDtos.DealRow deal(Product p, int price, Integer cap) {
        return deals.create(new ShopDtos.DealRequest(p.getId(), price, null,
                Instant.now().plus(Duration.ofHours(2)), cap, "Flash"), staff);
    }

    private ShopDtos.PromoRow promo(String kind, int amount, Integer maxUses, int minSpend, Integer maxDiscount,
                                    boolean includeDeals) {
        String code = "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return promos.create(new ShopDtos.PromoRequest(code, "Test", kind, amount, minSpend, maxDiscount, null,
                Instant.now().plus(Duration.ofDays(2)), maxUses, 1, includeDeals), staff);
    }

    // ---- deals ------------------------------------------------------------------

    @Test
    @DisplayName("staff cannot create a deal at or above the price, or two deals at once on one product")
    void dealValidation() {
        Product p = product(10_000, 10);
        assertThatThrownBy(() -> deal(p, 10_000, null)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("below the product's price");
        assertThatThrownBy(() -> deals.create(new ShopDtos.DealRequest(p.getId(), 8_000, null,
                Instant.now().minusSeconds(5), null, null), staff)).isInstanceOf(BadRequestException.class);
        deal(p, 8_000, null);
        assertThatThrownBy(() -> deal(p, 7_000, null)).isInstanceOf(BadRequestException.class)
                .hasMessageContaining("already has a deal");
    }

    @Test
    @DisplayName("a live deal is charged at checkout, remembered on the order line, and shown on the product")
    void dealChargedAndShown() throws Exception {
        Product p = product(20_000, 10);
        ShopDtos.DealRow d = deal(p, 15_000, null);

        Order o = cashOrder(guestPhone(), null, p, 2);
        assertThat(o.getTotalcost()).isEqualTo(2 * 15_000 + o.getDeliveryfee());
        OrderDetail line = details.findAllByOrderfk(o.getId()).get(0);
        assertThat(line.getUnitprice()).isEqualTo(15_000);
        assertThat(line.getDealfk()).isEqualTo(d.id());
        assertThat(dealRepository.soldUnits(d.id())).isEqualTo(2);

        dealBook.refresh();
        String productJson = json.writeValueAsString(products.findById(p.getId()));
        assertThat(productJson).contains("\"deal\":{").contains("\"price\":15000").contains("\"live\":true");
        assertThat(dealBook.page().live()).anySatisfy(c -> {
            assertThat(c.productId()).isEqualTo(p.getId());
            assertThat(c.left()).isEqualTo(8);
            assertThat(c.percentOff()).isEqualTo(25);
        });

        // Ended early: the next buyer pays the usual price.
        deals.end(d.id(), staff);
        Order later = cashOrder(guestPhone(), null, p, 1);
        assertThat(later.getTotalcost()).isEqualTo(20_000 + later.getDeliveryfee());
        assertThat(details.findAllByOrderfk(later.getId()).get(0).getDealfk()).isNull();
    }

    @Test
    @DisplayName("a capped deal sells exactly its cap to 30 simultaneous buyers, and a cancelled order gives units back")
    void cappedDealUnderLoad() throws Exception {
        Product p = product(10_000, 100);
        ShopDtos.DealRow d = deal(p, 6_000, 5);

        int buyers = 30;
        ExecutorService pool = Executors.newFixedThreadPool(buyers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Order>> results = new ArrayList<>();
        for (int i = 0; i < buyers; i++) {
            String phone = guestPhone();
            results.add(pool.submit(() -> {
                go.await();
                try {
                    return cashOrder(phone, null, p, 1);
                } catch (BadRequestException refused) {
                    return null;
                }
            }));
        }
        go.countDown();
        List<Order> placed = new ArrayList<>();
        for (Future<Order> f : results) {
            Order o = f.get(60, TimeUnit.SECONDS);
            if (o != null) {
                placed.add(o);
            }
        }
        pool.shutdown();

        assertThat(placed).hasSize(5);
        assertThat(placed).allSatisfy(o -> assertThat(o.getTotalcost() - o.getDeliveryfee()).isEqualTo(6_000));
        assertThat(dealRepository.soldUnits(d.id())).isEqualTo(5);
        assertThat(stock(p)).isEqualTo(95);
        assertThatThrownBy(() -> cashOrder(guestPhone(), null, p, 1)).hasMessageContaining("sold out");

        orderService.updateFulfilment(placed.get(0).getId(), "CANCELLED", "changed mind", "test");
        assertThat(dealRepository.soldUnits(d.id())).isEqualTo(4);
        assertThat(stock(p)).isEqualTo(96);
        Order again = cashOrder(guestPhone(), null, p, 1);
        assertThat(again.getTotalcost() - again.getDeliveryfee()).isEqualTo(6_000);
    }

    @Test
    @DisplayName("the cart shows the deal price checkout will charge")
    void cartUsesDealPrice() {
        Product p = product(9_000, 5);
        deal(p, 7_500, null);
        Map<Integer, com.nawiri.rentpesa.engine.entity.Deal> live = deals.liveDeals(List.of(p.getId()),
                new Timestamp(System.currentTimeMillis()));
        assertThat(live.get(p.getId()).getDealprice()).isEqualTo(7_500);
    }

    // ---- promo codes ------------------------------------------------------------

    @Test
    @DisplayName("a percent code is capped, skips deal items, needs the minimum spend and is once per customer")
    void promoRules() {
        Product a = product(10_000, 20);
        Product onDeal = product(10_000, 20);
        deal(onDeal, 8_000, null);
        ShopDtos.PromoRow code = promo("PERCENT", 10, null, 5_000, 1_500, false);

        String phone = guestPhone();
        Order o = cashOrder(phone, code.code().toLowerCase(), a, 2, onDeal, 1);
        // 10% of the KES 20,000 that qualifies = 2,000, capped at 1,500; the deal item is not discounted again.
        assertThat(o.getPromodiscount()).isEqualTo(1_500);
        assertThat(o.getPromocode()).isEqualTo(code.code());
        assertThat(o.getTotalcost()).isEqualTo(20_000 + 8_000 - 1_500 + o.getDeliveryfee());

        assertThatThrownBy(() -> cashOrder(phone, code.code(), a, 1)).hasMessageContaining("already used");
        assertThatThrownBy(() -> cashOrder(guestPhone(), code.code(), onDeal, 1))
                .hasMessageContaining("already on a deal");
        Product cheap = product(1_000, 5);
        assertThatThrownBy(() -> cashOrder(guestPhone(), code.code(), cheap, 1)).hasMessageContaining("at least KES 5000");
        assertThatThrownBy(() -> cashOrder(guestPhone(), "NOSUCHCODE", a, 1)).hasMessageContaining("recognise");
    }

    @Test
    @DisplayName("a code with 3 uses is used exactly 3 times by 15 simultaneous checkouts; cancelling gives a use back")
    void promoUsesUnderLoad() throws Exception {
        Product p = product(5_000, 100);
        ShopDtos.PromoRow code = promo("FIXED", 500, 3, 0, null, false);
        ExecutorService pool = Executors.newFixedThreadPool(15);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Order>> results = new ArrayList<>();
        for (int i = 0; i < 15; i++) {
            String phone = guestPhone();
            results.add(pool.submit(() -> {
                go.await();
                try {
                    return cashOrder(phone, code.code(), p, 1);
                } catch (BadRequestException refused) {
                    return null;
                }
            }));
        }
        go.countDown();
        List<Order> placed = new ArrayList<>();
        for (Future<Order> f : results) {
            Order o = f.get(60, TimeUnit.SECONDS);
            if (o != null) {
                placed.add(o);
            }
        }
        pool.shutdown();
        assertThat(placed).hasSize(3);
        assertThat(promoRepository.uses(code.id())).isEqualTo(3);

        orderService.updateFulfilment(placed.get(0).getId(), "CANCELLED", "test", "test");
        assertThat(promoRepository.uses(code.id())).isEqualTo(2);
        assertThat(cashOrder(guestPhone(), code.code(), p, 1).getPromodiscount()).isEqualTo(500);
    }

    @Test
    @DisplayName("the Apply button prices the cart without placing anything, and explains a refusal")
    void promoQuote() {
        Product p = product(4_000, 10);
        ShopDtos.PromoRow code = promo("FIXED", 300, null, 0, null, false);
        ShopDtos.PromoQuoteResponse ok = promos.check(new ShopDtos.PromoQuoteRequest(code.code(),
                List.of(new ShopDtos.PromoItem(p.getId(), 2)), null), null, "1.2.3.4");
        assertThat(ok.valid()).isTrue();
        assertThat(ok.discount()).isEqualTo(300);
        assertThat(ok.itemsAfterDiscount()).isEqualTo(7_700);
        assertThat(promoRepository.uses(code.id())).isZero();

        promos.setEnabled(code.id(), false, staff);
        ShopDtos.PromoQuoteResponse off = promos.check(new ShopDtos.PromoQuoteRequest(code.code(),
                List.of(new ShopDtos.PromoItem(p.getId(), 1)), null), null, "1.2.3.4");
        assertThat(off.valid()).isFalse();
        assertThat(off.message()).contains("no longer active");
    }

    // ---- pay on delivery per zone -----------------------------------------------

    @Test
    @DisplayName("a zone with pay on delivery switched off refuses cash orders")
    void payOnDeliveryPerZone() {
        Product p = product(3_000, 10);
        DeliveryZone far = zones.findByCodeIgnoreCase("countrywide");
        far.setPayondelivery(false);
        zones.save(far);
        try {
            assertThatThrownBy(() -> orderService.saveIncognitoCash(guestPhone(), cart(p, 1), 0, 0, 0,
                    "Pay on delivery", 2, "", "Kitale", "countrywide", "web", null, null))
                    .isInstanceOf(BadRequestException.class).hasMessageContaining("not available for");
            Order near = orderService.saveIncognitoCash(guestPhone(), cart(p, 1), 0, 0, 0,
                    "Pay on delivery", 2, "", "CBD", "nairobi-cbd", "web", null, null);
            assertThat(near.getDeliveryzone()).isEqualTo("nairobi-cbd");
        } finally {
            far.setPayondelivery(true);
            zones.save(far);
        }
    }

    // ---- catalogue filters ------------------------------------------------------

    @Test
    @DisplayName("browse filters the whole catalogue and counts each filter value with the others applied")
    void browse() {
        String brand = "Zeta" + UUID.randomUUID().toString().substring(0, 4);
        Product a = product(30_000, 5, brand, "256 GB", "blue");
        Product b = product(50_000, 0, brand, "512GB", "Blue");
        Product c = product(20_000, 3, brand, "256gb", "Red");
        deal(c, 15_000, null);
        dealBook.refresh();
        // Products saved straight through the repository skip the admin's cache eviction.
        caches.getCache(com.nawiri.rentpesa.engine.config.CacheConfig.PRODUCTS_APPROVED_CACHE).clear();

        ShopDtos.BrowsePage all = catalogue.browse(new CatalogueService.Query(null, null, null, null,
                List.of(brand.toLowerCase()), null, null, null, null, null, null, null, false, false, "price-low", 0, 24));
        assertThat(all.total()).isEqualTo(3);
        assertThat(all.items()).extracting(Product::getId).containsExactly(c.getId(), a.getId(), b.getId());
        assertThat(all.facets().storage()).extracting(ShopDtos.FacetValue::value, ShopDtos.FacetValue::count)
                .contains(org.assertj.core.groups.Tuple.tuple("256GB", 2), org.assertj.core.groups.Tuple.tuple("512GB", 1));

        ShopDtos.BrowsePage filtered = catalogue.browse(new CatalogueService.Query(null, null, null, null,
                List.of(brand), List.of("256GB"), List.of("Blue"), null, null, null, 10_000, 40_000, true, false,
                "featured", 0, 24));
        assertThat(filtered.items()).extracting(Product::getId).containsExactly(a.getId());

        ShopDtos.BrowsePage onDeal = catalogue.browse(new CatalogueService.Query(brand, null, null, null,
                null, null, null, null, null, null, null, 16_000, false, true, "featured", 0, 24));
        assertThat(onDeal.items()).extracting(Product::getId).containsExactly(c.getId());
    }

    // ---- watchlist --------------------------------------------------------------

    @Test
    @DisplayName("the watchlist texts once when an item is back in stock, holds a second text for 12 hours, then sends it")
    void watchlistAlerts() {
        User shopper = user(Role.USER);
        Product p = product(12_000, 0);
        watchlist.watch(shopper, new ShopDtos.WatchRequest(p.getId(), true, true));
        clearInvocations(sms);

        watchlist.runAlerts();
        verify(sms, never()).sendSms(eq(shopper.getPhone()), anyString());

        tx.executeWithoutResult(t -> products.adjustStock(p.getId(), 4));
        ShopDtos.AlertRun first = watchlist.runAlerts();
        assertThat(first.restock()).isGreaterThanOrEqualTo(1);
        verify(sms).sendSms(eq(shopper.getPhone()), contains("back in stock"));

        clearInvocations(sms);
        watchlist.runAlerts();
        verify(sms, never()).sendSms(eq(shopper.getPhone()), anyString());

        deal(p, 9_000, null);
        clearInvocations(sms);
        ShopDtos.AlertRun held = watchlist.runAlerts();
        verify(sms, never()).sendSms(eq(shopper.getPhone()), anyString());
        assertThat(held.throttled()).isGreaterThanOrEqualTo(1);

        Watch w = watchRepository.findByUserfkAndProductfk(shopper.getId(), p.getId());
        w.setLastnotifiedat(new Timestamp(System.currentTimeMillis() - Duration.ofHours(13).toMillis()));
        watchRepository.save(w);
        ShopDtos.AlertRun drop = watchlist.runAlerts();
        assertThat(drop.priceDrop()).isGreaterThanOrEqualTo(1);
        verify(sms).sendSms(eq(shopper.getPhone()), contains("now KES 9000 (was KES 12000)"));
        assertThat(watchRepository.findByUserfkAndProductfk(shopper.getId(), p.getId()).getBaselineprice()).isEqualTo(9_000);

        assertThat(watchlist.list(shopper)).singleElement().satisfies(row -> {
            assertThat(row.price()).isEqualTo(9_000);
            assertThat(row.inStock()).isTrue();
        });
        watchlist.unwatch(shopper, p.getId());
        assertThat(watchlist.list(shopper)).isEmpty();
    }

    @Test
    @DisplayName("watchlist texts stay unsent, not lost, while they are switched off")
    void watchlistSwitchedOff() {
        User shopper = user(Role.USER);
        Product p = product(5_000, 0);
        watchlist.watch(shopper, new ShopDtos.WatchRequest(p.getId(), true, false));
        settings.save(Map.of("watchlist.sms_enabled", "false"), "test");
        try {
            tx.executeWithoutResult(t -> products.adjustStock(p.getId(), 1));
            clearInvocations(sms);
            assertThat(watchlist.runAlerts().sent()).isZero();
            verify(sms, never()).sendSms(eq(shopper.getPhone()), anyString());
        } finally {
            settings.save(Map.of("watchlist.sms_enabled", "true"), "test");
        }
        assertThat(watchlist.runAlerts().sent()).isGreaterThanOrEqualTo(1);
        verify(sms, atLeastOnce()).sendSms(eq(shopper.getPhone()), contains("back in stock"));
    }

    // ---- admin overview ---------------------------------------------------------

    @Test
    @DisplayName("the overview flags retailer applications, out-of-stock deals and the pay-on-delivery switch")
    void overviewChecks() {
        User applicant = user(Role.USER);
        retailers.apply(applicant, new RetailerDtos.ApplyRequest("Overview Shop " + applicant.getId()));
        Product p = product(8_000, 1);
        deal(p, 6_000, null);
        tx.executeWithoutResult(t -> products.adjustStock(p.getId(), -1));

        ShopDtos.Overview o = overview.overview();
        assertThat(o.checks()).anySatisfy(c -> {
            assertThat(c.area()).isEqualTo("Retailers");
            assertThat(c.message()).contains("application");
        });
        assertThat(o.checks()).anySatisfy(c -> {
            assertThat(c.area()).isEqualTo("Deals");
            assertThat(c.message()).contains("Out of stock");
        });
        assertThat((Long) o.retailers().get("applicationsWaiting")).isGreaterThanOrEqualTo(1L);
        assertThat(o.payOnDelivery().get("shopWide")).isEqualTo(true);
        verify(sms, times(0)).sendSms(eq("never"), anyString());
    }
}
