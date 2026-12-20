package kr.ac.kookmin.seatforecast.account.feedback;

import java.io.IOException;

import retrofit2.Response;

/**
 * 둘러보기 · 로그아웃 상태의 탑승 피드백 — Authorization 헤더와 uid 없이 POST /api/v1/feedback (현장 시험 기록이 사라지지 않게).
 * 네트워크를 쓰므로 메인 스레드가 아닌 곳에서 {@link #sendNow} 를 부릅니다 (FeedbackRepository.submitAsGuest).
 *
 * <p>11/26 커밋(14d3632)에서 FeedbackRepository · GuestFeedbackTest 가 이 클래스를 쓰는데 파일이 저장소에 빠져 있어
 * 빌드가 되지 않던 것을, 그 커밋 설명과 GuestFeedbackTest 대로 다시 만든 것입니다 (14주차 D).
 */
public class GuestFeedbackSender {

    public enum Result {
        /** 서버가 받음 (2xx) */
        SENT,
        /** 서버가 로그인한 사용자만 받는 중 (401) — 휴대폰에만 저장 */
        UNAUTHORIZED,
        /** 서버가 요청 자체를 거절 (400 · 403 · 404 · 409 · 413 · 422) — 다시 보내도 같음 */
        REJECTED,
        /** 서버 꺼짐 · 연결 끊김 · 5xx 등 잠깐 실패 */
        FAILED
    }

    private final FeedbackApi api;

    public GuestFeedbackSender(FeedbackApi api) {
        this.api = api;
    }

    /** 지금 바로 보냄 (호출한 스레드에서 기다림). 넘겨받은 요청은 바꾸지 않습니다. */
    public Result sendNow(FeedbackRequest request) {
        FeedbackRequest body = new FeedbackRequest(null, request.date, request.route, request.stopId,
                request.boarded, request.predictedProb, request.memo);
        try {
            Response<FeedbackResponse> res = api.send(null, body).execute();
            return classify(res.code());
        } catch (IOException | RuntimeException e) {
            return Result.FAILED;
        }
    }

    static Result classify(int status) {
        if (status >= 200 && status < 300) return Result.SENT;
        if (status == 401) return Result.UNAUTHORIZED;
        if (FeedbackResponse.isPermanentRejection(status)) return Result.REJECTED;
        return Result.FAILED;
    }
}
