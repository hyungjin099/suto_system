package com.dream_comp.auto_system.service;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 고객 주문 접수 가능 여부 판정.
 *
 * 거절 사유:
 *   - 주말 (토·일)
 *   - 공휴일/임시공휴일 (HolidayService)
 *   - 21:00~21:59 KST (다음 영업일 시트를 준비하는 시간, SheetCalendar.ROLLOVER_HOUR)
 *
 * 응답:
 *   available=true  → 즉시 접수
 *   available=false → reason/message 포함, 클라이언트가 전체 블록 UI 표시
 */
@Service
@RequiredArgsConstructor
public class OrderAvailabilityService {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final HolidayService holidayService;

    public static final String SWITCHING_MESSAGE =
            "21:00 ~ 22:00은 다음 날 주문서를 준비하는 시간이라 주문을 받지 않습니다. 22:00 이후에 다시 주문해 주세요.";

    /** 로컬 테스트 전용(application-local.properties 에서만 켬). true 면 주말·공휴일에도 접수 가능. 운영에서는 항상 false */
    @Value("${app.dev.ignore-closed-days:false}")
    private boolean ignoreClosedDays;

    public Result check() {
        return check(LocalDateTime.now(KST));
    }

    public Result check(LocalDateTime nowKst) {
        DayOfWeek dow = nowKst.getDayOfWeek();
        if (!ignoreClosedDays && (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY)) {
            return new Result(false, "WEEKEND",
                    "주말에는 주문을 접수하지 않습니다.");
        }
        if (!ignoreClosedDays && holidayService.isHoliday(nowKst.toLocalDate())) {
            return new Result(false, "HOLIDAY",
                    "공휴일에는 주문을 접수하지 않습니다.");
        }
        if (SheetCalendar.isSwitchingTime(nowKst)) {
            return new Result(false, "NIGHT", SWITCHING_MESSAGE);
        }
        return new Result(true, null, null);
    }

    public static class Result {
        public final boolean available;
        public final String  reason;
        public final String  message;
        public Result(boolean available, String reason, String message) {
            this.available = available;
            this.reason = reason;
            this.message = message;
        }
    }
}
