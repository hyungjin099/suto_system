package com.dream_comp.auto_system.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 시트 하루의 기준: "21시 ~ 다음날 21시".
 *
 * - 매일 21:00에 다음 영업일 시트가 만들어지고, 그때부터 들어오는 주문은 그 시트에 기록된다.
 * - 21:00~22:00은 시트를 넘기는 시간이라 고객·관리자 모두 새 주문을 받지 않는다.
 * - 18:00~21:00 주문은 아직 다음날 시트가 없으므로 서버에만 저장했다가 21:40에 새 시트로 보낸다.
 * - 시트 파일은 반기(1~6월/7~12월)마다 따로라, 어느 파일로 보낼지도 "시트 날짜"의 월로 정한다
 *   (예: 12/31 21시 이후 주문은 다음 해 1월 시트 = 상반기 파일).
 */
@Component
@RequiredArgsConstructor
public class SheetCalendar {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 이 시각(시)에 다음 영업일 시트로 넘어가고, 이 시각부터 1시간 동안 새 주문을 받지 않는다 */
    public static final int ROLLOVER_HOUR = 21;
    /** 이 시각(시)부터 ROLLOVER_HOUR 전까지의 주문은 시트에 바로 넣지 않고 보류(DEFERRED)한다 */
    public static final int DEFER_FROM_HOUR = 18;

    private final HolidayService holidayService;

    /** 21:00~21:59: 다음날 시트를 준비하는 시간이라 새 주문 불가 */
    public static boolean isSwitchingTime(LocalDateTime nowKst) {
        return nowKst.getHour() == ROLLOVER_HOUR;
    }

    /** 18:00~20:59: 아직 다음날 시트가 없어서 시트 전송을 보류하는 시간 */
    public static boolean isDeferTime(LocalDateTime nowKst) {
        int h = nowKst.getHour();
        return h >= DEFER_FROM_HOUR && h < ROLLOVER_HOUR;
    }

    public boolean isBusinessDay(LocalDate d) {
        DayOfWeek dow = d.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !holidayService.isHoliday(d);
    }

    /** 이 시각에 들어온 주문이 기록될 시트의 날짜 (21시 이후이거나 비영업일이면 다음 영업일) */
    public LocalDate sheetDate(LocalDateTime nowKst) {
        LocalDate d = nowKst.toLocalDate();
        if (nowKst.getHour() >= ROLLOVER_HOUR || !isBusinessDay(d)) {
            do { d = d.plusDays(1); } while (!isBusinessDay(d));
        }
        return d;
    }

    public LocalDate sheetDate() {
        return sheetDate(LocalDateTime.now(KST));
    }

    /** 시트 날짜가 속한 반기의 웹훅 URL 설정 키 */
    public static String webhookKey(LocalDate sheetDate) {
        return sheetDate.getMonthValue() <= 6
                ? SystemSettingService.KEY_SHEETS_WEBHOOK_URL_H1
                : SystemSettingService.KEY_SHEETS_WEBHOOK_URL_H2;
    }

    /** 지금 주문을 보낼 시트 파일의 웹훅 URL 설정 키 */
    public String currentWebhookKey() {
        return webhookKey(sheetDate());
    }
}
