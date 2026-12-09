package kr.ac.kookmin.seatforecast.alternatives.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;

import kr.ac.kookmin.seatforecast.alternatives.data.AlternativesJson;
import kr.ac.kookmin.seatforecast.alternatives.model.AlternativesResult;
import kr.ac.kookmin.seatforecast.alternatives.model.Bus;
import kr.ac.kookmin.seatforecast.alternatives.model.Option;

/**
 * 14주차 만석 상황 동작 검증 — 팀 서버 '지난 출근길 재생'의 실제 응답(verify/fixtures, 수집 기록으로 다시 만든 그날 아침)으로
 * 만석일 때 화면 규칙이 맞는지. 전체 결과는 verify/full_bus_report.md (평일 35일 × 7개 시각).
 */
public class FullBusReplayTest {

    private static AlternativesResult replay(String at) throws Exception {
        try (InputStream in = new FileInputStream(new File("../verify/fixtures/replay_" + at + ".json"))) {
            return AlternativesJson.parse(in);
        }
    }

    /** 10/21 07:10 — 첫 차 약 12석이지만 줄이 길어 12%(만석), 다음 차 41석 80% → '첫 차 보내고 다음 차'. 실제로 만석 2대 보냄 */
    @Test
    public void fullFirstBusSendsToNextBus() throws Exception {
        AlternativesResult r = replay("2026-10-21T0710");
        AltFormat.Banner banner = AltFormat.banner(r);
        assertEquals(AltFormat.Status.FULL, banner.status);

        Option wait = r.usual();
        assertTrue("서버도 기다리기(다음 차)를 추천", AltFormat.isRecommended(wait, r));
        Bus next = AltFormat.nextBetterBus(wait);
        assertNotNull(next);
        assertEquals(41, (int) next.seatsAtStop);

        // 카드 확률 · '탈 차'는 실제로 탈 다음 차 기준 (예전엔 첫 차 12% 가 보였음)
        assertEquals(0.12, wait.boardProb, 1e-9);
        assertEquals(0.80, AltFormat.cardProb(wait), 1e-9);
        assertEquals(AltFormat.Level.HIGH, AltFormat.level(AltFormat.cardProb(wait)));
        assertSame(next, AltFormat.rideBus(wait));
        List<AltFormat.BusRow> rows = AltFormat.busRows(wait);
        assertFalse("첫 차는 '탈 차' 아님", rows.get(0).firstReachable);
        assertTrue("다음 차가 '탈 차'", rows.get(1).firstReachable);

        // 실제: 만석으로 2대 보내고 탐
        assertEquals(AltFormat.ActualKind.BOARDED, AltFormat.actualKind(wait));
        assertEquals(2, wait.actual.fullSkipped);
    }

    /** 11/12 08:10 — 8800 만석(31%) · 다음 차도 24% → 다른 버스 7001 추천. 실제로 기다리기 213분 vs 7001 131분 */
    @Test
    public void fullRouteRecommendsOtherBusAndItWasFaster() throws Exception {
        AlternativesResult r = replay("2026-11-12T0810");
        assertEquals(AltFormat.Status.FULL, AltFormat.banner(r).status);

        Option wait = r.usual();
        assertNull("다음 차도 빨강이면 '다음 차' 안내 없음", AltFormat.nextBetterBus(wait));
        assertEquals(wait.boardProb, AltFormat.cardProb(wait), 1e-9);
        assertFalse(AltFormat.isRecommended(wait, r));

        Option other = r.alternatives.otherBus;
        assertTrue(AltFormat.isRecommended(other, r));
        assertEquals("7001", other.route);
        assertEquals(AltFormat.Level.HIGH, AltFormat.level(AltFormat.cardProb(other)));

        assertEquals(3, wait.actual.fullSkipped);
        assertTrue("추천대로 했으면 실제로 더 빨리 도착", other.actual.totalMin < wait.actual.totalMin);
        assertNotNull(r.replay);
        assertTrue(r.replay.message.contains("만석 3대"));
    }

    /** 10/28 07:20 — 화면은 여유(92%)였는데 실제로 만석 2대: 검증에서 '놓친 경우' (23/161) 의 예 — 규칙은 서버 확률 그대로 */
    @Test
    public void missedCaseShowsRelaxed() throws Exception {
        AlternativesResult r = replay("2026-10-28T0720");
        Option wait = r.usual();
        assertEquals(AltFormat.Status.RELAXED, AltFormat.banner(r).status);
        assertNull(AltFormat.nextBetterBus(wait));
        assertSame(AltFormat.firstReachable(wait), AltFormat.rideBus(wait));
        assertEquals(2, wait.actual.fullSkipped);
    }
}
