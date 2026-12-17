package kr.ac.kookmin.seatforecast.map;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 경로 선을 도로 모양으로 — 서버 지도(GET /api/v1/map)의 transfer 선은 "지나는 정류장 좌표"를 직선으로 이은 것이라
 * 정류장 사이가 멀면 도로를 벗어나 보입니다. 정류장 순서를 TMAP 경유지 길찾기(routeSequential30)에 넣어
 * 정류장 사이를 실제 도로로 잇습니다.
 *
 * <p>정류장 좌표가 도로 반대편에 있으면 길찾기가 블록을 돌아 U턴하거나, 지하철 구간은 도로로 크게 돌아갑니다.
 * 그래서 정류장 사이 구간마다 도로 길이가 직선의 {@value #MAX_RATIO}배(또는 직선 + {@value #MAX_EXTRA_KM}km)를 넘으면
 * 그 구간만 직선으로 둡니다 (서현역 → 국민대 실제 응답으로 확인: 버스 구간 대부분 1.0~1.1배, U턴 구간 2~14배).
 *
 * <p>TMAP 키는 팀 앱 매니페스트 meta-data {@code kr.ac.kookmin.seatforecast.map.TMAP_APP_KEY} (local.properties
 * 의 TMAP_APP_KEY). 키가 없거나 요청이 실패하면 지금처럼 직선으로 그립니다. 같은 정류장 순서는 기기에 저장해 다시 요청하지 않습니다.
 */
final class RoadSnap {
    private static final String TAG = "RoadSnap";
    static final String KEY_METADATA = "kr.ac.kookmin.seatforecast.map.TMAP_APP_KEY";
    static final String URL = "https://apis.openapi.sk.com/tmap/routes/routeSequential30?version=1";
    /** 한 요청의 점 수 (출발 + 경유 29 + 도착) */
    static final int CHUNK = 31;
    /** 실제 노선 선을 도로 위로 붙이기 (TMAP 도로 매칭 — 경로를 새로 찾지 않고 점마다 가까운 도로로) */
    static final String MATCH_URL = "https://apis.openapi.sk.com/tmap/road/matchToRoads?version=1";
    /** 도로 매칭 한 요청의 점 수 (matchToRoads 최대 100) */
    static final int MATCH_CHUNK = 100;
    /** 매칭한 선이 원래 선보다 이만큼 넘게 길면 (다른 길로 붙음) 그 조각은 원래 선 그대로 */
    static final double MATCH_MAX_RATIO = 1.2;
    static final double MATCH_MAX_EXTRA_KM = 0.2;
    static final double MAX_RATIO = 1.5;
    static final double MAX_EXTRA_KM = 0.3;
    /**
     * 도로 선이 정류장 직선에서 옆으로 벗어나도 되는 거리 — max({@value #MAX_SIDE_KM}km, 직선의 {@value #MAX_SIDE_RATIO}배).
     * 고속도로 경유점(반포IC → 한남IC 2.2km)에서 TMAP 이 IC 로 나가 신논현역을 돌아오는 선(1.4배라 길이로는 못 거름,
     * 옆으로 약 0.9km)을 직선으로 두려고.
     */
    static final double MAX_SIDE_KM = 0.25;
    static final double MAX_SIDE_RATIO = 0.15;
    /** 이보다 짧은 구간은 직선 그대로 (정류장 두 개가 거의 같은 곳) */
    static final double MIN_SEGMENT_KM = 0.05;

    private static final Map<String, List<RouteData.Pt>> MEMORY = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<RouteData.Pt>> eldest) {
            return size() > 32;
        }
    };

    private final String key;
    private final File cacheDir;

    RoadSnap(String key, File cacheDir) {
        this.key = key;
        this.cacheDir = cacheDir;
    }

    /** 키가 없으면 null (직선 그대로) */
    static RoadSnap from(Context context) {
        String key = readKey(context);
        if (key.isEmpty()) return null;
        File dir = new File(context.getCacheDir(), "road_snap");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new RoadSnap(key, dir);
    }

    static String readKey(Context context) {
        try {
            ApplicationInfo app = context.getPackageManager().getApplicationInfo(context.getPackageName(),
                    PackageManager.GET_META_DATA);
            int resource = app.metaData == null ? 0 : app.metaData.getInt(KEY_METADATA);
            return resource == 0 ? "" : context.getString(resource).trim();
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            return "";
        }
    }

    interface Done {
        void run(boolean changed);
    }

    /**
     * 출발지 · 도착지 모드의 경로 선을 백그라운드에서 도로 모양으로 바꿉니다 (1순위 먼저).
     * 선 하나가 끝날 때마다 onUpdate, 모두 끝나면 onDone — 둘 다 화면 스레드. 키가 없으면 false (아무것도 안 함).
     */
    static boolean snapTrip(Activity activity, RouteData data, Runnable onUpdate, Done onDone) {
        if (data == null || !data.trip) return false;
        RoadSnap snap = from(activity);
        if (snap == null) return false;
        List<RouteData.Feature> lines = data.topLines();   // 지도에 그리는 순위 선만, 1순위부터
        if (lines.isEmpty()) return false;
        new Thread(() -> {
            boolean changed = false;
            for (RouteData.Feature f : lines) {
                if (data.road.containsKey(f) || f.p().has("walk_split")) continue;
                try {
                    // 실제 노선 선(exact): 도로 매칭으로 10~20m 어긋난 점만 도로 위로 / 정류장만 이은 선: 경로 찾기 + 검사
                    data.road.put(f, f.p().optBoolean("exact") ? snap.match(f.pts()) : snap.snap(f.pts()));
                    changed = true;
                    activity.runOnUiThread(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) onUpdate.run();
                    });
                } catch (Exception e) {
                    Log.w(TAG, "도로 모양으로 바꾸지 못해 직선으로 둠: " + e.getMessage());
                }
            }
            final boolean any = changed;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) onDone.run(any);
            });
        }, "road-snap").start();
        return true;
    }

    /**
     * 실제 노선 선 → 도로 위 선 (TMAP matchToRoads). ODsay 선은 점 사이가 100m 넘게 비어 굽은 길을 가로지르고
     * 도로에서 10~20m 어긋나 보임 — 점마다 가까운 도로로 붙이고 도로 굽은 점을 채움. 승용차 경로를 찾지 않아 돌아가지 않음.
     * 조각마다 매칭 선이 원래보다 많이 길면 그 조각은 원래 선. 저장된 것이 있으면 요청하지 않음.
     */
    List<RouteData.Pt> match(List<RouteData.Pt> line) throws IOException, JSONException {
        if (line.size() < 2) return line;
        String id = "m" + cacheKey(line);
        synchronized (MEMORY) {
            List<RouteData.Pt> hit = MEMORY.get(id);
            if (hit != null) return hit;
        }
        File file = new File(cacheDir, id + ".json");
        List<RouteData.Pt> out = null;
        if (file.exists()) {
            try (InputStream in = new FileInputStream(file)) {
                out = parsePoints(new JSONArray(read(in)));
            } catch (IOException | JSONException e) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        if (out == null) {
            out = new ArrayList<>();
            for (int start = 0; start < line.size() - 1; ) {
                int end = Math.min(start + MATCH_CHUNK - 1, line.size() - 1);
                List<RouteData.Pt> src = line.subList(start, end + 1);
                List<RouteData.Pt> got = matched(postForm(MATCH_URL, matchForm(src)), src);
                append(out, matchPlausible(src, got) ? got : src);
                start = end;
            }
            try (OutputStream o = new FileOutputStream(file)) {
                o.write(toJson(out).toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // 저장 못 해도 이번에는 그림
            }
        }
        synchronized (MEMORY) {
            MEMORY.put(id, out);
        }
        return out;
    }

    private static void append(List<RouteData.Pt> out, List<RouteData.Pt> part) {
        for (RouteData.Pt p : part) if (out.isEmpty() || !out.get(out.size() - 1).equals(p)) out.add(p);
    }

    /** 정류장 순서 → 도로 모양 선 (저장된 것이 있으면 요청하지 않음) */
    List<RouteData.Pt> snap(List<RouteData.Pt> stops) throws IOException, JSONException {
        if (stops.size() < 2) return stops;
        String id = cacheKey(stops);
        synchronized (MEMORY) {
            List<RouteData.Pt> hit = MEMORY.get(id);
            if (hit != null) return hit;
        }
        File file = new File(cacheDir, id + ".json");
        List<RouteData.Pt> out = null;
        if (file.exists()) {
            try (InputStream in = new FileInputStream(file)) {
                out = parsePoints(new JSONArray(read(in)));
            } catch (IOException | JSONException e) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        if (out == null) {
            List<List<RouteData.Pt>> segments = new ArrayList<>();
            for (int start = 0; start < stops.size() - 1; ) {
                int end = Math.min(start + CHUNK - 1, stops.size() - 1);
                List<List<RouteData.Pt>> got = segments(post(body(stops.subList(start, end + 1))));
                if (got.size() != end - start) throw new JSONException("구간 수가 다름: " + got.size() + " / " + (end - start));
                segments.addAll(got);
                start = end;
            }
            out = merge(stops, segments);
            try (OutputStream o = new FileOutputStream(file)) {
                o.write(toJson(out).toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // 저장 못 해도 이번에는 그림
            }
        }
        synchronized (MEMORY) {
            MEMORY.put(id, out);
        }
        return out;
    }

    // ── 순수 함수 (단위 테스트) ──

    /** matchToRoads 요청 본문 (form) — coords=경도,위도|경도,위도… */
    static String matchForm(List<RouteData.Pt> chunk) {
        StringBuilder sb = new StringBuilder("responseType=1&coords=");
        for (int i = 0; i < chunk.size(); i++) {
            if (i > 0) sb.append("%7C");   // |
            sb.append(fmt(chunk.get(i).lon())).append("%2C").append(fmt(chunk.get(i).lat()));
        }
        return sb.toString();
    }

    /**
     * 버스가 다니지 않는 도로 (TMAP roadCategory) — 9 이면도로, 11 · 12 단지 안 길.
     * 평창동 주민센터 앞에서 1711 선이 큰길 옆 이면도로 · 단지 길로 붙어 옆길로 샜다 돌아오던 것.
     */
    static boolean minorRoad(int category) {
        return category == 9 || category == 11 || category == 12;
    }

    /**
     * matchToRoads 응답 → 도로 위 선 (matchedLocation 차례로, 같은 점은 한 번).
     * 이면도로 · 단지 길로 붙은 부분은 버리고 그 사이는 원래 노선 선 점(src)으로 — 앞뒤 큰길 기준점(sourceIndex) 사이.
     */
    static List<RouteData.Pt> matched(JSONObject response, List<RouteData.Pt> src) throws JSONException {
        JSONArray pts = response.getJSONObject("resultData").getJSONArray("matchedPoints");
        int n = pts.length();
        RouteData.Pt[] at = new RouteData.Pt[n];
        int[] cat = new int[n], idx = new int[n];
        for (int i = 0; i < n; i++) {
            JSONObject x = pts.getJSONObject(i), loc = x.getJSONObject("matchedLocation");
            at[i] = new RouteData.Pt(loc.getDouble("longitude"), loc.getDouble("latitude"));
            cat[i] = x.optInt("roadCategory", 0);
            idx[i] = x.has("sourceIndex") ? x.getInt("sourceIndex") : -1;
        }
        List<RouteData.Pt> out = new ArrayList<>();
        int lastGood = -1;   // 마지막으로 큰길에 붙은 원래 점 번호
        for (int i = 0; i < n; ) {
            if (!minorRoad(cat[i])) {
                if (idx[i] >= 0) lastGood = idx[i];
                addPoint(out, at[i++]);
                continue;
            }
            int j = i;
            while (j < n && minorRoad(cat[j])) j++;
            int next = src.size();   // 그 뒤 처음으로 큰길에 붙은 원래 점 번호
            for (int k = j; k < n; k++) {
                if (idx[k] >= 0 && !minorRoad(cat[k])) {
                    next = idx[k];
                    break;
                }
            }
            for (int k = lastGood + 1; k < next && k < src.size(); k++) addPoint(out, src.get(k));
            lastGood = Math.max(lastGood, next - 1);
            i = j;
        }
        return out;
    }

    private static void addPoint(List<RouteData.Pt> out, RouteData.Pt p) {
        if (out.isEmpty() || !out.get(out.size() - 1).equals(p)) out.add(p);
    }

    /** 매칭 선이 원래 선과 길이가 비슷할 때만 (다른 도로로 붙어 돌아가면 원래 선) */
    static boolean matchPlausible(List<RouteData.Pt> src, List<RouteData.Pt> got) {
        if (got == null || got.size() < 2) return false;
        double a = length(src), b = length(got);
        return b <= Math.max(a * MATCH_MAX_RATIO, a + MATCH_MAX_EXTRA_KM);
    }

    /** TMAP routeSequential30 요청 본문 — 좌표는 WGS84 (경도 x, 위도 y) */
    static JSONObject body(List<RouteData.Pt> chunk) throws JSONException {
        RouteData.Pt s = chunk.get(0), e = chunk.get(chunk.size() - 1);
        JSONObject b = new JSONObject()
                .put("reqCoordType", "WGS84GEO").put("resCoordType", "WGS84GEO")
                .put("startName", "출발").put("startX", fmt(s.lon())).put("startY", fmt(s.lat()))
                .put("startTime", "202601010800")
                .put("endName", "도착").put("endX", fmt(e.lon())).put("endY", fmt(e.lat()))
                .put("searchOption", "0");
        JSONArray via = new JSONArray();
        for (int i = 1; i < chunk.size() - 1; i++) {
            RouteData.Pt p = chunk.get(i);
            via.put(new JSONObject().put("viaPointId", "v" + i).put("viaPointName", "v" + i)
                    .put("viaX", fmt(p.lon())).put("viaY", fmt(p.lat())));
        }
        return b.put("viaPoints", via);
    }

    /**
     * 응답 features → 구간별 선. 순서는 [Point 출발, Point 경유1, Line(출발→경유1), Point 경유2, Line(경유1→경유2), …]
     * — 점(Point) 다음에 오는 선(LineString)들이 그 점까지의 구간입니다.
     */
    static List<List<RouteData.Pt>> segments(JSONObject response) throws JSONException {
        JSONArray features = response.getJSONArray("features");
        List<List<RouteData.Pt>> out = new ArrayList<>();
        List<RouteData.Pt> cur = null;
        boolean first = true;
        for (int i = 0; i < features.length(); i++) {
            JSONObject geometry = features.getJSONObject(i).getJSONObject("geometry");
            String type = geometry.getString("type");
            if ("Point".equals(type)) {
                if (first) {
                    first = false;   // 출발점 — 아직 구간 없음
                    continue;
                }
                if (cur != null) out.add(cur);
                cur = new ArrayList<>();
            } else if ("LineString".equals(type)) {
                if (cur == null) cur = new ArrayList<>();
                JSONArray coords = geometry.getJSONArray("coordinates");
                for (int j = 0; j < coords.length(); j++) {
                    RouteData.Pt p = RouteData.Pt.parse(coords.getJSONArray(j));
                    if (cur.isEmpty() || !cur.get(cur.size() - 1).equals(p)) cur.add(p);
                }
            }
        }
        if (cur != null) out.add(cur);
        return out;
    }

    /** 구간마다 도로 선이 그럴듯하면 쓰고, 많이 돌아가면(U턴 · 지하철) 직선 — 정류장 점은 항상 지남 */
    static List<RouteData.Pt> merge(List<RouteData.Pt> stops, List<List<RouteData.Pt>> segments) {
        if (segments.size() != stops.size() - 1) return stops;
        List<RouteData.Pt> out = new ArrayList<>();
        out.add(stops.get(0));
        for (int i = 0; i < segments.size(); i++) {
            RouteData.Pt a = stops.get(i), b = stops.get(i + 1);
            List<RouteData.Pt> road = segments.get(i);
            if (plausible(a, b, road)) {
                for (RouteData.Pt p : road) add(out, p);
            }
            add(out, b);
        }
        return out;
    }

    static boolean plausible(RouteData.Pt a, RouteData.Pt b, List<RouteData.Pt> road) {
        double straight = km(a, b);
        if (road == null || road.size() < 2 || straight < MIN_SEGMENT_KM) return false;
        double length = km(a, road.get(0)) + length(road) + km(road.get(road.size() - 1), b);
        if (length > Math.max(straight * MAX_RATIO, straight + MAX_EXTRA_KM)) return false;
        double side = Math.max(MAX_SIDE_KM, straight * MAX_SIDE_RATIO);
        for (RouteData.Pt p : road) if (sideKm(a, b, p) > side) return false;
        return true;
    }

    /** 점 p 와 선분 a–b 사이 km (평면 근사) */
    static double sideKm(RouteData.Pt a, RouteData.Pt b, RouteData.Pt p) {
        double k = 111.32 * Math.cos(Math.toRadians((a.lat() + b.lat()) / 2));
        double bx = (b.lon() - a.lon()) * k, by = (b.lat() - a.lat()) * 110.57;
        double px = (p.lon() - a.lon()) * k, py = (p.lat() - a.lat()) * 110.57;
        double len2 = bx * bx + by * by;
        double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, (px * bx + py * by) / len2));
        return Math.hypot(px - t * bx, py - t * by);
    }

    static double length(List<RouteData.Pt> line) {
        double sum = 0;
        for (int i = 1; i < line.size(); i++) sum += km(line.get(i - 1), line.get(i));
        return sum;
    }

    /** 두 점 사이 km (짧은 거리라 평면 근사, 위도 37° 기준 경도 1° ≈ 88.8km) */
    static double km(RouteData.Pt a, RouteData.Pt b) {
        double dx = (a.lon() - b.lon()) * 111.32 * Math.cos(Math.toRadians((a.lat() + b.lat()) / 2));
        double dy = (a.lat() - b.lat()) * 110.57;
        return Math.sqrt(dx * dx + dy * dy);
    }

    static String cacheKey(List<RouteData.Pt> stops) {
        StringBuilder sb = new StringBuilder("v3");   // v3: 도로 매칭에서 이면도로 · 단지 길 뺌   // v2: 옆으로 벗어난 구간도 직선 (예전 저장분은 다시 계산)
        for (RouteData.Pt p : stops) sb.append(String.format(Locale.US, "|%.5f,%.5f", p.lon(), p.lat()));
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte x : hash) hex.append(String.format(Locale.US, "%02x", x));
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(sb.toString().hashCode());
        }
    }

    // ── 내부 ──

    private static void add(List<RouteData.Pt> out, RouteData.Pt p) {
        if (out.isEmpty() || !out.get(out.size() - 1).equals(p)) out.add(p);
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.6f", v);
    }

    private JSONObject postForm(String url, String form) throws IOException, JSONException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(10_000);
        con.setReadTimeout(20_000);
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("appKey", key);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        con.setRequestProperty("Accept", "application/json");
        try {
            try (OutputStream o = con.getOutputStream()) {
                o.write(form.getBytes(StandardCharsets.UTF_8));
            }
            int code = con.getResponseCode();
            if (code / 100 != 2) throw new IOException("TMAP 도로 매칭 응답 " + code);
            try (InputStream in = con.getInputStream()) {
                return new JSONObject(read(in));
            }
        } finally {
            con.disconnect();
        }
    }

    private JSONObject post(JSONObject body) throws IOException, JSONException {
        HttpURLConnection con = (HttpURLConnection) new URL(URL).openConnection();
        con.setConnectTimeout(10_000);
        con.setReadTimeout(20_000);
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("appKey", key);
        con.setRequestProperty("Content-Type", "application/json");
        con.setRequestProperty("Accept", "application/json");
        try {
            try (OutputStream o = con.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = con.getResponseCode();
            if (code / 100 != 2) throw new IOException("TMAP 응답 " + code);
            try (InputStream in = con.getInputStream()) {
                return new JSONObject(read(in));
            }
        } finally {
            con.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    static JSONArray toJson(List<RouteData.Pt> points) throws JSONException {
        JSONArray a = new JSONArray();
        for (RouteData.Pt p : points) a.put(new JSONArray().put(p.lon()).put(p.lat()));
        return a;
    }

    static List<RouteData.Pt> parsePoints(JSONArray a) throws JSONException {
        List<RouteData.Pt> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(RouteData.Pt.parse(a.getJSONArray(i)));
        return out;
    }
}
