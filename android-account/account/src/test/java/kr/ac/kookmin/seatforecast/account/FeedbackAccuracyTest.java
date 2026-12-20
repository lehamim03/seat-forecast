package kr.ac.kookmin.seatforecast.account;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import kr.ac.kookmin.seatforecast.account.feedback.FeedbackAccuracy;
import kr.ac.kookmin.seatforecast.account.feedback.FeedbackRecord;

/** 14주차 탑승 피드백 수집: 앱 예측 구간별 실제 탑승 (B 색 단계 · field_test.py 제외 규칙과 같음) */
public class FeedbackAccuracyTest {

    private static FeedbackRecord rec(Double prob, boolean boarded, String memo) {
        FeedbackRecord r = new FeedbackRecord();
        r.predictedProb = prob;
        r.boarded = boarded;
        r.memo = memo;
        return r;
    }

    @Test
    public void bucketsMatchColorSteps() {
        assertEquals(FeedbackAccuracy.HIGH, FeedbackAccuracy.bucket(0.70));
        assertEquals(FeedbackAccuracy.MID, FeedbackAccuracy.bucket(0.69));
        assertEquals(FeedbackAccuracy.MID, FeedbackAccuracy.bucket(0.40));
        assertEquals(FeedbackAccuracy.LOW, FeedbackAccuracy.bucket(0.39));
    }

    @Test
    public void countsPerBucketAndMeans() {
        List<FeedbackRecord> records = Arrays.asList(
                rec(0.95, true, ""), rec(0.80, true, null), rec(0.75, false, "줄 길었음"),
                rec(0.55, true, ""), rec(0.20, false, ""));
        FeedbackAccuracy a = FeedbackAccuracy.of(records);
        assertEquals(5, a.total);
        assertEquals(3, a.buckets[FeedbackAccuracy.HIGH][0]);
        assertEquals(2, a.buckets[FeedbackAccuracy.HIGH][1]);
        assertEquals(1, a.buckets[FeedbackAccuracy.MID][0]);
        assertEquals(1, a.buckets[FeedbackAccuracy.MID][1]);
        assertEquals(1, a.buckets[FeedbackAccuracy.LOW][0]);
        assertEquals(0, a.buckets[FeedbackAccuracy.LOW][1]);
        assertEquals(0.65, a.meanPredicted, 1e-9);
        assertEquals(0.6, a.boardedRate, 1e-9);
        assertEquals(Integer.valueOf(5), a.gapPoints());
    }

    @Test
    public void skipsNoProbabilityAndConnectionChecks() {
        assertFalse(FeedbackAccuracy.counts(rec(null, true, "")));            // 좌석 정보 없음 · 입석 → 확률 없음
        assertFalse(FeedbackAccuracy.counts(rec(0.9, true, "연동 점검 14주차")));  // field_test.py 와 같이 제외
        assertTrue(FeedbackAccuracy.counts(rec(0.9, true, "현장 시험")));
        FeedbackAccuracy a = FeedbackAccuracy.of(Arrays.asList(rec(null, true, ""), rec(0.9, false, "연동 점검")));
        assertEquals(0, a.total);
        assertNull(a.gapPoints());
    }

    @Test
    public void emptyHistory() {
        FeedbackAccuracy a = FeedbackAccuracy.of(Collections.emptyList());
        assertEquals(0, a.total);
        assertTrue(Double.isNaN(a.meanPredicted));
    }
}
