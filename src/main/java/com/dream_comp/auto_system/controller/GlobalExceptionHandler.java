package com.dream_comp.auto_system.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    /** Bean Validation 실패 → 400 + 필드별 메시지 맵 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new HashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(fe ->
                fieldErrors.put(fe.getField(), fe.getDefaultMessage())
        );
        Map<String, Object> body = new HashMap<>();
        body.put("message", "입력값이 올바르지 않습니다");
        body.put("errors", fieldErrors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    /** 21:00~22:00 새 주문 불가 → 403 (화면이 경고 모달을 띄운다) */
    @ExceptionHandler(OrderTimeBlockedException.class)
    public ResponseEntity<Map<String, Object>> handleOrderTimeBlocked(OrderTimeBlockedException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", "ORDER_TIME_BLOCKED");
        body.put("reason", "NIGHT");
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
    }

    /** 같은 내용의 주문이 방금 접수됨 → 409 + 기존 주문 정보 (화면이 '그래도 접수'를 물어본다) */
    @ExceptionHandler(DuplicateOrderException.class)
    public ResponseEntity<Map<String, Object>> handleDuplicateOrder(DuplicateOrderException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", "DUPLICATE_ORDER");
        body.put("message", ex.getMessage());
        body.put("orderId", ex.getExistingOrderId());
        body.put("orderDate", ex.getExistingOrderDate());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** 주문할 수 없는 제품 포함 → 409 + 제품명 목록 (화면이 해당 품목을 '주문 불가'로 표시한다) */
    @ExceptionHandler(UnavailableProductException.class)
    public ResponseEntity<Map<String, Object>> handleUnavailableProduct(UnavailableProductException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", "PRODUCT_UNAVAILABLE");
        body.put("message", ex.getMessage());
        body.put("products", ex.getProducts());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** 팝업 기간·대상 충돌 → 409 + 충돌한 팝업 목록 (화면이 교체 여부를 묻는다) */
    @ExceptionHandler(PopupConflictException.class)
    public ResponseEntity<Map<String, Object>> handlePopupConflict(PopupConflictException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("code", "POPUP_CONFLICT");
        body.put("message", ex.getMessage());
        body.put("conflicts", ex.getConflicts());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** 비즈니스 검증 실패 (예: 거래처코드 중복) → 400 + 단일 메시지 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }
}
