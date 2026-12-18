package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.entity.ProductCategory;
import com.nawiri.rentpesa.engine.entity.ProductSubCategory;
import com.nawiri.rentpesa.engine.exception.BadRequestException;
import com.nawiri.rentpesa.engine.exception.EntityExistsException;
import com.nawiri.rentpesa.engine.repository.ProductCategoryRepository;
import com.nawiri.rentpesa.engine.repository.ProductSubCategoryRepository;
import com.nawiri.rentpesa.engine.service.ProductCategoryService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.action.internal.EntityActionVetoException;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProductCategoryServiceImpl implements ProductCategoryService {
    private final ProductCategoryRepository productCategoryRepository;
    private final ProductSubCategoryRepository productSubCategoryRepository;

    @Override
    public List<ProductCategory> findAll() {

        List<ProductCategory> productCategories = productCategoryRepository.findAllByOrderByStatusAsc();
        log.info("pdtc => {}", productCategories);
        return productCategories;

//        return productCategoryRepository.findAllByStatus(1);
    }

    @Override
    public List<ProductSubCategory> findAllSubcategories() {
        return productSubCategoryRepository.findAllByStatusNotOrderByPriorityAsc(0);
    }


    @Override
    @Transactional
    public ProductCategory create(String category, String subcategory) {
        category = category == null ? "" : category.trim();
        if (category.isEmpty()) {
            throw new BadRequestException("Enter a category name");
        }
        ProductCategory productCategory = productCategoryRepository.findByNameIgnoreCase(category);
        if (productCategory != null) throw new EntityExistsException("The category " +category+ " already exists");
        ProductCategory productCategory1 = ProductCategory.builder()
                .name(category)
                .status(1)
                .build();
        ProductCategory p = productCategoryRepository.save(productCategory1);

        // Blank entries ("Laptops,,Phones" or a trailing comma) used to crash
        // the request halfway, leaving a category with no subcategories.
        Set<String> set = parseSubcategories(subcategory);
        Set<ProductSubCategory> productSubCategories = new HashSet<>();
        for (String s : set){
            ProductSubCategory productSubCategory = ProductSubCategory
                    .builder()
                    .name(s.substring(0,1).toUpperCase().trim()+s.substring(1).trim())
                    .productcategoryfk(p.getId())
                    .icon("fa fa-television left")
                    .status(1)
                    .build();
            productSubCategories.add(productSubCategory);
            productSubCategoryRepository.save(productSubCategory);
        }
        log.info("pr:: {}", productSubCategories);
        p.setProductSubCategories(productSubCategories);
        return p;
    }
    @Override
    @Transactional
    public ProductCategory edit(int id, String subcategories) {
        log.info("edit {} {}", id, subcategories);
        Optional<ProductCategory> p = productCategoryRepository.findById(id);

        if (p.isEmpty()) throw new EntityNotFoundException("The category does not exists");
        log.info("opt {} {}", id, p.get());

        Set<String> list = parseSubcategories(subcategories);
        log.info("list => {}", list);
        //List<ProductSubCategory> l = list.stream().filter(x -> )

        List<ProductSubCategory> inactivateSubcategoryNotInNewList = p.get().getProductSubCategories().stream()
                .filter(x -> !list.contains(x.getName().toLowerCase()))
                .peek(x -> x.setStatus(0)).toList();
        log.info("inactivateSubcategoryNotInNewList => {}", inactivateSubcategoryNotInNewList);

//        if (!inactivateSubcategoryNotInNewList.isEmpty()){
//            p.get().setProductSubCategories(inactivateSubcategoryNotInNewList);
//            productSubCategoryRepository.saveAll(inactivateSubcategoryNotInNewList);
//        }

        List<ProductSubCategory> activateSubcategoryPreviouslyInactivatedInNewList = p.get().getProductSubCategories().stream()
                .filter(x -> list.contains(x.getName().toLowerCase()) && x.getStatus() == 0)
                .peek(x -> x.setStatus(1)).toList();
        log.info("activateSubcategoryPreviouslyInactivatedInNewList => {}", activateSubcategoryPreviouslyInactivatedInNewList);


        List<String> strList = p.get().getProductSubCategories().stream().map(x -> x.getName().toLowerCase().trim()).toList();
        log.info("strList => {}", strList);
        Set<ProductSubCategory> additions = new HashSet<>();
        for (String s: list){
            if (!strList.contains(s)){
                ProductSubCategory p2 = ProductSubCategory
                        .builder()
                        .name(s.substring(0,1).toUpperCase()+s.substring(1))
                        .productcategoryfk(p.get().getId())
                        .status(1)
                        .icon("fa fa-television left")
                        .build();
                additions.add(p2);
                log.info("p2 => {}", p2);
                productSubCategoryRepository.save(p2);
            }
        }
        //log.info("additions => {}", additions);

//        List<ProductSubCategory> newList = Stream.of(activateSubcategoryPreviouslyInactivatedInNewList,
//                        inactivateSubcategoryNotInNewList, additions)
//                .flatMap(Collection::stream)
//                .toList();
//        log.info("additions => {}", newList);
//
//        List<List<ProductSubCategory>> l = new ArrayList<>();
//        List<ProductSubCategory> newList = Stream.concat(activateSubcategoryPreviouslyInactivatedInNewList.stream(),
//                        inactivateSubcategoryNotInNewList.stream(), additions.stream())
//                .toList();
//        log.info("newList => {}", newList);
//        List<ProductSubCategory> additions = newList.stream().
//                filter(x -> !list.contains(x.getName().toLowerCase()))
//                        .toList();

        //log.info("additions => {}", additions);
//        inactivateSubcategoryNotInNewList.addAll(activateSubcategoryPreviouslyInactivatedInNewList);
//

        // Answer with the whole category (existing + new). Returning only the
        // additions made the admin screen show the other subcategories as gone.
        Set<ProductSubCategory> all = new HashSet<>(p.get().getProductSubCategories());
        all.addAll(additions);
        p.get().setProductSubCategories(all);
        return p.get();

//return null;

    }

    @Override
    public ProductCategory findByName(String name) {
        log.info("name {}", name);
        ProductCategory productCategory = productCategoryRepository.findByName(name);
        if (productCategory == null) throw new EntityNotFoundException("The category does not exist");
        return productCategory;
    }

    /** Comma-separated names, trimmed, lower-cased, blanks dropped. At least one required. */
    private Set<String> parseSubcategories(String raw) {
        Set<String> names = Arrays.stream(raw == null ? new String[0] : raw.split(","))
                .map(x -> x.trim().toLowerCase())
                .filter(x -> !x.isEmpty())
                .collect(Collectors.toCollection(java.util.LinkedHashSet::new));
        if (names.isEmpty()) {
            throw new BadRequestException("Enter at least one subcategory");
        }
        return names;
    }

    @Override
    public ProductCategory delete(int id, int status) {
        Optional<ProductCategory> productCategory = productCategoryRepository.findById(id);
        if (productCategory.isEmpty()) throw new EntityNotFoundException("The category does not exist");
        productCategory.get().setStatus(status);
        return productCategoryRepository.save(productCategory.get());
    }
}
