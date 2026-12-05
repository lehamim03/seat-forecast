package kr.ac.kookmin.seatforecast.account.feedback;

import java.util.List;

/**
 * 14주차 탑승 피드백 수집 — 앱이 보여 준 탑승 확률이 실제와 맞았는지 (마이페이지 > 탑승 피드백 기록 위 요약).
 * 확률 구간은 B 실시간 대안 · A 홈의 색 단계와 같음: 70% 이상 초록 · 40~70% 노랑 · 40% 미만 빨강.
 * 현장 시험 채점(field_test.py)과 같이, 확률이 없는 기록과 메모에 '연동 점검'이 든 시험 기록은 뺌.
 */
public final class FeedbackAccuracy {

    public static final double HIGH_FROM = 0.7;
    public static final double MID_FROM = 0.4;
    /** field_test.py 가 채점에서 빼는 메모 — 연결 확인용으로 보낸 기록 */
    public static final String CHECK_MEMO = "연동 점검";

    /** 0 = 70% 이상, 1 = 40~70%, 2 = 40% 미만 */
    public static final int HIGH = 0;
    public static final int MID = 1;
    public static final int LOW = 2;

    /** 구간마다 {기록 수, 탄 수} */
    public final int[][] buckets = new int[3][2];
    /** 채점에 쓴 기록 수 */
    public int total;
    /** 앱이 말한 확률의 평균 (0~1), 기록이 없으면 NaN */
    public double meanPredicted = Double.NaN;
    /** 실제로 탄 비율 (0~1), 기록이 없으면 NaN */
    public double boardedRate = Double.NaN;

    private FeedbackAccuracy() {
    }

    public static int bucket(double prob) {
        if (prob >= HIGH_FROM) return HIGH;
        if (prob >= MID_FROM) return MID;
        return LOW;
    }

    public static boolean counts(FeedbackRecord r) {
        return r != null && r.predictedProb != null && !Double.isNaN(r.predictedProb)
                && (r.memo == null || !r.memo.contains(CHECK_MEMO));
    }

    public static FeedbackAccuracy of(List<FeedbackRecord> records) {
        FeedbackAccuracy a = new FeedbackAccuracy();
        double sumProb = 0;
        int boarded = 0;
        for (FeedbackRecord r : records) {
            if (!counts(r)) continue;
            int b = bucket(r.predictedProb);
            a.buckets[b][0]++;
            if (r.boarded) {
                a.buckets[b][1]++;
                boarded++;
            }
            sumProb += r.predictedProb;
            a.total++;
        }
        if (a.total > 0) {
            a.meanPredicted = sumProb / a.total;
            a.boardedRate = (double) boarded / a.total;
        }
        return a;
    }

    /** 평균 예측과 실제 탄 비율의 차이 (%p, + = 앱이 낙관적), 기록이 없으면 null */
    public Integer gapPoints() {
        if (total == 0) return null;
        return (int) Math.round((meanPredicted - boardedRate) * 100);
    }
}
