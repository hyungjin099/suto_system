package com.dream_comp.auto_system.service;

import com.dream_comp.auto_system.dto.AdminOrderRowDto;
import com.dream_comp.auto_system.controller.DuplicateOrderException;
import com.dream_comp.auto_system.controller.OrderTimeBlockedException;
import com.dream_comp.auto_system.controller.UnavailableProductException;
import com.dream_comp.auto_system.dto.ClientFabricDto;
import com.dream_comp.auto_system.dto.FrequentItemDto;
import com.dream_comp.auto_system.dto.OrderItemDto;
import com.dream_comp.auto_system.dto.OrderItemUpdateDto;
import com.dream_comp.auto_system.dto.OrderRequestDto;
import com.dream_comp.auto_system.dto.OrderResponseDto;
import com.dream_comp.auto_system.mapper.ClientFabricMapper;
import com.dream_comp.auto_system.mapper.OrderMapper;
import com.dream_comp.auto_system.vo.OrderItemUpdateVo;
import com.dream_comp.auto_system.vo.OrderItemVo;
import com.dream_comp.auto_system.vo.OrderVo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderMapper orderMapper;
    private final ClientFabricMapper clientFabricMapper;
    private final SheetsWebhookService sheetsWebhookService;
    private final OrderAuditService orderAuditService;
    private final TransactionTemplate transactionTemplate;

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int MAX_ORDERID_RETRY = 5;

    /** 같은 내용의 주문을 이 시간(분) 안에 다시 접수하려 하면 확인을 요청한다 */
    private static final int DUPLICATE_WINDOW_MIN = 10;
    /** 시트 전송이 이 시간(ms) 이상 걸리거나 실패하면 변경 이력(SHEET_SLOW)에 남긴다 */
    private static final long SLOW_PUSH_MS = 5000;
    /** 지금 접수 처리 중인 주문(거래처+내용). 같은 요청이 겹쳐 들어오는 경우를 막는다 */
    private final java.util.Set<String> inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static String norm(String s) { return s == null ? "" : s.trim(); }

    private static String sig(String product, String label, int width, int length, int rolls, String dest, String note) {
        return norm(product) + "|" + norm(label) + "|" + width + "|" + length + "|" + rolls + "|" + norm(dest) + "|" + norm(note);
    }

    /** 품목 내용의 순서 무관 서명 (제품·별칭·폭·길이·롤수·납품처·비고) */
    private static String signature(List<OrderItemDto> items) {
        return items.stream()
                .map(i -> sig(i.getProduct(), i.getProductLabel(), i.getWidth(), i.getLength(), i.getRolls(), i.getDestination(), i.getNote()))
                .sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    private static String signatureOfSaved(OrderVo o) {
        return o.getItems().stream()
                .map(i -> sig(i.getProduct(), i.getProductLabel(), i.getWidth(), i.getLength(), i.getRolls(), i.getDestination(), i.getNote()))
                .sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    /**
     * 주문 접수. 같은 거래처가 같은 내용(제품·규격·롤수·납품처·비고)을 방금 접수했다면
     * 새로 만들지 않고 DuplicateOrderException 으로 알려 사용자가 확인하게 한다(force=true 면 건너뜀).
     * 응답을 못 받아 다시 제출하거나, 두 담당자가 같은 요청을 입력하는 경우를 막기 위한 장치.
     */
    public OrderResponseDto submitOrder(OrderRequestDto dto) {
        // 21:00~22:00은 다음날 시트를 준비하는 시간: 고객·관리자·복구 모두 새 주문 불가 (force로도 우회 불가)
        if (SheetCalendar.isSwitchingTime(LocalDateTime.now(KST))) {
            throw new OrderTimeBlockedException(OrderAvailabilityService.SWITCHING_MESSAGE);
        }
        rejectUnavailableProducts(dto);
        if (Boolean.TRUE.equals(dto.getForce()) || dto.getItems() == null || dto.getItems().isEmpty()) {
            return submitOrderInternal(dto);
        }
        String sigNow = signature(dto.getItems());
        String key = dto.getCliCode() + "#" + sigNow;
        if (!inFlight.add(key)) {
            throw new DuplicateOrderException("같은 내용의 주문이 지금 접수 처리 중입니다.", null, null);
        }
        try {
            LocalDateTime from = LocalDateTime.now().minusMinutes(DUPLICATE_WINDOW_MIN);
            for (OrderVo recent : orderMapper.findByCliCode(dto.getCliCode(), from, null)) {
                if (recent.getItems() == null || recent.getItems().isEmpty()) continue;
                if (sigNow.equals(signatureOfSaved(recent))) {
                    throw new DuplicateOrderException(
                            "방금 같은 내용의 주문(" + recent.getOrderId() + ")이 이미 접수되었습니다.",
                            recent.getOrderId(), recent.getOrderDate());
                }
            }
            return submitOrderInternal(dto);
        } finally {
            inFlight.remove(key);
        }
    }

    /**
     * 지금 주문 화면에 보이는 제품(사용 중 + 거래처 별칭 있음)만 접수한다.
     * 화면을 예전에 열어 둔 채 주문하면 미사용 처리·별칭 삭제된 제품이 단가 없이 접수되던 문제를 막는다.
     */
    private void rejectUnavailableProducts(OrderRequestDto dto) {
        if (dto.getItems() == null || dto.getItems().isEmpty()) return;
        java.util.Set<String> orderable = clientFabricMapper.findByCliCode(dto.getCliCode()).stream()
                .map(f -> norm(f.getProdCode()) + "|" + norm(f.getAliasName()))
                .collect(java.util.stream.Collectors.toSet());
        List<String> unavailable = dto.getItems().stream()
                .filter(i -> !orderable.contains(norm(i.getProduct()) + "|" + norm(i.getProductLabel())))
                .map(i -> norm(i.getProductLabel()).isEmpty() ? norm(i.getProduct()) : norm(i.getProductLabel()))
                .distinct()
                .toList();
        if (!unavailable.isEmpty()) {
            log.info("주문 불가 제품으로 접수 거절 (cliCode={}, 제품={})", dto.getCliCode(), unavailable);
            throw new UnavailableProductException(unavailable);
        }
    }

    private OrderResponseDto submitOrderInternal(OrderRequestDto dto) {
        long startMs = System.currentTimeMillis();
        OrderInsertResult inserted = null;
        for (int attempt = 1; attempt <= MAX_ORDERID_RETRY; attempt++) {
            try {
                inserted = transactionTemplate.execute(status -> insertOrderAndItems(dto));
                break;
            } catch (DuplicateKeyException e) {
                if (attempt == MAX_ORDERID_RETRY) throw e;
                log.warn("주문번호 충돌 (재시도 {}/{})", attempt, MAX_ORDERID_RETRY);
            }
        }

        LocalDateTime nowKst = LocalDateTime.now(KST);
        // 18:00~21:00 접수분은 아직 다음날 시트가 없으므로 서버에만 두고 21:40에 새 시트로 보낸다
        boolean defer = SheetCalendar.isDeferTime(nowKst);

        SheetsWebhookService.PushResult push = new SheetsWebhookService.PushResult(false, null);
        long pushMs = 0;
        if (defer) {
            // 18~21시 접수: 바로 push하지 않고 DEFERRED로 두면 그날 21:40 DeferredPushJob이 새 시트로 보낸다.
            markSheetStatus(inserted.orderNum, "DEFERRED");
        } else {
            long pushStart = System.currentTimeMillis();
            try {
                push = sheetsWebhookService.push(inserted.orderId, dto, inserted.itemNums);
            } catch (Exception e) {
                log.warn("Sheets push 예외 (orderId={}): {}", inserted.orderId, e.getMessage());
            }
            pushMs = System.currentTimeMillis() - pushStart;
            markSheetStatus(inserted.orderNum, push.success ? "OK" : "FAILED");
        }

        // 소요 시간 기록: 로그는 오래 보관되지 않으므로 느리거나 실패한 경우는 변경 이력(DB)에도 남긴다
        long totalMs = System.currentTimeMillis() - startMs;
        log.info("주문 접수 소요 (orderId={}, 전체 {}ms, 시트전송 {}ms, 이월={}, 전송성공={})",
                inserted.orderId, totalMs, pushMs, defer, push.success);
        if (!defer && (pushMs >= SLOW_PUSH_MS || !push.success)) {
            log.warn("시트 전송 {} (orderId={}, 시트전송 {}ms, 전체 {}ms)",
                    push.success ? "지연" : "실패", inserted.orderId, pushMs, totalMs);
            try {
                orderAuditService.log("SHEET_SLOW", inserted.orderNum, null, null, null,
                        "시트 전송 " + (push.success ? "지연" : "실패")
                                + " (전송 " + pushMs + "ms / 접수 전체 " + totalMs + "ms)");
            } catch (Exception e) {
                log.warn("SHEET_SLOW 이력 기록 실패 (orderId={}): {}", inserted.orderId, e.getMessage());
            }
        }

        // 납기예정일: Apps Script가 계산한 값(공휴일 반영) 우선, 없으면 Java 근사값 폴백
        String deliveryDate = push.deliveryDate != null
                ? push.deliveryDate
                : computeDeliveryDate(LocalDateTime.now(KST));

        return new OrderResponseDto(
                inserted.orderId,
                "OK",
                "주문이 접수되었습니다.",
                deliveryDate
        );
    }

    /**
     * 납기예정일(근사): 발주시각이 13시 이전이면 +1영업일, 이후면 +2영업일. 주말은 건너뜀.
     * 공휴일까지 정확히 반영하려면 Apps Script의 값을 참조해야 함 (여기선 UX용 근사값).
     */
    private String computeDeliveryDate(LocalDateTime orderDateTime) {
        int steps = orderDateTime.getHour() < 13 ? 1 : 2;
        java.time.LocalDate d = orderDateTime.toLocalDate();
        while (steps > 0) {
            d = d.plusDays(1);
            java.time.DayOfWeek dow = d.getDayOfWeek();
            if (dow == java.time.DayOfWeek.SATURDAY || dow == java.time.DayOfWeek.SUNDAY) continue;
            steps--;
        }
        return d.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd"));
    }

    /** 짧은 트랜잭션 안에서 실행. 가격 스냅샷도 함께 캡처. */
    private OrderInsertResult insertOrderAndItems(OrderRequestDto dto) {
        String orderId = generateOrderId();

        OrderVo orderVo = new OrderVo();
        orderVo.setCliCode(dto.getCliCode());
        orderVo.setOrderId(orderId);
        orderVo.setStatus("PENDING");
        orderVo.setOrderDate(LocalDateTime.now());
        orderMapper.insertOrder(orderVo);

        List<Long> itemNums = new ArrayList<>();
        List<Map<String, Object>> auditItems = new ArrayList<>();
        for (OrderItemDto item : dto.getItems()) {
            // 가격 스냅샷 — 같은 원단에 별칭이 여러 개일 수 있으므로 별칭명까지 매칭
            ClientFabricDto snap = clientFabricMapper.findOneByCliCodeProdCodeAndAlias(
                    dto.getCliCode(), item.getProduct(), item.getProductLabel());

            OrderItemVo itemVo = new OrderItemVo();
            itemVo.setOrderNum(orderVo.getOrderNum());
            itemVo.setProduct(item.getProduct());
            itemVo.setProductLabel(item.getProductLabel());
            itemVo.setWidth(item.getWidth());
            itemVo.setLength(item.getLength());
            itemVo.setRolls(item.getRolls());
            itemVo.setDestination(item.getDestination() != null ? item.getDestination() : "");
            itemVo.setNote(item.getNote() != null ? item.getNote() : "");
            itemVo.setUnitPrice(snap != null ? snap.getClientFabPrice() : null);
            itemVo.setAliasName(snap != null ? snap.getAliasName() : null);
            orderMapper.insertOrderItem(itemVo);
            itemNums.add(itemVo.getItemNum());

            Map<String, Object> a = new HashMap<>();
            a.put("itemNum", itemVo.getItemNum());
            a.put("product", item.getProduct());
            a.put("productLabel", item.getProductLabel());
            a.put("width", item.getWidth());
            a.put("length", item.getLength());
            a.put("rolls", item.getRolls());
            a.put("unitPrice", itemVo.getUnitPrice());
            a.put("aliasName", itemVo.getAliasName());
            auditItems.add(a);
        }

        Map<String, Object> auditAfter = new HashMap<>();
        auditAfter.put("orderId", orderId);
        auditAfter.put("cliCode", dto.getCliCode());
        auditAfter.put("clientName", dto.getClientName());
        auditAfter.put("items", auditItems);
        orderAuditService.log("CREATE", orderVo.getOrderNum(), null, null, auditAfter,
                "주문 생성 (" + dto.getItems().size() + "개 품목)");

        log.info("주문 DB 저장 완료 (orderId={}, cliCode={})", orderId, dto.getCliCode());
        return new OrderInsertResult(orderId, orderVo.getOrderNum(), itemNums);
    }

    private static class OrderInsertResult {
        final String orderId;
        final Long orderNum;
        final List<Long> itemNums;
        OrderInsertResult(String orderId, Long orderNum, List<Long> itemNums) {
            this.orderId = orderId; this.orderNum = orderNum; this.itemNums = itemNums;
        }
    }

    /** 접수일 기준 from(포함) ~ to(포함) 기간의 주문. 둘 다 null이면 전체. */
    public List<OrderVo> findByCliCode(String cliCode, LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("조회 시작일이 종료일보다 늦을 수 없습니다");
        }
        LocalDateTime fromDt = from == null ? null : from.atStartOfDay();
        LocalDateTime toDt = to == null ? null : to.plusDays(1).atStartOfDay();   // 종료일 하루 전체 포함
        return orderMapper.findByCliCode(cliCode, fromDt, toDt);
    }

    /** 자주 주문하는 품목 조회 기간(일) */
    private static final int FREQUENT_DAYS = 90;
    private static final int FREQUENT_LIMIT = 8;

    /**
     * 최근 90일 주문에서 '같은 제품 + 같은 규격(폭×길이)'을 많이 주문한 순으로 상위 품목을 돌려준다.
     * 취소된 품목은 주문 내역 쿼리에서 이미 제외된다. 롤수·납품처·비고는 가장 최근 주문의 값.
     */
    public List<FrequentItemDto> findFrequentItems(String cliCode) {
        List<OrderVo> orders = findByCliCode(cliCode, LocalDate.now(KST).minusDays(FREQUENT_DAYS), null); // 최신순
        Map<String, FrequentItemDto> byKey = new java.util.LinkedHashMap<>();
        for (OrderVo o : orders) {
            if (o.getItems() == null) continue;
            for (OrderItemVo it : o.getItems()) {
                if (it.getItemNum() == null || it.getProduct() == null) continue;
                String label = it.getProductLabel() == null ? "" : it.getProductLabel();
                String key = it.getProduct() + "|" + label + "|" + it.getWidth() + "|" + it.getLength();
                FrequentItemDto f = byKey.get(key);
                if (f == null) {             // 최신순이므로 처음 만난 것이 가장 최근 주문
                    f = new FrequentItemDto();
                    f.setProduct(it.getProduct());
                    f.setProductLabel(label);
                    f.setWidth(it.getWidth());
                    f.setLength(it.getLength());
                    f.setRolls(it.getRolls());
                    f.setDestination(it.getDestination());
                    f.setNote(it.getNote());
                    byKey.put(key, f);
                }
                f.setOrderCount(f.getOrderCount() + 1);
            }
        }
        return byKey.values().stream()
                .sorted(java.util.Comparator.comparingInt(FrequentItemDto::getOrderCount).reversed()) // 동률은 최근 순 유지(안정 정렬)
                .limit(FREQUENT_LIMIT)
                .toList();
    }

    public List<AdminOrderRowDto> findAllForAdmin() {
        return orderMapper.findAllAdmin();
    }

    @Transactional
    public void markSheetStatus(Long orderNum, String status) {
        orderMapper.updateStatus(orderNum, status);
    }

    public List<String> findDestinationsByCliCode(String cliCode) {
        return orderMapper.findDestinationsByCliCode(cliCode);
    }

    /**
     * 품목 취소. 행을 지우지 않고 취소 표시만 한다(취소 이력 조회용).
     * 시트에는 반영하지 않는다: 이미 시트에 올라간 주문은 작업자가 직접 처리하는 설계.
     */
    @Transactional
    public void cancelItem(Long itemNum) {
        AdminOrderRowDto row = orderMapper.findAdminItemByNum(itemNum);
        if (row == null) throw new IllegalArgumentException("존재하지 않는 주문 품목입니다");
        if ("Y".equals(row.getCancelled())) return;   // 이미 취소됨

        orderMapper.updateCancel(itemNum, "Y");
        orderAuditService.log("CANCEL", row.getOrderNum(), itemNum, snapshotOf(row), null, "품목 취소");
    }

    /**
     * 취소된 품목을 '새 주문'으로 복구한다.
     * 취소 기록은 이력으로 남기고, 같은 내용으로 새 주문번호·현재 시각의 주문을 새로 접수한다
     * (납기예정일 계산, 18시 이후 이월, 시트 전송은 일반 신규 주문과 동일).
     * 단가는 복구 시점의 거래처 단가가 새로 적용된다.
     */
    public OrderResponseDto restoreAsNewOrder(Long itemNum) {
        AdminOrderRowDto row = orderMapper.findAdminItemByNum(itemNum);
        if (row == null) throw new IllegalArgumentException("존재하지 않는 주문 품목입니다");
        if (!"Y".equals(row.getCancelled())) throw new IllegalArgumentException("취소된 품목만 복구할 수 있습니다");
        if (row.getRestoredOrderId() != null && !"-".equals(row.getRestoredOrderId())) {
            throw new IllegalArgumentException("이미 새 주문(" + row.getRestoredOrderId() + ")으로 복구된 품목입니다");
        }
        // 더블클릭·동시 작업으로 새 주문이 두 번 만들어지지 않도록 먼저 선점한다
        if (orderMapper.claimRestore(itemNum) == 0) {
            throw new IllegalArgumentException("이미 복구되었거나 복구 처리 중인 품목입니다");
        }

        OrderResponseDto res;
        try {
            OrderItemDto item = new OrderItemDto();
            item.setProduct(row.getProduct());
            item.setProductLabel(row.getProductLabel());
            item.setWidth(row.getWidth() == null ? 0 : row.getWidth());
            item.setLength(row.getLength() == null ? 0 : row.getLength());
            item.setRolls(row.getRolls() == null ? 0 : row.getRolls());
            item.setDestination(row.getDestination());
            item.setNote(row.getNote());

            OrderRequestDto req = new OrderRequestDto();
            req.setCliCode(row.getCliCode());
            req.setClientName(row.getCliCompName() == null ? "" : row.getCliCompName());
            req.setManagerPhone("");
            req.setItems(List.of(item));
            req.setForce(true);   // 복구는 관리자가 의도한 새 주문이므로 중복 확인을 건너뜀
            res = submitOrder(req);
        } catch (RuntimeException e) {
            orderMapper.updateRestored(itemNum, null);   // 새 주문이 만들어지지 않았으니 선점 해제
            throw e;
        }

        orderMapper.updateRestored(itemNum, res.getOrderId());
        Map<String, Object> after = new HashMap<>();
        after.put("restoredOrderId", res.getOrderId());
        orderAuditService.log("RESTORE", row.getOrderNum(), itemNum, snapshotOf(row), after,
                "새 주문 " + res.getOrderId() + "(으)로 복구");
        return res;
    }

    @Transactional
    public AdminOrderRowDto updateItem(Long itemNum, OrderItemUpdateDto dto) {
        AdminOrderRowDto current = orderMapper.findAdminItemByNum(itemNum);
        if (current == null) throw new IllegalArgumentException("존재하지 않는 주문 품목입니다");
        if ("Y".equals(current.getCancelled())) throw new IllegalArgumentException("취소된 품목은 수정할 수 없습니다. 먼저 취소를 복구해 주세요");
        if (dto.getProduct() == null || dto.getProduct().isBlank())
            throw new IllegalArgumentException("제품코드를 입력해 주세요");
        if (dto.getProductLabel() == null || dto.getProductLabel().isBlank())
            throw new IllegalArgumentException("제품명을 입력해 주세요");
        if (dto.getRolls() != null && dto.getRolls() < 0)
            throw new IllegalArgumentException("롤수는 0 이상이어야 합니다");
        if (dto.getUnitPrice() != null && dto.getUnitPrice() < 0)
            throw new IllegalArgumentException("단가는 0 이상이어야 합니다");

        OrderItemUpdateVo vo = new OrderItemUpdateVo();
        vo.setItemNum(itemNum);
        vo.setProduct(dto.getProduct());
        vo.setProductLabel(dto.getProductLabel());
        vo.setWidth(dto.getWidth());
        vo.setLength(dto.getLength());
        vo.setRolls(dto.getRolls());
        vo.setDestination(dto.getDestination());
        vo.setNote(dto.getNote());
        vo.setDeliveryDate(dto.getDeliveryDate());
        vo.setUnitPrice(dto.getUnitPrice());
        vo.setAliasName(dto.getAliasName());
        orderMapper.updateItem(vo);

        if (dto.getOrderDate() != null) {
            orderMapper.updateOrderDate(current.getOrderNum(), dto.getOrderDate());
        }

        AdminOrderRowDto updated = orderMapper.findAdminItemByNum(itemNum);

        orderAuditService.log("UPDATE", current.getOrderNum(), itemNum,
                snapshotOf(current), snapshotOf(updated), "품목 수정");
        // 시트 반영 안 함: 작업자가 시트에서 직접 처리하는 설계 (가이드 참고)
        return updated;
    }

    /** 재단 작업 완료 여부 변경. 관리자 화면 전용이며 스프레드시트에는 반영하지 않는다. */
    @Transactional
    public boolean setCutDone(Long itemNum, boolean done) {
        AdminOrderRowDto current = orderMapper.findAdminItemByNum(itemNum);
        if (current == null) throw new IllegalArgumentException("존재하지 않는 주문 품목입니다");
        if ("Y".equals(current.getCancelled())) throw new IllegalArgumentException("취소된 품목입니다");

        String next = done ? "Y" : "N";
        if (next.equals(current.getCutDone())) return done;   // 이미 같은 상태면 기록하지 않음

        orderMapper.updateCutDone(itemNum, next);

        Map<String, Object> before = new HashMap<>();
        before.put("cutDone", current.getCutDone());
        Map<String, Object> after = new HashMap<>();
        after.put("cutDone", next);
        orderAuditService.log("WORKFLOW_CHANGE", current.getOrderNum(), itemNum, before, after,
                done ? "재단 작업 완료 체크" : "재단 작업 완료 해제");
        return done;
    }

    public List<com.dream_comp.auto_system.dto.OrderAuditDto> findAuditByOrderNum(Long orderNum) {
        return orderAuditService.findByOrderNum(orderNum);
    }

    private Map<String, Object> snapshotOf(AdminOrderRowDto r) {
        Map<String, Object> m = new HashMap<>();
        if (r == null) return m;
        m.put("product", r.getProduct());
        m.put("productLabel", r.getProductLabel());
        m.put("width", r.getWidth());
        m.put("length", r.getLength());
        m.put("rolls", r.getRolls());
        m.put("destination", r.getDestination());
        m.put("note", r.getNote());
        m.put("deliveryDate", r.getDeliveryDate());
        m.put("unitPrice", r.getUnitPrice());
        m.put("aliasName", r.getAliasName());
        m.put("orderDate", r.getOrderDate());
        return m;
    }

    /**
     * 주문번호: 'YYYYMMDD-NNN' 형식. 오늘 날짜 접두어 기준 최대 시퀀스+1 부여.
     * 하루 999건 넘으면 IllegalStateException (현실적으로 발생 안 함, 고객사 확인 완료).
     */
    private String generateOrderId() {
        String prefix = LocalDate.now(KST).format(DATE_FMT) + "-";
        String maxId = orderMapper.findMaxOrderIdWithPrefix(prefix);
        int nextSeq = 1;
        if (maxId != null) {
            int hyphen = maxId.lastIndexOf('-');
            if (hyphen >= 0) {
                try {
                    nextSeq = Integer.parseInt(maxId.substring(hyphen + 1)) + 1;
                } catch (NumberFormatException ignored) {
                    // 예상 밖 포맷이면 1로 시작 (극단적 케이스)
                }
            }
        }
        if (nextSeq > 999) {
            throw new IllegalStateException("하루 주문 상한(999건)을 초과했습니다");
        }
        return String.format("%s%03d", prefix, nextSeq);
    }
}
