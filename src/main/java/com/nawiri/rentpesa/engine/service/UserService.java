package com.nawiri.rentpesa.engine.service;

import com.nawiri.rentpesa.engine.dto.RegisterRequest;
import com.nawiri.rentpesa.engine.dto.UpdateProfileRequest;
import com.nawiri.rentpesa.engine.entity.User;

import java.util.List;

public interface UserService {
    User create(RegisterRequest registerRequest);
    List<User> findAll();
    List<User> findAllUsers();
    List<User> findAllCustomers();
    User edit(int id, String firstname, String lastname, String email, String phone);
    User delete(int id);
    User getProfile(int userId);
    User updateProfile(int userId, UpdateProfileRequest request);
}
