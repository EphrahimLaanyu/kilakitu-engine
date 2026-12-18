package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.config.CacheConfig;
import com.nawiri.rentpesa.engine.dto.shop.ShopDtos;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.service.CheckoutPricing;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Catalogue search with filters (V16): price range, brand, storage, memory,
 * colour, condition, category, in stock, on a deal - across the whole
 * catalogue, not just the page the shopper has scrolled to.
 *
 * The storefront used to filter in the browser over the products it had loaded
 * so far, so "Samsung" on the first page of 24 found only the Samsungs that
 * happened to be on that page. This filters on the server over every approved
 * product and returns one page plus the counts for each filter value.
 *
 * It works over the approved catalogue held in the same 60-second cache as the
 * storefront's product pages (and cleared by the same admin edits), so a
 * search costs no database work at all. Even a few thousand products filter in
 * well under a millisecond. Prices for filtering and sorting include live deals
 * (DealBook); checkout still prices from the database.
 */
@Service
@RequiredArgsConstructor
public class CatalogueService {

    private static final java.util.regex.Pattern SPACES = java.util.regex.Pattern.compile("\\s+");

    private static final Set<String> PLACEHOLDERS = Set.of("", "nil", "n/a", "na", "none", "null", "undefined", "-", "0");

    private final CatalogueSource source;
    private final DealBook dealBook;

    /** Filters as the storefront sends them. Every list may be empty. */
    public record Query(String q, String category, String subcategory, Integer classification,
                        List<String> brands, List<String> storage, List<String> colors, List<String> memory,
                        List<String> conditions, String compatibleModel, Integer minPrice, Integer maxPrice,
                        boolean inStock, boolean dealsOnly, String sort, int page, int size) {}

    /** The dimensions a shopper can filter by, with how a product's value is read and grouped. */
    private enum Dim {
        BRAND(Product::getBrand, CatalogueService::plainKey),
        STORAGE(Product::getStorage, CatalogueService::sizeKey),
        COLOR(Product::getColor, CatalogueService::plainKey),
        MEMORY(Product::getMemory, CatalogueService::sizeKey),
        CONDITION(Product::getCondition, CatalogueService::plainKey),
        CATEGORY(Product::getCategory, CatalogueService::plainKey);

        final Function<Product, String> read;
        final Function<String, String> key;

        Dim(Function<Product, String> read, Function<String, String> key) {
            this.read = read;
            this.key = key;
        }

        String keyOf(Product p, Map<Integer, String[]> keys) {
            return keys.get(p.getId())[ordinal()];
        }

        String keyOf(Product p) {
            String raw = read.apply(p);
            return raw == null || PLACEHOLDERS.contains(raw.trim().toLowerCase(Locale.ROOT)) ? null : key.apply(raw);
        }
    }

    public ShopDtos.BrowsePage browse(Query query) {
        List<Product> all = source.approved();
        Set<Integer> liveDeals = dealBook.liveProductIds();
        Map<Integer, Integer> prices = new HashMap<>();
        for (Product p : all) {
            prices.put(p.getId(), dealBook.displayPrice(p.getId(), CheckoutPricing.unitPrice(p.getCost(), p.getDiscount())));
        }

        // Every product's value for every filter, worked out once for this request.
        Map<Integer, String[]> keys = new HashMap<>(all.size() * 2);
        for (Product p : all) {
            String[] k = new String[Dim.values().length];
            for (Dim dim : Dim.values()) {
                k[dim.ordinal()] = dim.keyOf(p);
            }
            keys.put(p.getId(), k);
        }

        Map<Dim, Set<String>> wanted = new LinkedHashMap<>();
        wanted.put(Dim.BRAND, keys(query.brands(), Dim.BRAND));
        wanted.put(Dim.STORAGE, keys(query.storage(), Dim.STORAGE));
        wanted.put(Dim.COLOR, keys(query.colors(), Dim.COLOR));
        wanted.put(Dim.MEMORY, keys(query.memory(), Dim.MEMORY));
        wanted.put(Dim.CONDITION, keys(query.conditions(), Dim.CONDITION));
        if (query.category() != null && !query.category().isBlank()) {
            wanted.put(Dim.CATEGORY, Set.of(plainKey(query.category())));
        }

        // Everything except the facet filters: the base every count is taken from.
        List<Product> base = new ArrayList<>();
        String[] words = words(query.q());
        Map<Integer, Double> relevance = words.length > 0 ? new HashMap<>() : null;
        for (Product p : all) {
            int price = prices.get(p.getId());
            if (query.subcategory() != null && !query.subcategory().isBlank()
                    && !plainKey(query.subcategory()).equals(p.getSubcategory() == null ? null : plainKey(p.getSubcategory()))) {
                continue;
            }
            if (query.classification() != null && (p.getClassification() == null
                    || p.getClassification().getId() != query.classification())) {
                continue;
            }
            if (query.compatibleModel() != null && !query.compatibleModel().isBlank()
                    && !matchesCompatibleModel(p, query.compatibleModel())) {
                continue;
            }
            if (query.inStock() && p.getQuantity() <= 0) {
                continue;
            }
            if (query.dealsOnly() && !liveDeals.contains(p.getId())) {
                continue;
            }
            if (query.minPrice() != null && price < query.minPrice()) {
                continue;
            }
            if (query.maxPrice() != null && price > query.maxPrice()) {
                continue;
            }
            if (words.length > 0) {
                double score = relevanceOf(p, words);
                if (score <= 0) {
                    continue;
                }
                relevance.put(p.getId(), score);
            }
            base.add(p);
        }

        // A facet's counts apply every OTHER filter, so choosing "Samsung" still
        // shows how many Apple phones there are to switch to.
        Map<Dim, List<ShopDtos.FacetValue>> facets = new HashMap<>();
        for (Dim dim : Dim.values()) {
            Map<String, Integer> counts = new HashMap<>();
            Map<String, String> labels = new HashMap<>();
            for (Product p : base) {
                if (!matches(p, wanted, dim, keys)) {
                    continue;
                }
                String key = dim.keyOf(p, keys);
                if (key == null) {
                    continue;
                }
                counts.merge(key, 1, Integer::sum);
                labels.putIfAbsent(key, label(dim, dim.read.apply(p)));
            }
            facets.put(dim, counts.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                    .map(e -> new ShopDtos.FacetValue(labels.get(e.getKey()), e.getValue()))
                    .toList());
        }

        List<Product> matched = base.stream().filter(p -> matches(p, wanted, null, keys)).collect(Collectors.toCollection(ArrayList::new));
        sort(matched, query.sort(), prices, liveDeals, relevance);

        int size = Math.max(1, Math.min(query.size() <= 0 ? 24 : query.size(), 60));
        int pages = (matched.size() + size - 1) / size;
        int page = Math.max(0, query.page());
        // page * size as plain int arithmetic: a very large page number (a
        // stale link, or someone probing the API) overflowed this to a
        // negative number and sent subList() a negative index, crashing the
        // request instead of returning an empty page like any other
        // out-of-range page already does. The multiplication now happens in
        // long arithmetic so it can only ever clamp down to matched.size(),
        // never wrap around.
        int from = (int) Math.min((long) page * size, matched.size());
        int to = Math.min(from + size, matched.size());

        int priceMin = base.stream().mapToInt(p -> prices.get(p.getId())).min().orElse(0);
        int priceMax = base.stream().mapToInt(p -> prices.get(p.getId())).max().orElse(0);
        int dealsCount = (int) all.stream().filter(p -> liveDeals.contains(p.getId())).count();

        return new ShopDtos.BrowsePage(List.copyOf(matched.subList(from, to)), matched.size(), page, size, pages,
                new ShopDtos.Facets(facets.get(Dim.BRAND), facets.get(Dim.STORAGE), facets.get(Dim.COLOR),
                        facets.get(Dim.MEMORY), facets.get(Dim.CONDITION), facets.get(Dim.CATEGORY),
                        priceMin, priceMax, dealsCount));
    }

    private static boolean matches(Product p, Map<Dim, Set<String>> wanted, Dim skip, Map<Integer, String[]> keys) {
        for (Map.Entry<Dim, Set<String>> w : wanted.entrySet()) {
            if (w.getKey() == skip || w.getValue().isEmpty()) {
                continue;
            }
            String key = w.getKey().keyOf(p, keys);
            if (key == null || !w.getValue().contains(key)) {
                return false;
            }
        }
        return true;
    }

    private static void sort(List<Product> list, String sort, Map<Integer, Integer> prices, Set<Integer> deals,
                              Map<Integer, Double> relevance) {
        String s = sort == null ? "featured" : sort.trim().toLowerCase(Locale.ROOT);
        Comparator<Product> newest = Comparator.comparingInt(Product::getId).reversed();
        Comparator<Product> order = switch (s) {
            case "price-low" -> Comparator.<Product>comparingInt(p -> prices.get(p.getId())).thenComparing(newest);
            case "price-high" -> Comparator.<Product>comparingInt(p -> prices.get(p.getId())).reversed().thenComparing(newest);
            case "name" -> Comparator.comparing((Product p) -> p.getName() == null ? "" : p.getName().toLowerCase(Locale.ROOT));
            case "discount" -> Comparator.<Product>comparingDouble(p -> {
                int regular = p.getCost();
                return regular <= 0 ? 0 : (regular - prices.get(p.getId())) / (double) regular;
            }).reversed().thenComparing(newest);
            case "newest" -> newest;
            // Featured: a search's results rank by how well they matched first (best
            // match on top); everyone else keeps the old order - in stock first,
            // deals first among those, then newest. The shopper who explicitly
            // asked for price/name/newest/discount order gets exactly that; we
            // only re-rank the "no preference stated" default.
            default -> (relevance == null ? Comparator.<Product, Boolean>comparing(p -> false)
                    : Comparator.<Product>comparingDouble(p -> relevance.getOrDefault(p.getId(), 0d)).reversed())
                    .thenComparing(Comparator.<Product, Boolean>comparing(p -> p.getQuantity() <= 0))
                    .thenComparing(p -> !deals.contains(p.getId()))
                    .thenComparing(newest);
        };
        list.sort(order);
    }

    /** Fields a shopper's words are checked against, most-telling match first; weight is how much a hit there should count for ranking. */
    private record Field(int weight, String text) {}

    private static List<Field> fieldsOf(Product p) {
        return List.of(
                new Field(5, nz(p.getName())),
                new Field(4, nz(p.getCompatibleModel())),
                new Field(2, nz(p.getBrand())),
                new Field(2, nz(p.getCategory())),
                new Field(2, nz(p.getSubcategory())),
                new Field(1, nz(p.getStorage())),
                new Field(1, nz(p.getColor())),
                new Field(1, nz(p.getMemory())),
                new Field(1, nz(p.getDescription())),
                new Field(1, nz(p.getAbout())));
    }

    /**
     * Repair-parts terms shoppers use interchangeably for the same thing, so
     * searching "screen" also finds a listing that only says "display", and
     * "cell" finds "battery". Each inner set is one meaning; every word in it is
     * treated as a hit for every other word in the same set.
     */
    private static final List<Set<String>> SYNONYM_GROUPS = List.of(
            Set.of("screen", "display", "lcd"),
            Set.of("battery", "cell"),
            Set.of("charger", "adapter"),
            Set.of("microphone", "mic"),
            Set.of("speaker", "loudspeaker"),
            Set.of("keyboard", "keypad"),
            Set.of("motherboard", "mainboard"),
            Set.of("connector", "port"));

    private static final Map<String, Set<String>> SYNONYMS_BY_WORD = buildSynonymIndex();

    private static Map<String, Set<String>> buildSynonymIndex() {
        Map<String, Set<String>> index = new HashMap<>();
        for (Set<String> group : SYNONYM_GROUPS) {
            for (String word : group) {
                index.put(word, group);
            }
        }
        return index;
    }

    /** word itself, plus every term the repair-parts synonym list treats as meaning the same thing. */
    private static Set<String> withSynonyms(String word) {
        Set<String> group = SYNONYMS_BY_WORD.get(word);
        return group == null ? Set.of(word) : group;
    }

    /**
     * A near-miss typo ("iphne") still counts as a hit on "iphone": every word
     * in a field is compared to the shopper's word with trigram similarity
     * (the same measure PostgreSQL's pg_trgm extension uses), and a close
     * enough match - above {@link #FUZZY_THRESHOLD} - counts, scaled by how
     * close it was. The catalogue this runs over is held in memory (see the
     * class-level note on {@link CatalogueSource}), so matching happens here in
     * Java rather than as a database-side pg_trgm query; the similarity
     * measure is the same idea, just computed over the cached list instead of
     * costing a query per search.
     */
    private static final double FUZZY_THRESHOLD = 0.4;

    /** Too short a word makes fuzzy matching noisy (almost anything is "close" to a 2-letter word), so only words of 4+ letters get typo tolerance. */
    private static final int FUZZY_MIN_LENGTH = 4;

    /**
     * How well a product matches every one of the shopper's words: 0 when any
     * word misses entirely (so the product is excluded, same as before), else
     * the summed best-field score across all words (higher = more relevant),
     * used to both decide inclusion and rank the results.
     */
    private static double relevanceOf(Product p, String[] words) {
        List<Field> fields = fieldsOf(p);
        double total = 0;
        for (String w : words) {
            double best = 0;
            Set<String> candidates = withSynonyms(w);
            for (Field field : fields) {
                if (field.text().isEmpty()) {
                    continue;
                }
                String text = field.text().toLowerCase(Locale.ROOT);
                boolean direct = candidates.stream().anyMatch(text::contains);
                double fieldScore;
                if (direct) {
                    fieldScore = field.weight();
                } else if (w.length() >= FUZZY_MIN_LENGTH) {
                    double similarity = bestTokenSimilarity(w, text);
                    fieldScore = similarity >= FUZZY_THRESHOLD ? field.weight() * similarity : 0;
                } else {
                    fieldScore = 0;
                }
                best = Math.max(best, fieldScore);
            }
            if (best <= 0) {
                return 0; // every word must land somewhere, exactly as the old all-or-nothing match required
            }
            total += best;
        }
        return total;
    }

    private static double bestTokenSimilarity(String word, String text) {
        double best = 0;
        for (String token : SPACES.split(text.replaceAll("[^a-z0-9]+", " ").trim())) {
            if (token.isEmpty()) {
                continue;
            }
            best = Math.max(best, trigramSimilarity(word, token));
            if (best >= 1.0) {
                break;
            }
        }
        return best;
    }

    /** Jaccard similarity over padded character trigrams - 1.0 for an exact match, 0 for nothing shared, the same shape of measure pg_trgm's similarity() uses. */
    static double trigramSimilarity(String a, String b) {
        if (a.equals(b)) {
            return 1.0;
        }
        Set<String> ta = trigrams(a);
        Set<String> tb = trigrams(b);
        if (ta.isEmpty() || tb.isEmpty()) {
            return 0;
        }
        Set<String> intersection = new HashSet<>(ta);
        intersection.retainAll(tb);
        if (intersection.isEmpty()) {
            return 0;
        }
        Set<String> union = new HashSet<>(ta);
        union.addAll(tb);
        return (double) intersection.size() / union.size();
    }

    private static Set<String> trigrams(String s) {
        String padded = "  " + s + " ";
        Set<String> grams = new HashSet<>();
        for (int i = 0; i <= padded.length() - 3; i++) {
            grams.add(padded.substring(i, i + 3));
        }
        return grams;
    }

    /**
     * "What device do you have?" search for repair/spare parts. compatibleModel
     * is free text, comma-separated ("iPhone 11, iPhone 11 Pro, iPhone 11 Pro
     * Max"), so this is a plain case-insensitive substring match against the
     * whole field rather than an exact facet key - "iphone 11" matches every
     * variant above. A product with no compatibleModel never matches a device
     * search, but is untouched by every other filter.
     */
    private static boolean matchesCompatibleModel(Product p, String wanted) {
        String field = p.getCompatibleModel();
        if (field == null || field.isBlank()) {
            return false;
        }
        return field.toLowerCase(Locale.ROOT).contains(wanted.trim().toLowerCase(Locale.ROOT));
    }

    private static String[] words(String q) {
        if (q == null || q.isBlank()) {
            return new String[0];
        }
        return Arrays.stream(q.toLowerCase(Locale.ROOT).trim().split("\\s+"))
                .filter(w -> !w.isBlank()).limit(8).toArray(String[]::new);
    }

    private static Set<String> keys(List<String> values, Dim dim) {
        if (values == null) {
            return Set.of();
        }
        return values.stream()
                .flatMap(v -> Arrays.stream(v.split(",")))
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .map(dim.key)
                .collect(Collectors.toSet());
    }

    /** "Samsung", " samsung " and "SAMSUNG" are one brand. */
    static String plainKey(String raw) {
        return SPACES.matcher(raw.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /** "256GB", "256 GB" and "256gb" are one storage size. */
    static String sizeKey(String raw) {
        return SPACES.matcher(raw.trim()).replaceAll("").toUpperCase(Locale.ROOT);
    }

    private static String label(Dim dim, String raw) {
        if (dim == Dim.STORAGE || dim == Dim.MEMORY) {
            return sizeKey(raw);
        }
        String t = raw.trim().replaceAll("\\s+", " ");
        return dim == Dim.COLOR && !t.isEmpty() ? Character.toUpperCase(t.charAt(0)) + t.substring(1) : t;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * The approved catalogue, cached with the storefront's product pages. A
     * separate bean so the cache annotation is honoured (Spring proxies do not
     * intercept calls from inside the same class).
     */
    @Component
    @RequiredArgsConstructor
    public static class CatalogueSource {
        private final ProductRepository productRepository;

        // sync: when the entry expires during a rush, ONE request reloads the
        // catalogue and the rest wait for it. Without it every concurrent
        // request loaded all products with their images at once - 300
        // shoppers filtering at the moment of expiry ran the engine out of heap.
        @Cacheable(value = CacheConfig.PRODUCTS_APPROVED_CACHE, key = "'browse-all'", sync = true)
        public List<Product> approved() {
            return List.copyOf(productRepository.findAllByOrderByIdAsc(1));
        }
    }
}
