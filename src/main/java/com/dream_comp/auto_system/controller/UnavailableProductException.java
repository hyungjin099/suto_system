package com.dream_comp.auto_system.controller;

import lombok.Getter;

import java.util.List;

/** 주문에 지금은 주문할 수 없는 제품(미사용 처리됐거나 거래처 별칭이 없어진 제품)이 들어 있을 때 */
@Getter
public class UnavailableProductException extends RuntimeException {
    private final List<String> products;   // 고객에게 보이는 제품명(별칭)

    public UnavailableProductException(List<String> products) {
        super("현재 주문할 수 없는 제품이 있어 접수되지 않았습니다: " + String.join(", ", products)
                + ". 해당 제품을 빼거나 다른 제품으로 바꾼 뒤 다시 접수해 주세요.");
        this.products = products;
    }
}
