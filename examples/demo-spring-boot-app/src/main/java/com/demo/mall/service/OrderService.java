package com.demo.mall.service;

import com.demo.mall.model.Order;

import java.math.BigDecimal;

public interface OrderService {

    Order createOrder(Long userId, BigDecimal totalAmount, String couponCode);

    String getOrderDetail(Long orderId);
}
