package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.dto.LandingPageCumulative;
import com.nawiri.rentpesa.engine.entity.LandingPage;

import java.util.List;

public interface LandingPageService {
    List<LandingPage> findAll();
    LandingPageCumulative findAllLandingPageContentCumulative();
    List<LandingPage> findAllLandingPageContentByStatus(int status);
}
