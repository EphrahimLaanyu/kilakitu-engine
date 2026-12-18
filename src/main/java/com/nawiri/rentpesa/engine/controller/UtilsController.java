package com.nawiri.rentpesa.engine.controller;

import com.nawiri.rentpesa.engine.dto.LandingPageCumulative;
import com.nawiri.rentpesa.engine.entity.LandingPage;
import com.nawiri.rentpesa.engine.service.LandingPageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/kilakitu/v1/utils")
public class UtilsController {
    private final LandingPageService landingPageService;


    @GetMapping("/findAllLandingPageContent")
    public ResponseEntity<List<LandingPage>> findAll(){
        log.info("findAllLandingPageContent");
        return ResponseEntity.ok(landingPageService.findAll());
    }

    @GetMapping("/findAllLandingPageContentCumulative")
    public ResponseEntity<LandingPageCumulative> findAllLandingPageContentCumulative(){
        log.info("findAllLandingPageContent {}", landingPageService.findAllLandingPageContentCumulative());
        return ResponseEntity.ok(landingPageService.findAllLandingPageContentCumulative());
    }

    @GetMapping("/findAllLandingPageContentByStatus")
    public ResponseEntity<List<LandingPage>> findAllLandingPageContentByStatus(@RequestParam("status") int status){
        log.info("findAllLandingPageContentByStatus");
        return ResponseEntity.ok(landingPageService.findAllLandingPageContentByStatus(status));
    }
}
