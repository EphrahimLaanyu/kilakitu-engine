package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.Product;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

/**
 * Phase 2 Item 5: typo-tolerant, ranked search.
 *
 * CatalogueService#browse() filters over the whole approved catalogue held in
 * memory (see the class-level note on why - a 60-second cache, not a
 * per-search database query), so these tests mock {@link CatalogueService.CatalogueSource}
 * and {@link DealBook} and drive {@code browse()} directly rather than
 * standing up Postgres. The typo tolerance itself is a Java-side trigram
 * similarity measure (the same idea as PostgreSQL's pg_trgm extension,
 * computed over the cached list instead of a SQL query) - see
 * {@link CatalogueService#trigramSimilarity}.
 */
@ExtendWith(MockitoExtension.class)
class CatalogueServiceSearchTest {

    @Mock
    private CatalogueService.CatalogueSource source;

    @Mock
    private DealBook dealBook;

    private CatalogueService catalogueService;

    private Product iphone;
    private Product iphoneScreen;
    private Product samsungBattery;
    private Product laptop;

    @BeforeEach
    void setUp() {
        catalogueService = new CatalogueService(source, dealBook);

        iphone = product(1, "iPhone 11", "Phones", "Apple", "Smartphone, great condition",
                "Comes with charger and box");
        iphoneScreen = product(2, "Replacement screen", "Spares", "Generic",
                "Original display assembly, fits iPhone 11 and 11 Pro", "");
        samsungBattery = product(3, "Samsung battery pack", "Spares", "Samsung",
                "High-capacity cell for Galaxy A14", "");
        laptop = product(4, "Dell laptop", "Computers", "Dell", "Office laptop, 8GB RAM", "");

        lenient().when(source.approved()).thenReturn(List.of(iphone, iphoneScreen, samsungBattery, laptop));
        lenient().when(dealBook.liveProductIds()).thenReturn(Set.of());
        lenient().when(dealBook.displayPrice(anyInt(), anyInt())).thenAnswer(inv -> (int) inv.getArgument(1));
    }

    private static Product product(int id, String name, String category, String brand, String description, String about) {
        return Product.builder().id(id).name(name).category(category).brand(brand)
                .description(description).about(about).quantity(5).cost(10000).discount(0).status(1).build();
    }

    private static CatalogueService.Query query(String q) {
        return new CatalogueService.Query(q, null, null, null, List.of(), List.of(), List.of(), List.of(),
                List.of(), null, null, null, false, false, null, 0, 24);
    }

    private List<Integer> idsOf(CatalogueService.Query q) {
        return catalogueService.browse(q).items().stream().map(Product::getId).toList();
    }

    @Test
    @DisplayName("an exact word still matches, same as before")
    void exactMatchStillWorks() {
        assertThat(idsOf(query("iphone"))).contains(1, 2); // name, and "fits iPhone 11" in the spare's description
    }

    @Test
    @DisplayName("a one-letter-off typo still finds the product (the new tolerance)")
    void typoStillMatches() {
        assertThat(idsOf(query("iphne"))).contains(1);
        assertThat(idsOf(query("samsng"))).contains(3);
    }

    @Test
    @DisplayName("an unrelated word, even a short typo of nothing in the catalogue, matches nothing")
    void nonsenseMatchesNothing() {
        assertThat(idsOf(query("zzxxqq"))).isEmpty();
    }

    @Test
    @DisplayName("a short word (under the fuzzy floor) is not loosened into near-matches")
    void shortWordsStayExact() {
        // "rm" is 2 letters - too short for fuzzy tolerance - and isn't a substring
        // of anything in the fixture catalogue, so it should match nothing even
        // though plenty of 2-letter substrings would be "close" by trigram alone.
        assertThat(idsOf(query("rm"))).isEmpty();
    }

    @Test
    @DisplayName("description text is now searchable, not excluded")
    void descriptionIsSearchable() {
        // "Galaxy" only appears in samsungBattery's description, nowhere else on it.
        assertThat(idsOf(query("galaxy"))).containsExactly(3);
    }

    @ParameterizedTest
    @DisplayName("a repair-parts synonym finds the term it stands in for")
    @CsvSource({
            "display, 2",   // searching "display" finds the product whose name says "screen"
            "screen, 2",
            "cell, 3",      // searching "cell" finds the product whose name says "battery"
            "battery, 3"
    })
    void synonymsMatchAcrossTerms(String word, int expectedId) {
        assertThat(idsOf(query(word))).contains(expectedId);
    }

    @Test
    @DisplayName("results rank with the best match first when no explicit sort is chosen")
    void relevanceRanksBestMatchFirst() {
        // "iphone" is in iphone's own name (weight 5) and only in iphoneScreen's
        // description (weight 1) - the name hit should outrank the description hit.
        List<Integer> ids = idsOf(query("iphone"));
        assertThat(ids.indexOf(1)).isLessThan(ids.indexOf(2));
    }

    @Test
    @DisplayName("an explicit sort (e.g. name) is respected over relevance")
    void explicitSortOverridesRelevance() {
        CatalogueService.Query q = new CatalogueService.Query("laptop", null, null, null, List.of(), List.of(),
                List.of(), List.of(), List.of(), null, null, null, false, false, "name", 0, 24);
        assertThat(idsOf(q)).containsExactly(4); // only one match; just confirms an explicit sort doesn't blow up
    }

    @Test
    @DisplayName("trigramSimilarity: identical strings score 1, totally different strings score low")
    void trigramSimilarityBasics() {
        assertThat(CatalogueService.trigramSimilarity("iphone", "iphone")).isEqualTo(1.0);
        assertThat(CatalogueService.trigramSimilarity("iphone", "iphne")).isGreaterThan(0.4);
        assertThat(CatalogueService.trigramSimilarity("iphone", "laptop")).isLessThan(0.2);
    }
}
