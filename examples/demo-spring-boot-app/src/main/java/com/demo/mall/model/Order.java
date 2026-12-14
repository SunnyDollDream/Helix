package com.demo.mall.model;

import java.math.BigDecimal;

public class Order {
    private Long id;
    private Long userId;
    private BigDecimal totalAmount;
    private BigDecimal payAmount;
    private String couponCode;

    public Order(Long id, Long userId, BigDecimal totalAmount, BigDecimal payAmount, String couponCode) {
        this.id = id;
        this.userId = userId;
        this.totalAmount = totalAmount;
        this.payAmount = payAmount;
        this.couponCode = couponCode;
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public BigDecimal getPayAmount() {
        return payAmount;
    }

    public String getCouponCode() {
        return couponCode;
    }
}
