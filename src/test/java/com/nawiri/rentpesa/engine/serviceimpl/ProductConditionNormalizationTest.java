package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Classification;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.repository.ClassificationRepository;
import com.nawiri.rentpesa.engine.repository.ProductImageRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Timestamp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Guards the fixed condition-badge vocabulary (New / Refurbished / Used /
 * For Parts) that every product card now shows. The admin dropdown already
 * restricts new input, but the server is the one place every write path -
 * the dropdown, an older client, a direct API call, a CSV import row - has
 * to pass through, so this is where the badge shown to shoppers is actually
 * guaranteed to be one of the four values, not whatever text arrived.
 *
 * Nothing here talks to a database.
 */
@ExtendWith(MockitoExtension.class)
class ProductConditionNormalizationTest {

    @Mock
    private ProductRepository productRepository;
    @Mock
    private ProductImageRepository productImageRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private MpesaServiceImpl mpesaService;
    @Mock
    private ClassificationRepository classificationRepository;

    @InjectMocks
    private ProductServiceImpl productService;

    private Product existing;

    @BeforeEach
    void setUp() {
        existing = Product.builder()
                .id(1)
                .name("Repair part")
                .category("Phones")
                .subcategory("Spares")
                .classification(new Classification())
                .color("Black")
                .brand("Generic")
                .memory("")
                .storage("")
                .cost(500)
                .quantity(5)
                .condition("Used")
                .description("desc")
                .about("about")
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();

        lenient().when(productRepository.findById(1)).thenReturn(existing);
        // save() just hands back whatever it was given, same as the real repository would.
        lenient().when(productRepository.save(any(Product.class))).thenAnswer(call -> call.getArgument(0));
        lenient().when(productRepository.findFirstByNameIgnoreCaseAndStatusNot(any(), any(int.class))).thenReturn(null);
    }

    @ParameterizedTest(name = "\"{0}\" normalizes to \"{1}\"")
    @CsvSource({
            "New, New",
            "new, New",
            "  NEW  , New",
            "Brand new, New",
            "Refurbished, Refurbished",
            "refurb, Refurbished",
            "Seller refurbished, Refurbished",
            "Used, Used",
            "used, Used",
            "Second hand, Used",
            "Pre-owned, Used",
            "fairly used - like new, Used",
            "For Parts, For Parts",
            "for parts, For Parts",
            "For spares or repair, For Parts",
            "'', Used",
            "'   ', Used",
            "Mint condition, Used",
    })
    @DisplayName("edit() normalizes whatever condition text arrives onto the fixed vocabulary")
    void editNormalizesCondition(String input, String expected) {
        Product saved = productService.edit(1, "Repair part", "Phones", "Spares", "None", "Black",
                "Generic", "", "", input, 500, 4, 0, 5, "desc", "about",
                null, null, null, null, null, null, null, null);

        assertThat(saved.getCondition()).isEqualTo(expected);
    }

    @Test
    @DisplayName("edit() leaves the existing condition untouched when none is sent (an older client, or no change)")
    void editWithNoConditionLeavesItUnchanged() {
        Product saved = productService.edit(1, "Repair part", "Phones", "Spares", "None", "Black",
                "Generic", "", "", null, 500, 4, 0, 5, "desc", "about",
                null, null, null, null, null, null, null, null);

        assertThat(saved.getCondition()).isEqualTo("Used");
    }

    @ParameterizedTest(name = "copy() with condition \"{0}\" normalizes to \"{1}\"")
    @CsvSource({
            "New, New",
            "spares, For Parts",
            "'', Used",
    })
    @DisplayName("copy() normalizes a freshly supplied condition the same way edit() does")
    void copyNormalizesSuppliedCondition(String input, String expected) {
        Product copy = productService.copy(1, "Repair part copy", "Phones", "Spares", "None", "Black",
                "Generic", "", "", input, 500, 4, 0, 5, "desc", "about",
                null, null, null, null, null, null, null);

        assertThat(copy.getCondition()).isEqualTo(expected);
    }

    @Test
    @DisplayName("copy() normalizes the ORIGINAL's condition too, so a copy of a pre-backfill listing is never worse than fresh")
    void copyNormalizesInheritedConditionWhenOriginalWasStaleText() {
        existing.setCondition("like new, barely used");

        Product copy = productService.copy(1, "Repair part copy", "Phones", "Spares", "None", "Black",
                "Generic", "", "", null, 500, 4, 0, 5, "desc", "about",
                null, null, null, null, null, null, null);

        assertThat(copy.getCondition()).isEqualTo("Used");
    }
}
