package com.demo.mall.service.impl;

import com.demo.mall.exception.BusinessException;
import com.demo.mall.model.User;
import com.demo.mall.service.UserService;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class UserServiceImpl implements UserService {

    private final Map<String, User> phoneIndex = new ConcurrentHashMap<>();
    private final AtomicLong seq = new AtomicLong(1);

    @Override
    public User register(String username, String phone) {
        if (username == null || username.isBlank()) {
            throw new BusinessException(400, "用户名不能为空");
        }
        // BUG (Issue #2): 仅判 null，未拦截空字符串、纯空格及非法手机号格式
        if (phone == null) {
            throw new BusinessException(400, "手机号不能为空");
        }
        if (phoneIndex.containsKey(phone)) {
            throw new BusinessException(400, "手机号已注册");
        }
        User user = new User(seq.incrementAndGet(), username.trim(), phone);
        phoneIndex.put(phone, user);
        return user;
    }
}
