package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.mpesa.ExpressRequest;
import com.nawiri.rentpesa.engine.entity.Classification;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.config.CacheConfig;
import com.nawiri.rentpesa.engine.dto.PropertyDTO;
import com.nawiri.rentpesa.engine.dto.PropertyPaginationDTO;
import com.nawiri.rentpesa.engine.entity.ProductImages;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.repository.ClassificationRepository;
import com.nawiri.rentpesa.engine.repository.ProductImageRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.repository.UserRepository;
import com.nawiri.rentpesa.engine.service.ProductService;
import com.nawiri.rentpesa.engine.utils.Common;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProductServiceImpl implements ProductService {

    /** Ceiling for endpoints that return a list without paging. */
    private static final int MAX_UNPAGED_RESULTS = 500;

    /** Ceiling for a single search. */
    private static final int MAX_SEARCH_RESULTS = 100;

    /** The condition badge vocabulary every product card shows. Keep this in
     *  sync with the admin form's condition dropdown. */
    public static final List<String> CONDITION_VOCABULARY = List.of("New", "Refurbished", "Used", "For Parts");

    private final ProductRepository productRepository;
    private final ProductImageRepository productImageRepository;
    private final UserRepository userRepository;
    private final MpesaServiceImpl mpesaService;
    private final ClassificationRepository classificationRepository;

    @Value("${upload.path}")
    private String UPLOAD_PATH;

    @Override
    public List<Product> findAll() {

//        ExpressRequest expressRequest = new ExpressRequest();
//        expressRequest.setUserid(302);
//        expressRequest.setOrderid(1);
//        expressRequest.setUserphone("254717729123");
//        expressRequest.setAmount(1);
//        expressRequest.setPaymenttag("pay");
//        expressRequest.setPaymentreceipt("1" + Common.randomAlphaNumeric(4));
//        expressRequest.setPlatform("mobile");


//        Executors.newSingleThreadExecutor().execute(new Runnable() {
//            public void run() {
//                mpesaService.express(expressRequest);
//            }
//        });
        // The admin's product table asks for everything. Capped so the answer
        // stays a page-sized response as the catalogue grows; the storefront
        // pages through findAllApproved.
        List<Product> all = productRepository.findAllByOrderByIdAsc();
        if (all.size() > MAX_UNPAGED_RESULTS) {
            log.warn("Unpaged product list requested with {} products; returning the first {}",
                    all.size(), MAX_UNPAGED_RESULTS);
            return all.subList(0, MAX_UNPAGED_RESULTS);
        }
        return all;
    }

    @Override
    /**
     * Every approved product, capped.
     *
     * This backs public endpoints, so an uncapped version is a query anyone can
     * make arbitrarily expensive simply by the catalogue growing. Callers that
     * need to walk the whole catalogue should page through findAllApproved(page, size).
     */
    public List<Product> findAllApproved() {
        List<Product> all = productRepository.findAllByOrderByIdAsc(1);
        return all.size() <= MAX_UNPAGED_RESULTS ? all : all.subList(0, MAX_UNPAGED_RESULTS);
    }

    @Override
    // Cached: this is the storefront's main browse/paging endpoint, hit on
    // essentially every page load. See CacheConfig for why this is safe
    // against order/checkout correctness.
    // sync: one database load per page when the entry expires mid-rush, not one per waiting request.
    @Cacheable(value = CacheConfig.PRODUCTS_APPROVED_CACHE, sync = true)
    public List<Product> findAllApproved(int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.max(1, Math.min(size, 200));
        return productRepository.findAllByStatusOrderByIdDesc(
                1,
                PageRequest.of(safePage, safeSize)
        );
    }

    @Override
    public List<Product> findAllById(int id) {
        Product product = productRepository.findById(id);
        return product == null ? List.of() : List.of(product);
    }

    @Override
    // Cached: the product detail page. Never cache a miss, so a product id
    // that does not exist yet never "sticks" as not-found.
    @Cacheable(value = CacheConfig.PRODUCT_BY_ID_CACHE, key = "#p0", unless = "#result == null")
    public Product findById(int id) {
        return  productRepository.findById(id);
    }

    @Override
    public Product findByName(String name) {
        return productRepository.findByName(name);
    }

    @Override
    @Caching(evict = {
            @CacheEvict(value = CacheConfig.PRODUCT_BY_ID_CACHE, key = "#p0"),
            @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    })
    public Product delete(int id) {
        Product product = productRepository.findById(id);
        if (product == null)
            throw new EntityNotFoundException("The product does not exist");

        product.setStatus(-1);
        return productRepository.save(product);
    }

    @Override
    public PropertyPaginationDTO findAllPagination(int page, int size){
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.max(1, Math.min(size, 200)));
        Page<Product> pg =  productRepository.findAllByOrderById(pageable);
        List<Product> properties = pg.getContent();
        long elements = pg.getTotalElements();
        long pages = pg.getTotalPages();
        return PropertyPaginationDTO.builder()
                .properties(properties)
                .elements(elements)
                .pages(pages)
                .build();

    }

    @Override
    public List<Product> findAllByType(String type) {
        if (clean(type).isEmpty()) {
            return List.of();
        }
        return productRepository.findAllByCategoryIgnoreCaseAndStatus(type.trim(), 1);
    }

    @Override
    public List<Product> findAllByCategoryExcludingId(int id, String category) {

        return productRepository.findAllByCategoryExcludingId(id, category);
    }

    @Override
    public List<Product> findAllBySubCategoryExcludingId(int id, String subcategory) {
        return productRepository.findAllBySubCategoryExcludingId(id, subcategory);
    }

    @Override
    public List<Product> findAllByLocation(double latitude, double longitude) {
        if (!isCoordinateValid(latitude, longitude)) {
            return List.of();
        }
        return findAllApproved().stream()
                .filter(product -> isCoordinateValid(product.getLatitude(), product.getLongitude()))
                .filter(product -> distanceInKilometres(latitude, longitude, product.getLatitude(), product.getLongitude()) <= 50)
                .toList();
    }

    @Override
    public List<Product> findAllByLocationAndType(double latitude, double longitude, String type) {
        String category = clean(type);
        return findAllByLocation(latitude, longitude).stream()
                .filter(product -> product.getCategory() != null && product.getCategory().equalsIgnoreCase(category))
                .toList();
    }



    @Override
    // A new product changes what the listing caches hold.
    @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    public Product save(String name, String category, String subcategory, int classification, String color, String brand,
                        String memory, String storage, int cost, int rating, int discount, int quantity,
                        String condition, String description, String about, String warranty, String processor,
                        String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                        String compatibleModel, MultipartFile coverImage, MultipartFile[] files) {

        validateProductInput(name, category, subcategory, cost, discount, quantity, coverImage, files);

        validateProductFields(name, category, subcategory, cost, discount, quantity, rating);
        assertNameFree(name, -1);
        Classification classification1 = classificationRepository.findById(classification)
                .orElseThrow(() -> new EntityNotFoundException("The classification does not exist"));
        String coverImageName = storeProductImage(coverImage);

        log.info("subcateg {}", subcategory.trim());
        String subcateg = subcategory.trim();
        if (subcategory.trim().equals("All-In-One Desktops")){
            subcateg = "All In One Desktops";
        }
        Product product = Product.builder()
                .name(name.trim())
                .category(category.trim())
                .subcategory(subcateg)
                .classification(classification1)
                .color(color.trim())
                .brand(brand.trim())
                .memory(memory.trim())
                .storage(storage.trim())
                .warranty(clean(warranty))
                .processor(clean(processor))
                .screenSize(clean(screenSize))
                .sellerNotes(clean(sellerNotes))
                .deliveryEstimate(clean(deliveryEstimate))
                .returnPolicy(clean(returnPolicy))
                .compatibleModel(clean(compatibleModel))
                .cost(cost)
                .quantity(quantity)
                .condition(normalizeCondition(condition))
                .description(description.trim())
                .about(about.trim())
                .location("nil")
                .latitude(0.1)
                .longitude(0.1)
                .dimensions("nil")
                .discount(discount)
                .weight(0)
                .rating(rating)
                .status(0)
                .coverimage(coverImageName)
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();

        Product product1 = productRepository.save(product);

        Arrays.stream(files).forEach(file -> {
            String productImageName = storeProductImage(file);
            ProductImages productImage = ProductImages.builder()
                    .name(productImageName)
                    .productfk(product1.getId())
                    .build();
            productImageRepository.save(productImage);
        });
        return product1;
    }

    @Override
    @Caching(evict = {
            @CacheEvict(value = CacheConfig.PRODUCT_BY_ID_CACHE, key = "#p0"),
            @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    })
    @org.springframework.transaction.annotation.Transactional
    public Product edit(int id, String name, String category, String subcategory, String classification, String color,
                        String brand, String memory, String storage, String condition, int cost, int rating,
                        int discount, int quantity, String description, String about, String warranty, String processor,
                        String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                        String compatibleModel, Integer originalQuantity) {
        Product product = productRepository.findById(id);

        if (product == null){
            throw new EntityNotFoundException("The product does not exist");
        }

        validateProductFields(name, category, subcategory, cost, discount, quantity, rating);
        assertNameFree(name, product.getId());
        Classification classification1 = resolveClassification(classification, product.getClassification());

        product.setName(name.trim());
        product.setCategory(category.trim());
        product.setSubcategory(subcategory.trim());
        product.setColor(color.trim());
        product.setBrand(brand.trim());
        product.setMemory(memory.trim());
        product.setStorage(storage.trim());
        if (condition != null && !condition.trim().isEmpty()) {
            product.setCondition(normalizeCondition(condition));
        }
        if (warranty != null) product.setWarranty(clean(warranty));
        if (processor != null) product.setProcessor(clean(processor));
        if (screenSize != null) product.setScreenSize(clean(screenSize));
        if (sellerNotes != null) product.setSellerNotes(clean(sellerNotes));
        if (deliveryEstimate != null) product.setDeliveryEstimate(clean(deliveryEstimate));
        if (returnPolicy != null) product.setReturnPolicy(clean(returnPolicy));
        if (compatibleModel != null) product.setCompatibleModel(clean(compatibleModel));
        product.setCost(cost);
        product.setRating(rating);
        product.setDiscount(discount);
        product.setDescription(description.trim());
        product.setClassification(classification1);
        product.setAbout(about.trim());

        // Stock is changed by the difference the admin made, not set to the
        // number in the form. The form shows what stock was when it opened; if
        // ten sold while it was open, saving "50" used to put those ten back.
        // Without the opening figure (an older admin) stock is left as it is.
        if (originalQuantity != null && quantity != originalQuantity) {
            int delta = quantity - originalQuantity;
            if (productRepository.adjustStock(product.getId(), delta) == 0) {
                throw new BadRequestException("Stock changed while you were editing - only "
                        + productRepository.currentStock(product.getId()) + " left now. Reopen the product and try again.");
            }
            log.info("Product {} stock adjusted by {} in an admin edit", product.getId(), delta);
        } else if (originalQuantity == null && quantity != product.getQuantity()) {
            log.warn("Product {} edit sent a stock figure without originalQuantity; stock left unchanged", product.getId());
        }
        Product saved = productRepository.save(product);
        Integer live = productRepository.currentStock(saved.getId());
        if (live != null) {
            saved.setQuantity(live); // for the reply only; never written (see Product#quantity)
        }
        return saved;
    }

    @Override
    // Creates a new product; the original (id) is untouched, so only the listing cache needs clearing.
    @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    public Product copy(int id, String name, String category, String subcategory, String classification, String color,
                        String brand, String memory, String storage, String condition, int cost, int rating, int discount,
                        int quantity, String description, String about, String warranty, String processor,
                        String screenSize, String sellerNotes, String deliveryEstimate, String returnPolicy,
                        String compatibleModel) {
        Product product = productRepository.findById(id);

        if (product == null){
            throw new EntityNotFoundException("The product does not exist");
        }

        validateProductFields(name, category, subcategory, cost, discount, quantity, rating);
        // A copy must be told apart from its original: the shop looks products
        // up by name, and two with the same name broke those lookups.
        assertNameFree(name, -1);
        Classification classification1 = resolveClassification(classification, product.getClassification());


//        product.setName(name.trim());
//        product.setCategory(category.trim());
//        product.setSubcategory(subcategory.trim());
//        product.setColor(color.trim());
//        product.setBrand(brand.trim());
//        product.setMemory(memory.trim());
//        product.setStorage(storage.trim());
//        product.setCost(cost);
//        product.setRating(rating);
//        product.setDiscount(discount);
//        product.setQuantity(quantity);
//        product.setDescription(description.trim());
//        product.setClassification(classification1);
//        product.setAbout(about.trim());

        Product _product = Product.builder()
                .name(name.trim())
                .category(category.trim())
                .subcategory(subcategory.trim())
                .classification(classification1)
                .color(color.trim())
                .brand(brand.trim())
                .memory(memory.trim())
                .storage(storage.trim())
                .warranty(valueOrExisting(warranty, product.getWarranty()))
                .processor(valueOrExisting(processor, product.getProcessor()))
                .screenSize(valueOrExisting(screenSize, product.getScreenSize()))
                .sellerNotes(valueOrExisting(sellerNotes, product.getSellerNotes()))
                .deliveryEstimate(valueOrExisting(deliveryEstimate, product.getDeliveryEstimate()))
                .returnPolicy(valueOrExisting(returnPolicy, product.getReturnPolicy()))
                .compatibleModel(valueOrExisting(compatibleModel, product.getCompatibleModel()))
                .cost(cost)
                .quantity(quantity)
                .condition(normalizeCondition(valueOrExisting(condition, product.getCondition())))
                .description(description.trim())
                .about(about.trim())
                .location("nil")
                .latitude(0.1)
                .longitude(0.1)
                .dimensions("nil")
                .discount(discount)
                .weight(0)
                .rating(rating)
                .status(0)
                .coverimage(product.getCoverimage())
                .datecreated(new Timestamp(System.currentTimeMillis()))
                .build();

        Product p = productRepository.save(_product);

        List<ProductImages> productImages = productImageRepository.findByProductfk(product.getId());
        for (ProductImages productImages1 : productImages){
            ProductImages productImage = ProductImages.builder()
                    .name(productImages1.getName())
                    .productfk(p.getId())
                    .build();
            productImageRepository.save(productImage);
        }
        return p;
    }

    @Override
    // All rows or none. A bad row now stops the import; without this the rows
    // before it were already saved, leaving half a file in the catalogue.
    @org.springframework.transaction.annotation.Transactional
    @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    public List<Product> uploadCsv(MultipartFile file) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(file.getInputStream()));
             CSVParser csvParser = new CSVParser(reader, CSVFormat.DEFAULT.withFirstRecordAsHeader())) {
            String name, category, subcategory, color, brand, memory, storage, description,about,cost,
                    quantity,discount,rating,coverimage,photo1,photo2,photo3,photo4;

            // CSVRecord#get(String) throws IllegalArgumentException for a column
            // that was never in the header row at all (as opposed to a blank
            // value), which nothing below catches - a raw 500 with no useful
            // message for whoever uploaded a file missing a column. Check once,
            // up front, instead of failing on the first data row.
            List<String> requiredColumns = java.util.List.of("name", "category", "subcategory", "color", "brand",
                    "memory", "storage", "description", "about", "cost", "quantity", "discount", "rating",
                    "coverimage", "photo1", "photo2", "photo3", "photo4");
            List<String> headerNames = csvParser.getHeaderNames();
            List<String> missingColumns = requiredColumns.stream()
                    .filter(c -> !headerNames.contains(c)).toList();
            if (!missingColumns.isEmpty()) {
                throw new BadRequestException("The CSV is missing column(s): " + String.join(", ", missingColumns));
            }

            List<Product> productList = new ArrayList<>();
            for (CSVRecord record : csvParser) {
                name = record.get("name");  // column name
                category = record.get("category"); // column category
                subcategory = record.get("subcategory"); // column subcategory
                color = record.get("color"); // column color
                brand = record.get("brand"); // column brand
                memory = record.get("memory"); // column memory
                storage = record.get("storage"); // column storage
                description = record.get("description"); // column description
                about = record.get("about"); // column about
                cost = record.get("cost"); // column cost
                quantity = record.get("quantity"); // column quantity
                discount = record.get("discount"); // column discount
                rating = record.get("rating"); // column discount
                coverimage = record.get("coverimage"); // column coverimage
                photo1 = record.get("photo1"); // column photo1
                photo2 = record.get("photo2"); // column photo2
                photo3 = record.get("photo3"); // column photo3
                photo4 = record.get("photo4"); // column photo4

                // Process the data (e.g., save to DB)
                log.info("name {}, category {}, subcategory {}, color {}, brand {}, memory {}, storage {}, description {}, " +
                        "about {}, cost {}, quantity {}, discount {}, rating {}, coverimage {}", name, category, subcategory,
                        color, brand, memory, storage, description, about, cost, quantity, discount, rating, coverimage);

                // Same checks as adding a product by hand. The import used to save
                // cost and discount straight from the file, which is how a
                // negative discount reached the live catalogue.
                int parsedCost, parsedQuantity, parsedDiscount, parsedRating;
                try {
                    parsedCost = Integer.parseInt(clean(cost));
                    parsedQuantity = Integer.parseInt(clean(quantity));
                    parsedDiscount = Integer.parseInt(clean(discount));
                    parsedRating = Integer.parseInt(clean(rating));
                } catch (NumberFormatException notANumber) {
                    throw new BadRequestException("Row " + record.getRecordNumber()
                            + ": cost, quantity, discount and rating must be whole numbers");
                }
                try {
                    validateProductFields(name, category, subcategory, parsedCost, parsedDiscount,
                            parsedQuantity, parsedRating);
                } catch (BadRequestException invalid) {
                    throw new BadRequestException("Row " + record.getRecordNumber() + ": " + invalid.getMessage());
                }

                Classification classification1 = classificationRepository.findByName("Hot Deals");
                log.info("classification1---------- {}", classification1);
                Product _product = Product.builder()
                        .name(name.trim())
                        .category(category.trim())
                        .subcategory(subcategory.trim())
                        .classification(classification1)
                        .color(color.trim())
                        .brand(brand.trim())
                        .memory(memory.trim())
                        .storage(storage.trim())
                        .cost(parsedCost)
                        .quantity(parsedQuantity)
                        .condition("New")
                        .description(description.trim())
                        .about(about.trim())
                        .location("nil")
                        .latitude(0.1)
                        .longitude(0.1)
                        .dimensions("nil")
                        .discount(parsedDiscount)
                        .weight(0)
                        .rating(parsedRating)
                        .status(0)
                        .coverimage(coverimage)
                        .datecreated(new Timestamp(System.currentTimeMillis()))
                        .build();
                Product p = productRepository.save(_product);
                productList.add(p);

                ProductImages productImage = ProductImages.builder()
                        .name(photo1)
                        .productfk(p.getId())
                        .build();
                ProductImages productImage2 = ProductImages.builder()
                        .name(photo2)
                        .productfk(p.getId())
                        .build();
                ProductImages productImage3 = ProductImages.builder()
                        .name(photo3)
                        .productfk(p.getId())
                        .build();
                ProductImages productImage4 = ProductImages.builder()
                        .name(photo4)
                        .productfk(p.getId())
                        .build();
                List<ProductImages> productImages = Arrays.asList(productImage, productImage2, productImage3, productImage4);
                productImageRepository.saveAll(productImages);
            }

            return productList;

        } catch (IOException e) {
            log.error("upload csv {}", e.getLocalizedMessage());
            throw new BadRequestException("Problem uploading csv");
        }
    }

    @Override
    @Caching(evict = {
            @CacheEvict(value = CacheConfig.PRODUCT_BY_ID_CACHE, key = "#p0"),
            @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    })
    public Product editImage(int id, MultipartFile image, String img, int tag) {
        log.info("id {}", id);
        log.info("image {}", image);
        log.info("img {}", img);
        log.info("tag {}", tag);

        Product product = productRepository.findById(id);

        if (product == null){
            throw new EntityNotFoundException("The product does not exist");
        }

        String newImage = storeProductImage(image);
        log.info("editImage {}", newImage);
        log.info("product {}", product);

        if (tag == 0){
            product.setCoverimage(newImage);
        } else {
            List<ProductImages> productImages = new ArrayList<>();
            for (ProductImages p : product.getProductImages()){
                if (p.getName().equals(img)){
                    log.info("the image => {}", p );
                    p.setName(newImage);
                    productImages.add(p);
                } else {
                    log.info("images => {}", p );
                    productImages.add(p);
                }
            }
            product.setProductImages(productImages);
        }

//       ProductImages productImages = productImageRepository.findByName(img);
//        log.info("productImages {}",productImages);
        return productRepository.save(product);

        //return null;
    }

    @Override
    public List<Product> findAllByClassification(int classification) {
        Optional<Classification> classification1 = classificationRepository.findById(classification);
        if (classification1.isEmpty()){
            throw new EntityNotFoundException("The classification does not exist");
        }
        return productRepository.findAllByClassificationAndStatus(classification1.get(), 1);
    }

    @Override
    public List<Product> findByCategory(String name) {
        return productRepository.findAllByCategoryIgnoreCaseAndStatus(clean(name), 1);
    }

    @Override
    public List<Product> findAllProductsBySubcategory(String name) {
        log.info("findAllProductsBySubcategory {}", name);
        return productRepository.findAllBySubcategoryIgnoreCaseAndStatus(clean(name), 1);
    }


    @Override
    public List<Product> search(String name) {
        log.info("search {}", name);
        if (clean(name).isEmpty()){
            return new ArrayList<>();
        }
        // A one character search matches most of the catalogue, so the result
        // set is capped rather than left to grow with the shop.
        List<Product> matches = productRepository.findAllByNameContainingIgnoreCaseAndStatus(name.trim(), 1);
        return matches.size() <= MAX_SEARCH_RESULTS ? matches : matches.subList(0, MAX_SEARCH_RESULTS);
    }

    @Override
    public List<String> search2(String name) {
        if (clean(name).length() < 2) {
            return List.of();
        }
        return productRepository.search2(name.trim()).stream().limit(MAX_SEARCH_RESULTS)
                .map(String::toUpperCase).collect(Collectors.toList());
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * Maps whatever condition text arrives - a fresh admin pick, a stale
     * free-text value already sitting in the catalogue, or a CSV import row -
     * onto the fixed badge vocabulary ({@link #CONDITION_VOCABULARY}). The
     * admin dropdown already restricts new input, but this keeps the server
     * the source of truth so the badge shown to shoppers is never arbitrary
     * text, however the value arrived (direct API call, an older client, a
     * bulk import). Unrecognised text falls back to "Used" - of the four
     * values, the only one that is never an overclaim for a listing nobody
     * graded.
     */
    private String normalizeCondition(String condition) {
        String trimmed = clean(condition);
        if (trimmed.isEmpty()) {
            return "Used";
        }
        for (String exact : CONDITION_VOCABULARY) {
            if (exact.equalsIgnoreCase(trimmed)) {
                return exact;
            }
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("part") || lower.contains("spare")) {
            return "For Parts";
        }
        if (lower.contains("refurb")) {
            return "Refurbished";
        }
        if (lower.contains("used") || lower.contains("second") || lower.contains("pre-owned")
                || lower.contains("preowned") || lower.contains("pre owned")) {
            return "Used";
        }
        if (lower.contains("new")) {
            return "New";
        }
        return "Used";
    }

    private boolean isCoordinateValid(double latitude, double longitude) {
        return latitude >= -90 && latitude <= 90 && longitude >= -180 && longitude <= 180
                && !(latitude == 0 && longitude == 0);
    }

    private double distanceInKilometres(double firstLatitude, double firstLongitude,
                                        double secondLatitude, double secondLongitude) {
        double latitudeDistance = Math.toRadians(secondLatitude - firstLatitude);
        double longitudeDistance = Math.toRadians(secondLongitude - firstLongitude);
        double startLatitude = Math.toRadians(firstLatitude);
        double endLatitude = Math.toRadians(secondLatitude);
        double haversine = Math.sin(latitudeDistance / 2) * Math.sin(latitudeDistance / 2)
                + Math.cos(startLatitude) * Math.cos(endLatitude)
                * Math.sin(longitudeDistance / 2) * Math.sin(longitudeDistance / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(haversine), Math.sqrt(1 - haversine));
    }

    private void validateProductInput(String name, String category, String subcategory, int cost, int discount,
                                      int quantity, MultipartFile coverImage, MultipartFile[] files) {
        if (clean(name).isEmpty() || clean(category).isEmpty() || clean(subcategory).isEmpty()) {
            throw new BadRequestException("Name, category and subcategory are required");
        }
        if (cost <= 0 || discount < 0 || discount > cost || quantity < 0) {
            throw new BadRequestException("Product price, discount or quantity is invalid");
        }
        if (coverImage == null || coverImage.isEmpty()) {
            throw new BadRequestException("A cover image is required");
        }
        if (files == null || files.length < 2 || files.length > 7) {
            throw new BadRequestException("Add between two and seven gallery images");
        }
    }

    /** The rules every create, edit, copy and CSV row must meet. */
    private void validateProductFields(String name, String category, String subcategory, int cost, int discount,
                                       int quantity, int rating) {
        if (clean(name).isEmpty() || clean(category).isEmpty() || clean(subcategory).isEmpty()) {
            throw new BadRequestException("Name, category and subcategory are required");
        }
        if (clean(name).length() > 255) {
            throw new BadRequestException("The product name is too long");
        }
        if (cost <= 0 || discount < 0 || discount >= cost || quantity < 0) {
            throw new BadRequestException("Price must be above zero, the discount below the price, and stock not negative");
        }
        // A 0-5 star score: the storefront draws one star per point, and 6-8
        // (typed by hand over time) drew a broken row of stars.
        if (rating < 0 || rating > 5) {
            throw new BadRequestException("Rating must be between 0 and 5");
        }
    }

    /** Product names are unique (case-insensitive); lookups by name depend on it. */
    private void assertNameFree(String name, int ownId) {
        Product existing = productRepository.findFirstByNameIgnoreCaseAndStatusNot(clean(name), -1);
        if (existing != null && existing.getId() != ownId) {
            throw new EntityExistsException("Another product is already called \"" + clean(name) + "\"");
        }
    }

    private String storeProductImage(MultipartFile file) {
        if (file == null || file.isEmpty() || file.getSize() > 2_000_000) {
            throw new BadRequestException("Each product image must be smaller than 2 MB");
        }
        // The declared Content-Type is whatever the uploader typed. Judge the
        // bytes, and give the stored file the extension those bytes earn, so a
        // script cannot arrive wearing a picture's name.
        String kind = com.nawiri.rentpesa.engine.utils.UploadedFileType.extensionFor(file);
        if (kind == null || "pdf".equals(kind)) {
            throw new BadRequestException("Only image files are supported");
        }
        String originalName = Optional.ofNullable(file.getOriginalFilename()).orElse("product-image");
        originalName = Paths.get(originalName).getFileName().toString()
                .replaceAll("[^A-Za-z0-9._-]", "");
        int dot = originalName.lastIndexOf('.');
        if (dot > 0) {
            originalName = originalName.substring(0, dot);
        }
        if (originalName.isBlank()) {
            originalName = "product-image";
        }
        String storedName = System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8)
                + "_" + originalName + "." + kind;
        Path uploadDirectory = Paths.get(UPLOAD_PATH).toAbsolutePath().normalize();
        Path destination = uploadDirectory.resolve(storedName).normalize();
        if (!destination.startsWith(uploadDirectory)) {
            throw new BadRequestException("The image filename is invalid");
        }
        try {
            Files.createDirectories(uploadDirectory);
            file.transferTo(destination);
        } catch (IOException exception) {
            log.error("Could not store product image {}", originalName, exception);
            throw new BadRequestException("The product image could not be stored");
        }
        return storedName;
    }

    private String valueOrExisting(String value, String existingValue) {
        return value == null || value.trim().isEmpty() ? clean(existingValue) : value.trim();
    }

    private Classification resolveClassification(String name, Classification existing) {
        String value = clean(name);
        if (value.isEmpty() || "none".equalsIgnoreCase(value) || "null".equalsIgnoreCase(value)) {
            return existing;
        }
        Classification classification = classificationRepository.findByName(value);
        return classification == null ? existing : classification;
    }

    @Override
    @Caching(evict = {
            @CacheEvict(value = CacheConfig.PRODUCT_BY_ID_CACHE, key = "#p0"),
            @CacheEvict(value = CacheConfig.PRODUCTS_APPROVED_CACHE, allEntries = true)
    })
    public Product updateStatus(int id, int status) {
        Product product = productRepository.findById(id);

        if (product == null){
            throw new EntityNotFoundException("The product does not exist");
        }

        // -1 deleted, 0 awaiting approval, 1 live. Anything else hid the product
        // from every list without a way to find it again.
        if (status != -1 && status != 0 && status != 1) {
            throw new BadRequestException("Unknown product status");
        }
        product.setStatus(status);
        return productRepository.save(product);
    }

    private Map<String, Double> calculateRadius(double latitude, double longitude){
        Map<String, Double> radius = new HashMap<>();
        int rad = 30;
        log.info("{} {} ", new Object[]{latitude, longitude});
        double r = 6371.0;
        double maxLat = latitude + Math.toDegrees((double)rad / r);
        double minLat = latitude - Math.toDegrees((double)rad / r);
        double maxLng = longitude + Math.toDegrees(Math.asin((double)rad / r) / Math.cos(Math.toRadians(latitude)));
        double minLng = longitude - Math.toDegrees(Math.asin((double)rad / r) / Math.cos(Math.toRadians(latitude)));
        radius.put("maxLat", maxLat);
        radius.put("minLat", minLat);
        radius.put("maxLng", maxLng);
        radius.put("minLng", minLng);

        return radius;
    }

    private List<PropertyDTO> sort(List<PropertyDTO> list, double lat, double lng) {
        Map<Integer, Long> map = new HashMap();
        Iterator var7 = list.iterator();

        while(var7.hasNext()) {
            PropertyDTO listing = (PropertyDTO)var7.next();
            long distance = Common.distance(lat, lng, listing.getLatitude(), listing.getLongitude());
            log.info("teDistance => {} - {}", listing.getTitle() + ":" + listing.getLocation(), distance);
            map.put(listing.getId(), distance);
        }

        List<PropertyDTO> list2 = new ArrayList();
        LinkedHashMap<Integer, Long> sortedMap = new LinkedHashMap();
        map.entrySet().stream().sorted(Map.Entry.comparingByValue()).forEachOrdered((x) -> {
            sortedMap.put((Integer)x.getKey(), (Long)x.getValue());
        });
        Iterator var18 = sortedMap.entrySet().iterator();

        while(true) {
            while(var18.hasNext()) {
                Map.Entry<Integer, Long> entry = (Map.Entry)var18.next();
                int key = (Integer)entry.getKey();
                long val = (Long)entry.getValue();
                Iterator var14 = list.iterator();

                while(var14.hasNext()) {
                    PropertyDTO hostDTO = (PropertyDTO)var14.next();
                    if (hostDTO.getId() == key) {
                        list2.add(hostDTO);
                        break;
                    }
                }
            }

            return list2;
        }
    }
    private List<Product> sort2(List<Product> list, double lat, double lng) {
        Map<Integer, Long> map = new HashMap();
        Iterator var7 = list.iterator();

        while(var7.hasNext()) {
            Product listing = (Product)var7.next();
            long distance = Common.distance(lat, lng, listing.getLatitude(), listing.getLongitude());
            log.info("teDistance => {} - {}", listing.getName() + ":" + listing.getLocation(), distance);
            map.put(listing.getId(), distance);
        }

        List<Product> list2 = new ArrayList();
        LinkedHashMap<Integer, Long> sortedMap = new LinkedHashMap();
        map.entrySet().stream().sorted(Map.Entry.comparingByValue()).forEachOrdered((x) -> {
            sortedMap.put((Integer)x.getKey(), (Long)x.getValue());
        });
        Iterator var18 = sortedMap.entrySet().iterator();

        while(true) {
            while(var18.hasNext()) {
                Map.Entry<Integer, Long> entry = (Map.Entry)var18.next();
                int key = (Integer)entry.getKey();
                long val = (Long)entry.getValue();
                Iterator var14 = list.iterator();

                while(var14.hasNext()) {
                    Product hostDTO = (Product)var14.next();
                    if (hostDTO.getId() == key) {
                        list2.add(hostDTO);
                        break;
                    }
                }
            }

            return list2;
        }
    }
}
