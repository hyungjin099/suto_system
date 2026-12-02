package com.dream_comp.auto_system.service;

import com.dream_comp.auto_system.dto.AdminOrderRowDto;
import com.dream_comp.auto_system.dto.OrderItemDto;
import com.dream_comp.auto_system.dto.OrderRequestDto;
import com.dream_comp.auto_system.mapper.OrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 18:00~21:00에 접수되어 보류(DEFERRED)된 주문을 매일 21:40에 새 시트로 일괄 push.
 *
 * - 21:00에 다음 영업일 시트가 만들어지고 21:30에 미완료 이월이 끝난 뒤에 돌아, 시트 순서가
 *   "이월 → 18~21시 주문 → 22시 이후 주문"이 되게 한다.
 * - 주말·공휴일에도 돈다(관리자가 주말 저녁에 입력한 주문도 다음 영업일 시트로 들어감).
 * - 원래 접수 시각을 발주일로 넘겨 시트 발주일·납품예정일이 실제 접수 시각 기준이 되게 한다.
 * - 실패하면 DEFERRED 유지 → 다음 날 21:40에 다시 시도.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeferredPushJob {

    private static final int MAX_PER_RUN = 500;

    private final OrderMapper orderMapper;
    private final SheetsWebhookService sheetsWebhookService;
    private final OrderService orderService;

    @Scheduled(cron = "0 40 21 * * *", zone = "Asia/Seoul")
    public void run() {

        List<AdminOrderRowDto> rows = orderMapper.findDeferredCandidates();
        if (rows.isEmpty()) {
            log.info("DeferredPushJob — DEFERRED 주문 없음");
            return;
        }

        Map<Long, List<AdminOrderRowDto>> grouped = new LinkedHashMap<>();
        for (AdminOrderRowDto r : rows) {
            grouped.computeIfAbsent(r.getOrderNum(), k -> new ArrayList<>()).add(r);
        }

        int ok = 0, fail = 0, processed = 0;
        for (Map.Entry<Long, List<AdminOrderRowDto>> e : grouped.entrySet()) {
            if (processed >= MAX_PER_RUN) break;
            processed++;

            Long orderNum = e.getKey();
            List<AdminOrderRowDto> items = e.getValue();
            AdminOrderRowDto head = items.get(0);

            OrderRequestDto dto = new OrderRequestDto();
            dto.setCliCode(head.getCliCode());
            dto.setClientName(head.getCliCompName() == null ? "" : head.getCliCompName());
            dto.setManagerPhone("");

            List<OrderItemDto> itemDtos = new ArrayList<>();
            List<Long> itemNums = new ArrayList<>();
            for (AdminOrderRowDto it : items) {
                if (it.getItemNum() == null) continue;
                OrderItemDto idto = new OrderItemDto();
                idto.setProduct(it.getProduct());
                idto.setProductLabel(it.getProductLabel());
                idto.setWidth(it.getWidth() == null ? 0 : it.getWidth());
                idto.setLength(it.getLength() == null ? 0 : it.getLength());
                idto.setRolls(it.getRolls() == null ? 0 : it.getRolls());
                idto.setDestination(it.getDestination());
                idto.setNote(it.getNote());
                itemDtos.add(idto);
                itemNums.add(it.getItemNum());
            }
            if (itemDtos.isEmpty()) continue;
            dto.setItems(itemDtos);

            boolean pushed = false;
            try {
                // ★ 중요: 원래 접수 시각을 넘겨서 시트의 발주일(C열)이 실제 접수 시각으로 들어가도록 함.
                //   그렇게 하지 않으면 다음날 01시가 발주일로 기록되고 배경색/납기 계산이 왜곡됨.
                pushed = sheetsWebhookService.push(
                        head.getOrderId(), dto, itemNums, head.getOrderDate()
                ).success;
            } catch (Exception ex) {
                log.warn("DeferredPush 예외 (orderId={}): {}", head.getOrderId(), ex.getMessage());
            }
            if (pushed) {
                orderService.markSheetStatus(orderNum, "OK");
                ok++;
            } else {
                // 실패하면 DEFERRED 유지 → 다음 날 재시도. (SheetsRetryJob의 24시간 윈도우에서 벗어나 있으므로 중복 push 걱정 없음)
                fail++;
            }
        }
        log.info("DeferredPushJob 완료 — total={}, ok={}, fail={}", processed, ok, fail);
    }
}
