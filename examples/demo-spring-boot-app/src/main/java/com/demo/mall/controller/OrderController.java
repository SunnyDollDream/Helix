package com.demo.mall.controller;

import com.demo.mall.model.Order;
import com.demo.mall.service.OrderService;

import java.math.BigDecimal;

public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    public Order createOrder(Long userId, BigDecimal totalAmount, String couponCode) {
        return orderService.createOrder(userId, totalAmount, couponCode);
    }

    public String getOrder(Long orderId) {
        return orderService.getOrderDetail(orderId);
    }
}
