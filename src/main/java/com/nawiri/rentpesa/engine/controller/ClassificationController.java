package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.entity.Classification;
import com.nawiri.rentpesa.engine.service.ClassificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/classification")
public class ClassificationController {
    private final ClassificationService classificationService;

    @GetMapping("/findAll")
    public ResponseEntity<List<Classification>> findAll() {
        log.info("findAll");
        return ResponseEntity.ok(classificationService.findAll());
    }

    @GetMapping("/findAllByStatus")
    public ResponseEntity<List<Classification>> findAllByStatus(){
        log.info("findAllByStatus");
        return ResponseEntity.ok(classificationService.findAllByStatus());
    }
}

