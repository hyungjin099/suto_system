package com.dream_comp.auto_system.service;

import com.dream_comp.auto_system.controller.GlobalExceptionHandler;
import com.dream_comp.auto_system.controller.UnavailableProductException;
import com.dream_comp.auto_system.dto.ClientFabricDto;
import com.dream_comp.auto_system.dto.OrderItemDto;
import com.dream_comp.auto_system.dto.OrderRequestDto;
import com.dream_comp.auto_system.dto.OrderResponseDto;
import com.dream_comp.auto_system.mapper.ClientFabricMapper;
import com.dream_comp.auto_system.mapper.OrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 예전에 열어 둔 주문 화면에서 미사용 제품·삭제된 별칭으로 주문하는 것을 막는다 */
class OrderServiceUnavailableProductTest {

    private static final String CLI = "C1";

    private final OrderMapper orderMapper = mock(OrderMapper.class);
    private final ClientFabricMapper fabricMapper = mock(ClientFabricMapper.class);
    private final SheetsWebhookService sheets = mock(SheetsWebhookService.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final OrderService service =
            new OrderService(orderMapper, fabricMapper, sheets, mock(OrderAuditService.class), tx);

    private MockedStatic<SheetCalendar> calendar;

    @BeforeEach
    void setUp() {
        calendar = mockStatic(SheetCalendar.class);   // 실행 시각(21~22시 등)과 무관하게: 접수 중단·보류 시간이 아님
        when(tx.execute(any())).thenAnswer(inv ->
                ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        when(sheets.push(any(), any(), any())).thenReturn(new SheetsWebhookService.PushResult(true, "2026-12-28"));
        // 지금 고객 화면에 보이는 제품은 이것 하나뿐
        when(fabricMapper.findByCliCode(CLI)).thenReturn(List.of(fabric("JVE/RP37/HQC", "80PP/일반 /GB")));
    }

    @AfterEach
    void tearDown() {
        calendar.close();
    }

    @Test
    @DisplayName("주문할 수 없는 제품이 섞여 있으면 주문 전체를 저장·전송하지 않고 제품명을 알린다")
    void rejectsWholeOrder() {
        OrderRequestDto dto = order(
                item("JVE/RP37/HQC", "80PP/일반 /GB"),
                item("HHN/RP37/HQC", "80PP유광/일반/GB"),
                item("HHN/RP37/HQC", "80PP유광/일반/GB"));

        var ex = assertThrows(UnavailableProductException.class, () -> service.submitOrder(dto));

        assertEquals(List.of("80PP유광/일반/GB"), ex.getProducts());
        verify(orderMapper, never()).insertOrder(any());
        verify(sheets, never()).push(any(), any(), any());
    }

    @Test
    @DisplayName("제품코드가 같아도 그 별칭이 없어졌으면 거절한다")
    void rejectsRemovedAliasOfSameProduct() {
        OrderRequestDto dto = order(item("JVE/RP37/HQC", "80PP/디지털/GB"));

        assertThrows(UnavailableProductException.class, () -> service.submitOrder(dto));
    }

    @Test
    @DisplayName("'그래도 접수'(force)로도 우회할 수 없다")
    void forceDoesNotBypass() {
        OrderRequestDto dto = order(item("HHN/RP37/HQC", "80PP유광/일반/GB"));
        dto.setForce(true);

        assertThrows(UnavailableProductException.class, () -> service.submitOrder(dto));
    }

    @Test
    @DisplayName("주문할 수 있는 제품만 있으면 그대로 접수한다")
    void acceptsAvailable() {
        OrderResponseDto res = service.submitOrder(order(item("JVE/RP37/HQC", "80PP/일반 /GB")));

        assertEquals("OK", res.getStatus());
        verify(orderMapper).insertOrder(any());
    }

    @Test
    @DisplayName("화면이 구분할 수 있도록 409 + PRODUCT_UNAVAILABLE + 제품명 목록으로 응답한다")
    void httpResponse() {
        var res = new GlobalExceptionHandler()
                .handleUnavailableProduct(new UnavailableProductException(List.of("A", "B")));

        assertEquals(HttpStatus.CONFLICT, res.getStatusCode());
        assertEquals("PRODUCT_UNAVAILABLE", res.getBody().get("code"));
        assertEquals(List.of("A", "B"), res.getBody().get("products"));
    }

    private static ClientFabricDto fabric(String code, String alias) {
        ClientFabricDto f = new ClientFabricDto();
        f.setProdCode(code);
        f.setAliasName(alias);
        return f;
    }

    private static OrderItemDto item(String code, String label) {
        OrderItemDto i = new OrderItemDto();
        i.setProduct(code);
        i.setProductLabel(label);
        i.setWidth(1530);
        i.setLength(1000);
        i.setRolls(1);
        return i;
    }

    private static OrderRequestDto order(OrderItemDto... items) {
        OrderRequestDto dto = new OrderRequestDto();
        dto.setCliCode(CLI);
        dto.setItems(List.of(items));
        return dto;
    }
}
