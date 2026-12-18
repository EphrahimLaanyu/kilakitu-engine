package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.Role;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.entity.User;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.OrderService;
import com.nawiri.rentpesa.engine.service.ProductService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The guards that keep a flash sale honest: stock can only move through the
 * atomic updates, a staff edit applies a change rather than a stale total,
 * pay on delivery can be switched off, and an anonymous checkout cannot use a
 * real customer's number.
 */
@SpringBootTest(properties = "app.payments.reconcile-enabled=false")
class FlashSaleGuardsTest {

    @Autowired ProductRepository products;
    @Autowired ProductService productService;
    @Autowired OrderService orderService;
    @Autowired UserRepository users;
    @Autowired SettingsService settings;
    @Autowired TransactionTemplate tx;

    @AfterEach
    void reopenPayOnDelivery() {
        settings.save(Map.of("checkout.pay_on_delivery_enabled", "true"), "test");
    }

    private Product product(int stock) {
        return products.save(Product.builder().name("Flash " + UUID.randomUUID().toString().substring(0, 8))
                .category("Phones").subcategory("Phones").brand("X").color("Black").memory("8").storage("128")
                .description("d").about("a").cost(5_000).discount(0).quantity(stock).rating(4).status(1)
                .latitude(0.1).longitude(0.1).weight(0).datecreated(new Timestamp(System.currentTimeMillis())).build());
    }

    private int stock(Product p) {
        return products.currentStock(p.getId());
    }

    @Test
    @DisplayName("saving a product copy loaded before a sale cannot put the sold units back")
    void wholeRowSaveCannotOverwriteStock() {
        Product p = product(10);
        Product stale = products.findById(p.getId());          // stock 10 in this copy
        tx.executeWithoutResult(s -> products.reserveStock(p.getId(), 3)); // a customer buys 3
        assertThat(stock(p)).isEqualTo(7);

        stale.setName(stale.getName() + " renamed");
        products.save(stale);                                    // whole-row save from the old copy
        assertThat(stock(p)).isEqualTo(7);

        tx.executeWithoutResult(s -> products.restoreStock(p.getId(), 3)); // release still works
        assertThat(stock(p)).isEqualTo(10);
    }

    @Test
    @DisplayName("an admin edit applies only the change made, even if units sold while the dialog was open")
    void editAppliesDelta() {
        Product p = product(10);
        // Dialog opens showing 10; meanwhile 4 sell.
        tx.executeWithoutResult(s -> products.reserveStock(p.getId(), 4));
        // Admin adds 5 (types 15) and saves.
        Product saved = productService.edit(p.getId(), p.getName(), "Phones", "Phones", "none", "Black", "X", "8",
                "128", "New", 5_000, 4, 0, 15, "d", "a", null, null, null, null, null, null, null, 10);
        assertThat(stock(p)).isEqualTo(11);
        assertThat(saved.getQuantity()).isEqualTo(11);

        // A cut that would go below zero is refused, not clamped.
        assertThatThrownBy(() -> productService.edit(p.getId(), p.getName(), "Phones", "Phones", "none", "Black",
                "X", "8", "128", "New", 5_000, 4, 0, 0, "d", "a", null, null, null, null, null, null, null, 20))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Stock changed");
        assertThat(stock(p)).isEqualTo(11);

        // An older admin that sends no opening figure cannot change stock at all.
        productService.edit(p.getId(), p.getName(), "Phones", "Phones", "none", "Black", "X", "8", "128", "New",
                5_000, 4, 0, 999, "d", "a", null, null, null, null, null, null, null, null);
        assertThat(stock(p)).isEqualTo(11);
    }

    @Test
    @DisplayName("with pay on delivery switched off, neither checkout path takes a cash order")
    void payOnDeliveryCanBeSwitchedOff() {
        Product p = product(10);
        settings.save(Map.of("checkout.pay_on_delivery_enabled", "false"), "test");
        String phone = "0711" + (100000 + (int) (Math.random() * 899999));
        assertThatThrownBy(() -> orderService.saveIncognitoCash(phone, new String[]{p.getId() + ":1"}, 0, 0, 0,
                "Pay on delivery", 2, "", "Nairobi", null, "web", null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("not available");
        assertThatThrownBy(() -> orderService.saveIncognito(phone, new String[]{p.getId() + ":1"}, 0, 0, 0,
                "Pay on delivery", 2, "", 0, "Nairobi", null, "web", null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("not available");
        assertThat(stock(p)).isEqualTo(10);
    }

    @Test
    @DisplayName("an anonymous checkout using a verified customer's phone must sign in; the owner signed in may order")
    void anonymousCannotUseAnAccountsPhone() {
        Product p = product(10);
        String tag = UUID.randomUUID().toString().substring(0, 6);
        String phone = "2547" + (10000000 + Math.abs(tag.hashCode() % 89999999));
        User owner = users.save(User.builder().name("Owner").email("owner" + tag + "@example.com").phone(phone)
                .password("x").role(Role.USER).roles("USER").status(1)
                .datecreated(new Timestamp(System.currentTimeMillis())).build());

        assertThatThrownBy(() -> orderService.saveIncognitoCash(phone, new String[]{p.getId() + ":1"}, 0, 0, 0,
                "Pay on delivery", 2, "", "Nairobi", null, "web", null))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("sign in");
        assertThat(stock(p)).isEqualTo(10);

        assertThat(orderService.saveIncognitoCash(phone, new String[]{p.getId() + ":1"}, 0, 0, 0,
                "Pay on delivery", 2, "", "Nairobi", null, "web", owner.getId()).getUserfk()).isEqualTo(owner.getId());
        assertThat(stock(p)).isEqualTo(9);
    }
}
