package com.dream_comp.auto_system.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 시트 하루 "21시 ~ 다음날 21시" 규칙과 주문 접수 시간 규칙 */
class SheetCalendarTest {

    HolidayService holidays = mock(HolidayService.class);
    SheetCalendar cal;
    OrderAvailabilityService availability;

    @BeforeEach
    void setUp() {
        // 가상 휴일: 2026-12-09(수), 신정 2027-01-01
        when(holidays.isHoliday(any())).thenAnswer(inv -> {
            LocalDate d = inv.getArgument(0);
            return d.equals(LocalDate.of(2026, 12, 9)) || d.equals(LocalDate.of(2027, 1, 1));
        });
        cal = new SheetCalendar(holidays);
        availability = new OrderAvailabilityService(holidays);
    }

    static LocalDateTime t(String s) { return LocalDateTime.parse(s); }

    @Test
    void sheetDateRollsOverAt21AndSkipsNonBusinessDays() {
        assertEquals(LocalDate.of(2026, 12, 1), cal.sheetDate(t("2026-12-01T20:59")));   // 화 20:59 → 화
        assertEquals(LocalDate.of(2026, 12, 2), cal.sheetDate(t("2026-12-01T21:00")));   // 화 21:00 → 수
        assertEquals(LocalDate.of(2026, 12, 2), cal.sheetDate(t("2026-12-02T00:30")));   // 수 00:30 → 수
        assertEquals(LocalDate.of(2026, 12, 7), cal.sheetDate(t("2026-12-04T22:30")));   // 금 22:30 → 월
        assertEquals(LocalDate.of(2026, 12, 7), cal.sheetDate(t("2026-12-05T10:00")));   // 토 → 월
        assertEquals(LocalDate.of(2026, 12, 10), cal.sheetDate(t("2026-12-08T21:00")));  // 수 휴일 → 목
        assertEquals(LocalDate.of(2027, 1, 4), cal.sheetDate(t("2026-12-31T21:00")));    // 연말 → 1/4(월)
    }

    @Test
    void webhookFileFollowsSheetDateMonth() {
        assertEquals(SystemSettingService.KEY_SHEETS_WEBHOOK_URL_H2,
                SheetCalendar.webhookKey(cal.sheetDate(t("2026-12-31T20:00"))));       // 12/31 저녁: 하반기 파일
        assertEquals(SystemSettingService.KEY_SHEETS_WEBHOOK_URL_H1,
                SheetCalendar.webhookKey(cal.sheetDate(t("2026-12-31T22:00"))));       // 12/31 22시: 1월 시트 = 상반기 파일
    }

    @Test
    void deferAndSwitchingWindows() {
        assertFalse(SheetCalendar.isDeferTime(t("2026-12-01T17:59")));
        assertTrue(SheetCalendar.isDeferTime(t("2026-12-01T18:00")));
        assertTrue(SheetCalendar.isDeferTime(t("2026-12-01T20:59")));
        assertFalse(SheetCalendar.isDeferTime(t("2026-12-01T21:00")));
        assertFalse(SheetCalendar.isDeferTime(t("2026-12-01T22:00")));                  // 22시 이후는 바로 새 시트로
        assertFalse(SheetCalendar.isSwitchingTime(t("2026-12-01T20:59")));
        assertTrue(SheetCalendar.isSwitchingTime(t("2026-12-01T21:00")));
        assertTrue(SheetCalendar.isSwitchingTime(t("2026-12-01T21:59")));
        assertFalse(SheetCalendar.isSwitchingTime(t("2026-12-01T22:00")));
    }

    @Test
    void customerOrderHours() {
        assertTrue(availability.check(t("2026-12-01T02:00")).available);                // 새벽도 주문 가능
        assertTrue(availability.check(t("2026-12-01T20:59")).available);
        assertEquals("NIGHT", availability.check(t("2026-12-01T21:30")).reason);         // 21~22시 차단
        assertTrue(availability.check(t("2026-12-01T22:00")).available);
        assertTrue(availability.check(t("2026-12-04T23:00")).available);                // 금요일 밤 가능(월요일 시트)
        assertEquals("WEEKEND", availability.check(t("2026-12-05T10:00")).reason);       // 주말 종일 차단
        assertEquals("WEEKEND", availability.check(t("2026-12-06T23:00")).reason);
        assertEquals("HOLIDAY", availability.check(t("2026-12-09T22:30")).reason);       // 공휴일 종일 차단
    }
}
