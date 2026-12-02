package com.dream_comp.auto_system.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * 매일 밤 다음 영업일 시트로 넘기는 작업. 구글 시트 트리거는 정각에 돌지 않아(최대 1시간 오차)
 * 서버가 정해진 시각에 시트로 직접 요청해 순서를 보장한다.
 *
 *   20:50  공휴일 갱신 → 서버도 최신 공휴일 다시 가져오기 (21시 '다음 영업일' 판단에 사용)
 *   21:00  다음 영업일 시트 생성 (이미 있으면 그대로 - 주말·연휴 중에는 아무 일도 없음)
 *   21:30  직전 시트의 미완료 주문 이월 (그날 새 시트를 만든 경우에만, 한 번만)
 *   21:40  18~21시 보류 주문 전송 (DeferredPushJob)
 *
 * 시트 쪽 함수들은 같은 요청이 두 번 와도 결과가 같도록 되어 있다.
 * 요청이 실패하면 시트의 보조 트리거(22시대)가 생성·이월을 한 번 더 시도한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NightlyRolloverJob {

    private final SheetsWebhookService sheetsWebhookService;
    private final HolidayService holidayService;

    @Scheduled(cron = "0 50 20 * * *", zone = "Asia/Seoul")
    public void refreshHolidays() {
        Map<String, Object> res = sheetsWebhookService.callAction("refreshHolidays", Duration.ofMinutes(2));
        log.info("NightlyRollover — 시트 공휴일 갱신 결과: {}", res);
        holidayService.refresh();
    }

    @Scheduled(cron = "0 0 21 * * *", zone = "Asia/Seoul")
    public void rollover() {
        Map<String, Object> res = sheetsWebhookService.callAction("rollover", Duration.ofMinutes(2));
        log.info("NightlyRollover — 다음 영업일 시트 준비 결과: {}", res);
    }

    @Scheduled(cron = "0 30 21 * * *", zone = "Asia/Seoul")
    public void carryOver() {
        Map<String, Object> res = sheetsWebhookService.callAction("carryOver", Duration.ofMinutes(5));
        log.info("NightlyRollover — 미완료 이월 결과: {}", res);
    }
}
