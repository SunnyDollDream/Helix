package com.demo.mall.service;

import com.demo.mall.model.Coupon;

import java.math.BigDecimal;

public interface CouponService {

    void saveCoupon(Coupon coupon);

    BigDecimal redeemCoupon(String couponCode);
}
