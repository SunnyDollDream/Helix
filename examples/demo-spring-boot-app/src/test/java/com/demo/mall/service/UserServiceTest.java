package com.demo.mall.service;

import com.demo.mall.model.User;
import com.demo.mall.service.impl.UserServiceImpl;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class UserServiceTest {

    @Test
    void registerValidUserSucceeds() {
        UserService userService = new UserServiceImpl();
        User user = userService.register("bob", "13800138000");
        assertNotNull(user.getId());
        assertEquals("bob", user.getUsername());
    }
}
