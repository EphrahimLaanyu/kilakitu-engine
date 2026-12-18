package com.nawiri.rentpesa.engine.entity;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.*;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.*;
import org.hibernate.type.SqlTypes;

import java.io.Serializable;
import java.sql.Timestamp;
import java.util.List;

import static jakarta.persistence.FetchType.EAGER;
import static jakarta.persistence.FetchType.LAZY;

@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_product")
public class Product implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;
    private String name;
    private String category;
    private String subcategory;
    private String color;
    private String brand;
    private String storage;
    private String memory;
    private String dimensions;
    private String warranty;
    private String processor;
    private String screenSize;
    private String sellerNotes;
    private String deliveryEstimate;
    private String returnPolicy;
    private String description;
    private String about;
    private String location;
    private String condition;
    /**
     * Free-text, comma-separated list of devices/models this product (or part)
     * fits - e.g. "iPhone 11, iPhone 11 Pro, iPhone 11 Pro Max". Normalized
     * (lowercased, trimmed, split on commas) by {@code CatalogueService} for
     * search and faceting. Null/blank for products where fitment doesn't apply.
     */
    private String compatibleModel;
    private String coverimage;
    private int weight;
    private int cost;
    private int discount;
    private int rating;

    /**
     * Average of published customer reviews, or null when nobody has reviewed
     * yet — so the page can stay silent rather than show an empty five stars.
     * Kept here so a listing of thirty products is one query, not thirty.
     */
    private Double ratingaverage;

    private Integer ratingcount;
    /**
     * Stock on hand. Never written by saving a Product: only by the single-statement
     * updates in ProductRepository (reserveStock, restoreStock, adjustStock).
     *
     * A whole-row save writes back whatever quantity the copy held when it was
     * loaded. An admin edit, a status change, an image swap - and every Order
     * saved, which cascades to its products - could each put back units that
     * customers had bought since, so the shop sold stock it no longer had.
     * Inserts still set it: a new product starts with the stock it was created with.
     */
    @Column(name = "quantity", updatable = false)
    private int quantity;
    private double latitude;
    private double longitude;
    private int status;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extras", columnDefinition = "jsonb")
    private String extras;

    /**
     * Who is selling this. Null means KilaKitu's own stock, which is every
     * product today. It exists now so that adding outside sellers later is a
     * feature rather than a migration of the whole catalogue.
     */
    private Integer sellerfk;

    /**
     * What an approved retailer pays per unit on credit (V13). Null means the
     * product is not sold to retailers.
     *
     * Never serialised: every public product endpoint returns this entity, and
     * the wholesale price is the shop's margin. Retailers read it through
     * RetailerServiceImpl's own DTOs. Not insertable or updatable either: an
     * admin product edit, a status change or an order's cascade all save the
     * whole Product row from a copy loaded earlier, and would otherwise put back
     * whatever wholesale price that copy happened to hold. It is written only by
     * RetailerProductRepository#setWholesaleCost.
     */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "wholesalecost", insertable = false, updatable = false)
    private Integer wholesalecost;
    @JsonFormat(pattern = "dd MMMM yyyy")
    private Timestamp datecreated;
    @OneToMany(cascade = CascadeType.ALL, fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "productfk", referencedColumnName = "id", insertable = false, updatable = false)
    private List<ProductImages> productImages;
    @JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
    /*
     * A classification is a shared lookup - many products belong to "Tech" -
     * so this is a many-to-one. Mapped as @OneToOne it made Hibernate put a
     * unique constraint on classificationfk, which let exactly one product
     * hold any given classification.
     *
     * CascadeType.ALL was worse: saving a product cascaded a persist to a
     * Classification that had been read in another transaction and was
     * therefore detached, so every save through the admin failed with
     * "detached entity passed to persist". A lookup row is never owned by the
     * product that points at it and must not be cascaded from one.
     *
     * Fetched eagerly because open-in-view is off: a lazy proxy here is still
     * uninitialised when Jackson reaches it, and the response dies half-written.
     * Classification is a handful of rows, so the join costs nothing.
     */
    @ManyToOne(fetch = EAGER)
    @OnDelete(action = OnDeleteAction.CASCADE)
    @JoinColumn(name = "classificationfk", referencedColumnName = "id")
    private Classification classification;

    /**
     * The product's live (or next) timed deal, for the storefront: price, end
     * time and units left. Not a column - read from DealBook's in-memory
     * snapshot each time the product is written out, so a product served from
     * the catalogue cache still shows the deal as it is this second. Absent
     * from the JSON when there is no deal. Checkout never reads this; it
     * prices from the database (DealService).
     */
    @jakarta.persistence.Transient
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public com.nawiri.rentpesa.engine.dto.shop.ShopDtos.DealView getDeal() {
        return com.nawiri.rentpesa.engine.serviceimpl.DealBook.viewFor(id);
    }
}
