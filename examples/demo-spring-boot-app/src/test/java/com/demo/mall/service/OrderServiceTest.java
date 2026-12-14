package com.demo.mall.service;

import com.demo.mall.model.Coupon;
import com.demo.mall.model.Order;
import com.demo.mall.repository.OrderRepository;
import com.demo.mall.service.impl.CouponServiceImpl;
import com.demo.mall.service.impl.OrderServiceImpl;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class OrderServiceTest {

    @Test
    void createOrderWithNormalCouponSucceeds() {
        OrderRepository repo = new OrderRepository();
        CouponService couponService = new CouponServiceImpl();
        couponService.saveCoupon(new Coupon("SAVE20", new BigDecimal("20.00"), "UNUSED", LocalDateTime.now().plusDays(7)));
        OrderService orderService = new OrderServiceImpl(repo, couponService);

        Order order = orderService.createOrder(1L, new BigDecimal("100.00"), "SAVE20");
        assertNotNull(order.getId());
        assertEquals(0, new BigDecimal("80.00").compareTo(order.getPayAmount()));
    }
}
