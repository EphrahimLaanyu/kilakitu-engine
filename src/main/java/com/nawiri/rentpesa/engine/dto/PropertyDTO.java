package com.nawiri.rentpesa.engine.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class PropertyDTO {
    private int id;
    private String name;
    private String title;
    private String type;
    private String location;
    private int guests;
    private int bathrooms;
    private int beds;
    private String description;
    private String cancellationpolicy;
    private double latitude;
    private double longitude;
    private String amenities;
    private String extras;
    private int cost;
    private int status;
    private Object images;

    public PropertyDTO(int id, String name, String title, String type, String location, int guests, int bathrooms, int beds,
                       String description, String cancellationpolicy, double latitude, double longitude, int cost, int status, Object images) {
        this.id = id;
        this.name = name;
        this.title = title;
        this.type = type;
        this.location = location;
        this.guests = guests;
        this.bathrooms = bathrooms;
        this.beds = beds;
        this.description = description;
        this.cancellationpolicy = cancellationpolicy;
        this.latitude = latitude;
        this.longitude = longitude;
        this.cost = cost;
        this.status = status;
        this.images = images;
    }
}
