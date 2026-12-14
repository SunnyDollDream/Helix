package com.demo.mall.service.impl;

import com.demo.mall.exception.BusinessException;
import com.demo.mall.model.Coupon;
import com.demo.mall.service.CouponService;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class CouponServiceImpl implements CouponService {

    private final Map<String, Coupon> couponStore = new ConcurrentHashMap<>();

    @Override
    public void saveCoupon(Coupon coupon) {
        couponStore.put(coupon.getCode(), coupon);
    }

    @Override
    public BigDecimal redeemCoupon(String couponCode) {
        Coupon coupon = couponStore.get(couponCode);
        if (coupon == null) {
            throw new BusinessException(400, "优惠券不存在: " + couponCode);
        }
        // BUG (Issue #1): 未校验优惠券状态是否为 UNUSED 及是否已过期
        coupon.setStatus("USED");
        return coupon.getDiscountAmount();
    }
}
