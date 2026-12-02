package com.dream_comp.auto_system.controller;

import lombok.Getter;

import java.time.LocalDateTime;

/** 같은 거래처가 같은 내용의 주문을 방금 접수했거나 지금 처리 중일 때 (사용자가 확인 후 다시 보낼 수 있다) */
@Getter
public class DuplicateOrderException extends RuntimeException {
    private final String existingOrderId;          // 처리 중인 경우 null
    private final LocalDateTime existingOrderDate;

    public DuplicateOrderException(String message, String existingOrderId, LocalDateTime existingOrderDate) {
        super(message);
        this.existingOrderId = existingOrderId;
        this.existingOrderDate = existingOrderDate;
    }
}
