package com.dream_comp.auto_system.controller;

/** 21:00~22:00(다음날 시트 준비 시간)에 새 주문을 넣으려 할 때. 고객·관리자 공통 */
public class OrderTimeBlockedException extends RuntimeException {
    public OrderTimeBlockedException(String message) {
        super(message);
    }
}
