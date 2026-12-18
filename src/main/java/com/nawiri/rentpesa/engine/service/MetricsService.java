package com.nawiri.rentpesa.engine.service;


import com.nawiri.rentpesa.engine.dto.CumulativeMetrics;

public interface MetricsService {
    CumulativeMetrics adminMetrics();
    CumulativeMetrics userMetrics(int id);
}
