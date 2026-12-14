package com.demo.mall.service.impl;

import com.demo.mall.exception.BusinessException;
import com.demo.mall.model.Order;
import com.demo.mall.repository.OrderRepository;
import com.demo.mall.service.CouponService;
import com.demo.mall.service.OrderService;

import java.math.BigDecimal;

public class OrderServiceImpl implements OrderService {

    private final OrderRepository orderRepository;
    private final CouponService couponService;

    public OrderServiceImpl(OrderRepository orderRepository, CouponService couponService) {
        this.orderRepository = orderRepository;
        this.couponService = couponService;
    }

    @Override
    public Order createOrder(Long userId, BigDecimal totalAmount, String couponCode) {
        if (totalAmount == null || totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessException(400, "订单金额必须大于 0");
        }
        BigDecimal discount = BigDecimal.ZERO;
        if (couponCode != null && !couponCode.isBlank()) {
            discount = couponService.redeemCoupon(couponCode);
        }
        // BUG (Issue #1): 优惠券面额大于订单总价时实付金额会变成负数
        BigDecimal payAmount = totalAmount.subtract(discount);
        Order order = new Order(null, userId, totalAmount, payAmount, couponCode);
        return orderRepository.save(order);
    }

    @Override
    public String getOrderDetail(Long orderId) {
        Order order = orderRepository.findById(orderId);
        // BUG (Issue #3): 订单不存在时未判空，直接调用 getId() 触发 NullPointerException
        return "Order#" + order.getId() + " pay=" + order.getPayAmount();
    }
}
