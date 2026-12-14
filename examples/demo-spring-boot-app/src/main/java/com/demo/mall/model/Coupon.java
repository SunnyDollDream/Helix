package com.demo.mall.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class Coupon {
    private String code;
    private BigDecimal discountAmount;
    private String status; // UNUSED / USED
    private LocalDateTime expireAt;

    public Coupon(String code, BigDecimal discountAmount, String status, LocalDateTime expireAt) {
        this.code = code;
        this.discountAmount = discountAmount;
        this.status = status;
        this.expireAt = expireAt;
    }

    public String getCode() {
        return code;
    }

    public BigDecimal getDiscountAmount() {
        return discountAmount;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public LocalDateTime getExpireAt() {
        return expireAt;
    }
}
