package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.Classification;

import java.util.List;

public interface ClassificationService {
    List<Classification> findAll();
    List<Classification> findAllByStatus();
}

