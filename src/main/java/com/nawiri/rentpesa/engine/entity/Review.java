package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * What a customer said about something they actually bought.
 *
 * Only someone with a delivered order for the product can write one, which is
 * why no rating on this site can be manufactured. The star ratings that used to
 * show on product cards were a number an admin typed in; these are not.
 */
@Data
@Builder
@Entity
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_review")
public class Review implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    private int productfk;

    private int userfk;

    /** The delivered order that entitles this person to review. */
    private int orderfk;

    /** One to five. Anything outside that is rejected before it reaches here. */
    private int rating;

    @Column(length = 120)
    private String title;

    @Column(length = 2000)
    private String body;

    /** Shown beside the review. First name and last initial, never the full name. */
    @Column(length = 80)
    private String reviewername;

    /** 1 published, 0 hidden by an admin. Reviews are never deleted, only hidden. */
    private int status;

    @JsonFormat(pattern = "dd MMMM yyyy")
    private Timestamp createdat;
}
