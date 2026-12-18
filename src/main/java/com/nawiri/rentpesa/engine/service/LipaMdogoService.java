package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.entity.LipaMdogo;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface LipaMdogoService {
    List<LipaMdogo> findAll();
    LipaMdogo findByPhone(String phone);
    LipaMdogo approveReject(int id, int status);

    Page<LipaMdogo> findAll(Pageable pageable);
    Page<LipaMdogo> findItem(String search, Pageable pageable);
    LipaMdogo save(String name, String phone, String placeofwork, String residence, String refereephone, String institution, MultipartFile file);
}
