package com.demo.mall.repository;

import com.demo.mall.model.Order;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class OrderRepository {

    private final Map<Long, Order> store = new ConcurrentHashMap<>();
    private final AtomicLong seq = new AtomicLong(1000);

    public Order save(Order order) {
        long id = order.getId() != null ? order.getId() : seq.incrementAndGet();
        Order saved = new Order(id, order.getUserId(), order.getTotalAmount(), order.getPayAmount(), order.getCouponCode());
        store.put(id, saved);
        return saved;
    }

    public Order findById(Long id) {
        return store.get(id);
    }
}
