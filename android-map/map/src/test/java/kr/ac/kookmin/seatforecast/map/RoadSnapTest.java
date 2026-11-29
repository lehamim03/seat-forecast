package kr.ac.kookmin.seatforecast.map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 경로 선을 도로 모양으로 (RoadSnap) — TMAP 응답 나누기, U턴 · 지하철 구간은 직선, 요청 본문 */
public class RoadSnapTest {

    private static RouteData.Pt pt(double lon, double lat) {
        return new RouteData.Pt(lon, lat);
    }

    private static JSONObject point() throws Exception {
        return new JSONObject().put("type", "Feature")
                .put("geometry", new JSONObject().put("type", "Point").put("coordinates", new JSONArray("[127.0,37.0]")));
    }

    private static JSONObject line(double[][] coords) throws Exception {
        JSONArray c = new JSONArray();
        for (double[] p : coords) c.put(new JSONArray().put(p[0]).put(p[1]));
        return new JSONObject().put("type", "Feature")
                .put("geometry", new JSONObject().put("type", "LineString").put("coordinates", c));
    }

    /** TMAP routeSequential30 순서: Point 출발, Point 경유1, Line(출발→경유1), Point 도착, Line(경유1→도착) */
    @Test
    public void splitsResponseIntoSegmentsAfterEachPoint() throws Exception {
        JSONObject res = new JSONObject().put("features", new JSONArray()
                .put(point())
                .put(point())
                .put(line(new double[][]{{127.0, 37.0}, {127.001, 37.0}}))
                .put(line(new double[][]{{127.001, 37.0}, {127.002, 37.0}}))
                .put(point())
                .put(line(new double[][]{{127.002, 37.0}, {127.003, 37.001}})));
        List<List<RouteData.Pt>> segs = RoadSnap.segments(res);
        assertEquals(2, segs.size());
        // 한 구간이 선 여러 개로 와도 이어 붙이고, 겹치는 점은 한 번만
        assertEquals(Arrays.asList(pt(127.0, 37.0), pt(127.001, 37.0), pt(127.002, 37.0)), segs.get(0));
        assertEquals(2, segs.get(1).size());
    }

    @Test
    public void keepsRoadSegmentThatFollowsStraightLine() {
        RouteData.Pt a = pt(127.000, 37.000), b = pt(127.010, 37.000);   // 약 0.89km
        // 도로가 살짝 휘어 있음 (직선의 1.1배 정도)
        List<RouteData.Pt> road = Arrays.asList(a, pt(127.005, 37.002), b);
        List<RouteData.Pt> out = RoadSnap.merge(Arrays.asList(a, b), List.of(road));
        assertEquals(3, out.size());
        assertEquals(pt(127.005, 37.002), out.get(1));
    }

    /** 정류장이 도로 반대편이라 블록을 돌아 U턴하는 구간 → 직선 */
    @Test
    public void replacesUturnLoopWithStraightSegment() {
        RouteData.Pt a = pt(127.000, 37.000), b = pt(127.003, 37.000);   // 약 0.27km
        List<RouteData.Pt> loop = Arrays.asList(a, pt(127.010, 37.000), pt(127.010, 37.006),
                pt(127.003, 37.006), b);   // 약 2km 돌아감
        List<RouteData.Pt> out = RoadSnap.merge(Arrays.asList(a, b), List.of(loop));
        assertEquals(Arrays.asList(a, b), out);
    }

    /** 고속도로 경유점 반포IC → 한남IC: TMAP 이 IC 로 나가 신논현역으로 돌아옴 (길이 1.4배, 옆으로 약 0.9km) → 직선 */
    @Test
    public void replacesSidewaysDetourOffHighway() {
        RouteData.Pt banpo = pt(127.01887, 37.50285), hannam = pt(127.01758, 37.52248);
        List<RouteData.Pt> detour = Arrays.asList(banpo, pt(127.0215, 37.5040), pt(127.0260, 37.5080),
                pt(127.0230, 37.5190), hannam);
        assertTrue(RoadSnap.length(detour) < RoadSnap.km(banpo, hannam) * RoadSnap.MAX_RATIO);   // 길이로는 통과
        assertEquals(Arrays.asList(banpo, hannam), RoadSnap.merge(Arrays.asList(banpo, hannam), List.of(detour)));
        // 고속도로를 따라 살짝 휜 선은 그대로
        List<RouteData.Pt> highway = Arrays.asList(banpo, pt(127.0195, 37.5120), hannam);
        assertEquals(3, RoadSnap.merge(Arrays.asList(banpo, hannam), List.of(highway)).size());
    }

    /** 실제 노선 선(exact) 도로 매칭 — 요청 본문 · 응답(matchedLocation 차례) · 길이 검사 */
    @Test
    public void roadMatchingFormResponseAndGuard() throws Exception {
        List<RouteData.Pt> src = Arrays.asList(pt(126.96212, 37.59831), pt(126.96187, 37.59844));
        assertEquals("responseType=1&coords=126.962120%2C37.598310%7C126.961870%2C37.598440", RoadSnap.matchForm(src));
        JSONObject res = new JSONObject("{\"resultData\":{\"matchedPoints\":["
                + "{\"matchedLocation\":{\"latitude\":37.59818,\"longitude\":126.96204},\"sourceIndex\":0},"
                + "{\"matchedLocation\":{\"latitude\":37.5984,\"longitude\":126.96167}},"
                + "{\"matchedLocation\":{\"latitude\":37.5984,\"longitude\":126.96167}},"
                + "{\"matchedLocation\":{\"latitude\":37.59832,\"longitude\":126.9618},\"sourceIndex\":1}]}}");
        List<RouteData.Pt> got = RoadSnap.matched(res, src);
        assertEquals(Arrays.asList(pt(126.96204, 37.59818), pt(126.96167, 37.5984), pt(126.9618, 37.59832)), got);
        assertTrue(RoadSnap.matchPlausible(src, got));
        // 다른 길로 붙어 1km 넘게 돌아간 매칭은 버림
        List<RouteData.Pt> far = Arrays.asList(src.get(0), pt(126.975, 37.598), src.get(1));
        assertFalse(RoadSnap.matchPlausible(src, far));
    }

    /** 평창동 주민센터: 매칭이 이면도로(9) · 단지 길(12)로 샌 부분은 원래 노선 점으로 */
    @Test
    public void roadMatchingSkipsBackStreets() throws Exception {
        List<RouteData.Pt> src = Arrays.asList(pt(126.968, 37.6059), pt(126.9700, 37.6065), pt(126.9715, 37.6069),
                pt(126.9729, 37.6082));
        JSONObject res = new JSONObject("{\"resultData\":{\"matchedPoints\":["
                + "{\"matchedLocation\":{\"latitude\":37.6060,\"longitude\":126.9680},\"sourceIndex\":0,\"roadCategory\":6},"
                + "{\"matchedLocation\":{\"latitude\":37.6063,\"longitude\":126.9693},\"roadCategory\":12},"
                + "{\"matchedLocation\":{\"latitude\":37.6065,\"longitude\":126.9701},\"sourceIndex\":1,\"roadCategory\":12},"
                + "{\"matchedLocation\":{\"latitude\":37.6069,\"longitude\":126.9715},\"sourceIndex\":2,\"roadCategory\":9},"
                + "{\"matchedLocation\":{\"latitude\":37.6075,\"longitude\":126.9722},\"roadCategory\":6},"
                + "{\"matchedLocation\":{\"latitude\":37.6082,\"longitude\":126.9729},\"sourceIndex\":3,\"roadCategory\":6}]}}");
        assertEquals(Arrays.asList(pt(126.968, 37.606), src.get(1), src.get(2), pt(126.9722, 37.6075), pt(126.9729, 37.6082)),
                RoadSnap.matched(res, src));
    }

    @Test
    public void mixedSegmentsAlwaysPassThroughStops() {
        RouteData.Pt a = pt(127.000, 37.000), b = pt(127.010, 37.000), c = pt(127.013, 37.000);
        List<RouteData.Pt> good = Arrays.asList(a, pt(127.005, 37.001), b);
        List<RouteData.Pt> loop = Arrays.asList(b, pt(127.03, 37.0), pt(127.03, 37.01), c);
        List<RouteData.Pt> out = RoadSnap.merge(Arrays.asList(a, b, c), Arrays.asList(good, loop));
        assertEquals(Arrays.asList(a, pt(127.005, 37.001), b, c), out);
    }

    @Test
    public void segmentCountMismatchKeepsStops() {
        List<RouteData.Pt> stops = Arrays.asList(pt(127.0, 37.0), pt(127.01, 37.0), pt(127.02, 37.0));
        assertEquals(stops, RoadSnap.merge(stops, List.of(new ArrayList<>())));
    }

    @Test
    public void requestBodyHasStartViaEnd() throws Exception {
        List<RouteData.Pt> chunk = Arrays.asList(pt(127.1233, 37.385), pt(127.1, 37.4), pt(127.05, 37.45),
                pt(126.9952, 37.611));
        JSONObject b = RoadSnap.body(chunk);
        assertEquals("WGS84GEO", b.getString("reqCoordType"));
        assertEquals("WGS84GEO", b.getString("resCoordType"));
        assertEquals("127.123300", b.getString("startX"));
        assertEquals("37.385000", b.getString("startY"));
        assertEquals("126.995200", b.getString("endX"));
        assertEquals(2, b.getJSONArray("viaPoints").length());
        assertEquals("127.100000", b.getJSONArray("viaPoints").getJSONObject(0).getString("viaX"));
    }

    @Test
    public void cacheKeyDependsOnStops() {
        List<RouteData.Pt> a = Arrays.asList(pt(127.0, 37.0), pt(127.01, 37.0));
        List<RouteData.Pt> b = Arrays.asList(pt(127.0, 37.0), pt(127.02, 37.0));
        assertEquals(RoadSnap.cacheKey(a), RoadSnap.cacheKey(new ArrayList<>(a)));
        assertNotEquals(RoadSnap.cacheKey(a), RoadSnap.cacheKey(b));
    }

    @Test
    public void kmIsAboutRight() {
        // 위도 37° 에서 경도 0.01° ≈ 0.89km
        assertEquals(0.889, RoadSnap.km(pt(127.0, 37.0), pt(127.01, 37.0)), 0.01);
        assertFalse(RoadSnap.plausible(pt(127.0, 37.0), pt(127.0001, 37.0),
                Arrays.asList(pt(127.0, 37.0), pt(127.0001, 37.0))));   // 너무 짧은 구간은 직선
        assertTrue(RoadSnap.plausible(pt(127.0, 37.0), pt(127.01, 37.0),
                Arrays.asList(pt(127.0, 37.0), pt(127.01, 37.0))));
    }
}
