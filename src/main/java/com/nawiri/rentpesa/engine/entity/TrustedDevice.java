package com.nawiri.rentpesa.engine.entity;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.sql.Timestamp;

/**
 * A browser or handset the customer has already proved they control.
 *
 * Sign-in asks for an SMS code the first time it sees a device, then records it
 * here so the same person is not challenged on every visit. Only the hash of
 * the token is stored: a leak of this table must not hand anyone a working
 * device credential.
 */
@Data
@Entity
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "tbl_trusted_device")
public class TrustedDevice implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private int id;

    private int userfk;

    /** SHA-256 of the token held by the client. The raw value is never stored. */
    @JsonIgnore
    @Column(unique = true, length = 128)
    private String tokenhash;

    /** Something the customer will recognise, like "Chrome on Android". */
    private String label;

    /** Where the device was when it was trusted, for the account activity list. */
    private String lastip;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp createdat;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp lastusedat;

    @JsonFormat(pattern = "dd MMMM yyyy HH:mm")
    private Timestamp expiresat;
}
