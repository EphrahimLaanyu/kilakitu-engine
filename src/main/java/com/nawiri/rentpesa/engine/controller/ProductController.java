package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.*;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import jakarta.persistence.EntityNotFoundException;
import com.nawiri.rentpesa.engine.service.ProductService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.Arrays;
import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/product")
public class ProductController {
    private final ProductService productService;
    private final com.nawiri.rentpesa.engine.serviceimpl.CatalogueService catalogueService;

    @PostMapping("/save")
    public ResponseEntity<Product> saveListing(
            @RequestParam("name") String name,
            @RequestParam("category") String category,
            @RequestParam("subcategory") String subcategory,
            @RequestParam("classification") int classification,
            @RequestParam("color") String color,
            @RequestParam("brand") String brand,
            @RequestParam("memory") String memory,
            @RequestParam("storage") String storage,
            @RequestParam("cost") int cost,
            @RequestParam("rating") int rating,
            @RequestParam("discount") int discount,
            @RequestParam("quantity") int quantity,
            @RequestParam("condition") String condition,
            @RequestParam("description") String description,
            @RequestParam("about") String about,
            @RequestParam(value = "warranty", required = false, defaultValue = "") String warranty,
            @RequestParam(value = "processor", required = false, defaultValue = "") String processor,
            @RequestParam(value = "screenSize", required = false, defaultValue = "") String screenSize,
            @RequestParam(value = "sellerNotes", required = false, defaultValue = "") String sellerNotes,
            @RequestParam(value = "deliveryEstimate", required = false, defaultValue = "") String deliveryEstimate,
            @RequestParam(value = "returnPolicy", required = false, defaultValue = "") String returnPolicy,
            @RequestParam(value = "compatibleModel", required = false, defaultValue = "") String compatibleModel,
            @RequestParam("coverimage") MultipartFile coverimage,
            @RequestParam("files") MultipartFile[] files) {
        log.info("Saving product name={} category={} subcategory={} classification={} imageCount={}",
                name, category, subcategory, classification, files.length);
        return ResponseEntity.ok(productService.save(name, category, subcategory, classification, color, brand,
                memory, storage, cost, rating, discount, quantity, condition, description, about, warranty,
                processor, screenSize, sellerNotes, deliveryEstimate, returnPolicy, compatibleModel, coverimage, files));
    }

    @PostMapping("/save2")
    public ResponseEntity<Product> saveListing2(@RequestBody SaveProduct saveProduct,
            @RequestParam("coverimage") MultipartFile coverimage,
            @RequestParam("files") MultipartFile[] files) {
        log.info("Saving product from structured form with imageCount={}", files.length);
        return ResponseEntity.ok(productService.save(saveProduct.getName(), saveProduct.getCategory(), saveProduct.getSubcategory(),
                saveProduct.getClassification(), saveProduct.getColor(), saveProduct.getBrand(), saveProduct.getMemory(),
                saveProduct.getStorage(), saveProduct.getCost(),  saveProduct.getRating(), saveProduct.getDiscount(),
                saveProduct.getQuantity(), saveProduct.getCondition(), saveProduct.getDescription(), saveProduct.getAbout(),
                saveProduct.getWarranty(), saveProduct.getProcessor(), saveProduct.getScreenSize(), saveProduct.getSellerNotes(),
                saveProduct.getDeliveryEstimate(), saveProduct.getReturnPolicy(), saveProduct.getCompatibleModel(), coverimage, files));
    }
    @PutMapping("/edit")
    public ResponseEntity<Product> editListing(@RequestBody EditProduct editProduct) {
        log.info("Editing product id={}", editProduct.getId());
        return ResponseEntity.ok(productService.edit(editProduct.getId(), editProduct.getName(), editProduct.getCategory(),
                editProduct.getSubcategory(), editProduct.getClassification(), editProduct.getColor(), editProduct.getBrand(),
                editProduct.getMemory(), editProduct.getStorage(), editProduct.getCondition(), editProduct.getCost(),
                editProduct.getRating(), editProduct.getDiscount(), editProduct.getQuantity(), editProduct.getDescription(), editProduct.getAbout(),
                editProduct.getWarranty(), editProduct.getProcessor(), editProduct.getScreenSize(), editProduct.getSellerNotes(),
                editProduct.getDeliveryEstimate(), editProduct.getReturnPolicy(), editProduct.getCompatibleModel(), editProduct.getOriginalQuantity()));
    }

    @PostMapping("/copy")
    public ResponseEntity<Product> copy(@RequestBody EditProduct editProduct) {
        log.info("Copying product id={}", editProduct.getId());
        return ResponseEntity.ok(productService.copy(editProduct.getId(), editProduct.getName(), editProduct.getCategory(),
                editProduct.getSubcategory(), editProduct.getClassification(), editProduct.getColor(), editProduct.getBrand(),
                editProduct.getMemory(), editProduct.getStorage(), editProduct.getCondition(), editProduct.getCost(),
                editProduct.getRating(), editProduct.getDiscount(), editProduct.getQuantity(), editProduct.getDescription(), editProduct.getAbout(),
                editProduct.getWarranty(), editProduct.getProcessor(), editProduct.getScreenSize(), editProduct.getSellerNotes(),
                editProduct.getDeliveryEstimate(), editProduct.getReturnPolicy(), editProduct.getCompatibleModel()));
    }

    @PostMapping("/uploadcsv")
    public ResponseEntity<List<Product>> uploadCSVFile(@RequestParam("file") MultipartFile file) {
        String originalFilename = file.getOriginalFilename();
        if (file.isEmpty() || originalFilename == null || !originalFilename.toLowerCase().endsWith(".csv")) {
            throw new BadRequestException("Improper file");
        }
       return ResponseEntity.ok(productService.uploadCsv(file));
    }
    @PutMapping("/editimage")
    public ResponseEntity<Product> editImage(
            @RequestParam("id") int id,
            @RequestParam("image") MultipartFile image,
            @RequestParam("img") String img,
            @RequestParam("tag") int tag) {
        log.info("Updating image for product id={} tag={}", id, tag);
        return ResponseEntity.ok(productService.editImage(id, image, img, tag));
    }

    @PutMapping("/status")
    public ResponseEntity<Product> editStatus(
            @RequestParam("id") int id,
            @RequestParam("status") int status) {
        log.info("updateStatus {} {} ", id, status);
        return ResponseEntity.ok(productService.updateStatus(id, status));
    }

    @GetMapping("/findAll")
    public ResponseEntity<List<Product>> findAll() {
        return ResponseEntity.ok(productService.findAll());
    }
    @GetMapping("/findAllApproved")
    public ResponseEntity<List<Product>> findAllApproved(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "96") int size) {
        return ResponseEntity.ok(productService.findAllApproved(page, size));
    }
    /**
     * Catalogue search with filters and counts (V16). Filters across the whole
     * catalogue, not just a loaded page; list filters take repeated or
     * comma-separated values. See CatalogueService.
     */
    @GetMapping("/browse")
    public ResponseEntity<com.nawiri.rentpesa.engine.dto.shop.ShopDtos.BrowsePage> browse(
            @RequestParam(value = "q", required = false) String q,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "subcategory", required = false) String subcategory,
            @RequestParam(value = "classification", required = false) Integer classification,
            @RequestParam(value = "brand", required = false) List<String> brand,
            @RequestParam(value = "storage", required = false) List<String> storage,
            @RequestParam(value = "color", required = false) List<String> color,
            @RequestParam(value = "memory", required = false) List<String> memory,
            @RequestParam(value = "condition", required = false) List<String> condition,
            @RequestParam(value = "compatibleModel", required = false) String compatibleModel,
            @RequestParam(value = "minPrice", required = false) Integer minPrice,
            @RequestParam(value = "maxPrice", required = false) Integer maxPrice,
            @RequestParam(value = "inStock", defaultValue = "false") boolean inStock,
            @RequestParam(value = "deals", defaultValue = "false") boolean deals,
            @RequestParam(value = "sort", defaultValue = "featured") String sort,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "24") int size) {
        return ResponseEntity.ok(catalogueService.browse(new com.nawiri.rentpesa.engine.serviceimpl.CatalogueService.Query(
                q, category, subcategory, classification, brand, storage, color, memory, condition, compatibleModel,
                minPrice, maxPrice, inStock, deals, sort, page, size)));
    }

    @GetMapping("/category")
    public ResponseEntity<List<Product>> category(@RequestParam("category") String category){
        return ResponseEntity.ok(productService.findByCategory(category));
    }


    @GetMapping("/findAllProductsBySubcategory")
    public ResponseEntity<List<Product>> findAllProductsBySubcategory(@RequestParam("name") String name) {
        log.info("findAllProductsBySubcategory {}", name);
        return ResponseEntity.ok(productService.findAllProductsBySubcategory(name));
    }

    @GetMapping("/findAllByClassification")
    public ResponseEntity<List<Product>> findAllByClassification(@RequestParam("id") int id) {
        log.info("findAllByClassification");
        return ResponseEntity.ok(productService.findAllByClassification(id));
    }


    @GetMapping("/findAllByCategoryExcludingId")
    public ResponseEntity<List<Product>> findAllByCategoryExcludingId( @RequestParam("id") int id,
                                                                       @RequestParam("category") String category) {
        log.info("findAllByCategoryExcludingId {} {}", id, category);

        return ResponseEntity.ok(productService.findAllByCategoryExcludingId(id, category));
    }

    @GetMapping("/findAllBySubCategoryExcludingId")
    public ResponseEntity<List<Product>> findAllBySubCategoryExcludingId( @RequestParam("id") int id,
                                                                       @RequestParam("subcategory") String subcategory) {
        log.info("findAllBySubCategoryExcludingId {} {}", id, subcategory);

        return ResponseEntity.ok(productService.findAllBySubCategoryExcludingId(id, subcategory));
    }

    @GetMapping("/findAllById")
    public ResponseEntity<List<Product>> findAllById(@RequestParam("id") int id){
        log.info("findAllProduct");
        return ResponseEntity.ok(productService.findAllById(id));
    }

    @GetMapping("/search")
    public ResponseEntity<List<Product>> search(@RequestParam("name") String name){
        log.info("search {} ", name);
        return ResponseEntity.ok(productService.search(name));
    }

    @GetMapping("/search2")
    public ResponseEntity<List<String>> search2(@RequestParam("name") String name){
        log.info("search {} ", name);
        return ResponseEntity.ok(productService.search2(name));
    }

    @GetMapping("/findAllPagination")
    public ResponseEntity<PropertyPaginationDTO> findAllPagination(@RequestParam("page") int page,
                                                                   @RequestParam("size") int size){
        log.info("findAllPageable {} {}", page, size);
        return ResponseEntity.ok(productService.findAllPagination(page, size));
    }

    @DeleteMapping("/delete")
    public ResponseEntity<Product> delete(@RequestParam("id") int id){
        log.info("deleteProperty {}", id);
        return ResponseEntity.ok(productService.delete(id));
    }

    @GetMapping("/findById")
    public ResponseEntity<Product> findById(@RequestParam("id") int id){
        log.info("findById {} ",  id);
        Product product = productService.findById(id);
        if (product == null) {
            // This used to answer 200 with an empty body for a product that is
            // not there. The storefront reads the reply straight into the page,
            // so a link to a product that has since been removed - an old share,
            // a search result, a typed id - crashed on a null instead of taking
            // the "could not be loaded" path that is already written. A missing
            // thing is a 404.
            throw new EntityNotFoundException("That product is no longer available");
        }
        return ResponseEntity.ok(product);
    }

    @GetMapping("/findByName")
    public ResponseEntity<Product> findByName(@RequestParam("name") String name){
        log.info("findByName {} ",  name);
        Product product = productService.findByName(name);
        if (product == null) {
            // Same reasoning as findById above: a 200 with a null body here
            // used to crash whatever read it expecting a product.
            throw new EntityNotFoundException("That product is no longer available");
        }
        return ResponseEntity.ok(product);
    }

    @GetMapping({"/findAllByType/{type}"})
    public ResponseEntity<List<Product>> findAllByType(@PathVariable("type") String type) {
        log.info("findAllByType {}", type);
        return ResponseEntity.ok(productService.findAllByType(type));
    }

    @GetMapping({"/findAllByLocation/{lat}/{lng}"})
    public List<Product> search(@PathVariable("lat") double lat,
                                @PathVariable("lng") double lng) {
        log.info("findAllByLocation {} {}", lat, lng);
        return this.productService.findAllByLocation(lat, lng);
    }

    @GetMapping({"/findAllByLocationAndType/{type}/{lat}/{lng}"})
    public List<Product> searchWithType(@PathVariable("type") String type,
                                        @PathVariable("lat") double lat,
                                        @PathVariable("lng") double lng) {
        log.info("findAllByLocationAndType {} {} {}", lat, lng, type);
        return this.productService.findAllByLocationAndType(lat, lng, type);
    }
}
