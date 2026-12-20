package kr.ac.kookmin.seatforecast.map;

import android.app.Activity;
import android.content.Context;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/**
 * 경로·추천 데이터를 읽는다. 하나의 환승 경로는 여러 개의 선으로 나뉠 수 있다.
 * 13주차: {@link MapServer} 주소가 있으면 예측 서버에서, 없으면 assets 의 예시 JSON 에서 읽는다.
 */
final class RouteData {
  interface Result<T> {
    void accept(T value);
  }

  static JSONObject asset(Context c, String name) throws Exception {
    try (InputStream in = c.getAssets().open(name)) {
      return new JSONObject(read(in));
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

  /** 서버 오류 — message 는 화면에 그대로 보여 줘도 되는 문장 (docs/api.md 공통 규칙) */
  static final class ServerError extends IOException {
    final int status;
    final String code;

    ServerError(int status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  /** 오류 응답 {"error": {"code", "message"}} → 화면 문장. message 가 없으면 상태 코드로 만든 문장 */
  static ServerError errorOf(int status, String body) {
    String code = null, message = null;
    try {
      JSONObject error = new JSONObject(body).optJSONObject("error");
      if (error != null) {
        code = error.optString("code", null);
        message = error.optString("message", null);
      }
    } catch (JSONException | RuntimeException ignored) {
      // HTML 오류 페이지 등
    }
    if (message == null || message.trim().isEmpty()) {
      message = status == 401 ? "로그인이 필요합니다."
          : status >= 500 ? "경로 서버에 문제가 있어요. 잠시 후 다시 시도해 주세요. (" + status + ")"
          : "경로 정보를 불러오지 못했습니다. (" + status + ")";
    }
    return new ServerError(status, code, message);
  }

  /** 서버 GET → JSON (서버가 처음 계산할 때 수십 초 걸릴 수 있어 넉넉히 기다림) */
  static JSONObject http(String url) throws Exception {
    HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
    con.setConnectTimeout(10_000);
    con.setReadTimeout(60_000);
    con.setRequestProperty("Accept", "application/json");
    try {
      int code;
      try {
        code = con.getResponseCode();
      } catch (IOException e) {
        throw new IOException("서버에 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.", e);
      }
      if (code / 100 != 2) {
        InputStream err = con.getErrorStream();
        throw errorOf(code, err == null ? "" : read(err));
      }
      try (InputStream in = con.getInputStream()) {
        return new JSONObject(read(in));
      }
    } finally {
      con.disconnect();
    }
  }

  /**
   * 백그라운드에서 읽고 화면 스레드로 결과를 돌려준다 (화면이 닫혔으면 버림).
   * 서버 주소가 있으면 from_* · to_* 로 서버에서 — 실패하면 (503 route_unavailable 등) 서버 문장 그대로 fail.
   * 현장 시험에서 다른 지역 예시 경로가 진짜처럼 보이지 않도록 서버 모드에서는 예시로 바꾸지 않음.
   * 서버 주소가 없으면 (시연 앱) 예시 JSON.
   */
  static void load(Activity a, Place from, Place to, Result<RouteData> ok, Result<Exception> fail) {
    load(a, from, to, false, ok, fail);
  }

  static void load(Activity a, Place from, Place to, boolean seoul, Result<RouteData> ok, Result<Exception> fail) {
    Context app = a.getApplicationContext();
    new Thread(() -> {
      RouteData data = null;
      Exception error = null;
      try {
        if (MapServer.isLive()) {
          if (seoul) {
            JSONObject choices = http(MapServer.url("api/v1/route-choices", null, null)).put("live", true);
            JSONObject geo = new JSONObject().put("type", "FeatureCollection").put("features", new JSONArray());
            if (!allChoicesHaveSections(choices)) {
              try { geo = http(MapServer.url("api/v1/map", null, null)); } catch (java.io.IOException ignored) {}
              try { addSeoulSegments(geo, http(MapServer.url("api/v1/map", from, to))); } catch (java.io.IOException ignored) {}
            }
            data = new RouteData(geo, choices, null);
          } else data = new RouteData(http(MapServer.url("api/v1/map", from, to)),
              http(MapServer.url("api/v1/route-choices", from, to)).put("live", true),
              http(MapServer.url("api/v1/recommendations", from, to)));
        } else {
          data = new RouteData(app);
        }
      } catch (Exception e) {
        error = e;
      }
      final RouteData d = data;
      final Exception e = error;
      a.runOnUiThread(() -> {
        if (a.isFinishing() || a.isDestroyed()) return;
        if (d != null) ok.accept(d);
        else fail.accept(e);
      });
    }, "route-data").start();
  }

  // 전체 여정의 검증된 경계 이후 구간만 동일한 서울 하차·환승 조합에 재사용한다.
  static void addSeoulSegments(JSONObject seoul, JSONObject trip) throws JSONException {
    JSONArray out = seoul.getJSONArray("features"), source = trip.getJSONArray("features");
    for (int i = 0; i < source.length(); i++) {
      JSONObject f = source.getJSONObject(i), p = f.getJSONObject("properties");
      if (!"transfer".equals(p.optString("kind")) || !p.optBoolean("exact")) continue;
      JSONArray points = f.getJSONObject("geometry").getJSONArray("coordinates");
      String[] legs = p.optString("summary").split(" → ", 2);
      int split = p.optInt("walk_split", -1);
      if (legs.length != 2 || split < 2 || split > points.length() - 2) continue;
      int arrow = legs[0].indexOf('→');
      if (arrow < 0 || !legs[0].endsWith(")")) continue;
      String key = legs[0].substring(arrow + 1, legs[0].length() - 1) + " 하차 → " + legs[1];
      boolean exists = false;
      for (int j = 0; j < out.length(); j++) {
        JSONObject other = out.getJSONObject(j).getJSONObject("properties");
        if (p.optString("route").equals(other.optString("route")) && key.equals(other.optString("summary"))) exists = true;
      }
      if (exists) continue;
      for (String section : new String[]{"transfer_walk", "transfer", "arrival_walk"}) {
        for (int j = 0; j < source.length(); j++) {
          JSONObject item = source.getJSONObject(j), meta = item.getJSONObject("properties");
          if (!section.equals(meta.optString("kind")) || !p.optString("route").equals(meta.optString("route"))
                  || !p.optString("summary").equals(meta.optString("summary"))) continue;
          JSONObject geometry = item.getJSONObject("geometry");
          if ("transfer".equals(section)) {
            JSONArray ride = new JSONArray();
            for (int n = split; n < points.length(); n++) ride.put(points.get(n));
            geometry = new JSONObject().put("type","LineString").put("coordinates",ride);
          }
          out.put(new JSONObject().put("type","Feature").put("geometry",geometry).put("properties",
                  new JSONObject().put("kind",section).put("route",p.getString("route")).put("summary",key).put("exact",true)));
        }
      }
    }
  }

  static boolean allChoicesHaveSections(JSONObject routes) throws JSONException {
    JSONArray groups = routes.getJSONArray("routes");
    for (int i = 0; i < groups.length(); i++) {
      JSONArray choices = groups.getJSONObject(i).getJSONArray("choices");
      for (int j = 0; j < choices.length(); j++) {
        JSONArray sections = choices.getJSONObject(j).optJSONArray("sections");
        if (sections == null || sections.length() == 0) return false;
      }
    }
    return true;
  }

  record Section(String mode, String start, String end, String line, List<Pt> points) {
    static List<Section> read(JSONArray sections) throws JSONException {
      List<Section> result = new ArrayList<>();
      for (int i = 0; sections != null && i < sections.length(); i++) {
        JSONObject s = sections.getJSONObject(i);
        JSONArray coords = s.getJSONArray("points");
        if (coords.length() < 2) return java.util.Collections.emptyList();
        List<Pt> points = new ArrayList<>();
        for (int j = 0; j < coords.length(); j++) points.add(Pt.parse(coords.getJSONArray(j)));
        result.add(new Section(s.getString("mode"), s.getString("from"), s.getString("to"), s.optString("line"), points));
      }
      return result;
    }
  }

  record Pt(double lon, double lat) {
    static Pt parse(JSONArray a) throws JSONException {
      double x = a.getDouble(0), y = a.getDouble(1);
      if (!(Math.abs(x) <= 180 && Math.abs(y) <= 90)) throw new JSONException("invalid coordinate");
      return new Pt(x, y);
    }
  }

  record Feature(String kind, JSONObject p, List<Pt> pts) {
    String value(String key) {
      return p.optString(key, "");
    }

  }

  record Choice(String from, String summary, int minutes, int transfers, int walk, String tags, Pt alight, List<Section> sections) {
    String key() {
      return from + " 하차 → " + summary;
    }
  }

  final List<Feature> features = new ArrayList<>();
  final Map<String, List<Choice>> choices = new LinkedHashMap<>();
  final List<JSONObject> ranking = new ArrayList<>();
  final JSONObject usual, alternative;
  final JSONObject geo;
  final boolean live;
  /** 출발지 · 도착지 모드 응답인지 (my_route 가 null) — 카드 이름 · 경로 이름이 달라짐 */
  final boolean trip;
  /** 서버 대신 예시를 보여 주는 이유 (서버에 연결하지 못함), 아니면 null */
  String fallback;
  /** route_source=saved_nearby — ODsay 를 못 써서 근처 저장 경로 기준 ("근처 저장 경로 기준" 표시) */
  final boolean savedNearby;
  final JSONObject baseline;
  /** 도로 모양으로 바꾼 경로 선 (RoadSnap) — 없으면 정류장 직선 */
  final Map<Feature, List<Pt>> road = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
  final String time;

  RouteData(Context c) throws Exception {
    this(asset(c, "map.geojson"), asset(c, "route_choices.json"), asset(c, "recommendations.json"));
  }

  RouteData(JSONObject geo, JSONObject routes, JSONObject rec) throws JSONException {
    if (!"FeatureCollection".equals(geo.optString("type")))
      throw new JSONException("expected FeatureCollection");
    this.geo = geo;
    this.live = routes.optBoolean("live");
    JSONArray fs = geo.getJSONArray("features");
    for (int i = 0; i < fs.length(); i++) {
      JSONObject f = fs.getJSONObject(i),
          p = f.getJSONObject("properties"),
          g = f.getJSONObject("geometry");
      String type = g.getString("type");
      JSONArray coords = g.getJSONArray("coordinates");
      List<Pt> points = new ArrayList<>();
      if (type.equals("Point")) points.add(Pt.parse(coords));
      else if (type.equals("LineString") && coords.length() >= 2)
        for (int j = 0; j < coords.length(); j++) points.add(Pt.parse(coords.getJSONArray(j)));
      else continue;
      features.add(new Feature(p.optString("kind"), p, points));
    }
    JSONArray rs = routes.getJSONArray("routes");
    for (int i = 0; i < rs.length(); i++) {
      JSONObject r = rs.getJSONObject(i);
      List<Choice> list = new ArrayList<>();
      JSONArray cs = r.getJSONArray("choices");
      for (int j = 0; j < cs.length(); j++) {
        JSONObject x = cs.getJSONObject(j);
        JSONArray t = x.optJSONArray("tags");
        List<String> labels = new ArrayList<>();
        for (int k = 0; t != null && k < t.length(); k++) labels.add(t.getString(k));
        list.add(
            new Choice(
                x.getString("from"),
                x.getString("transfer"),
                x.getInt("minutes"),
                x.getInt("transfers"),
                x.getInt("walk"),
                String.join(" · ", labels), x.optJSONArray("alight_location") == null
                    ? null : Pt.parse(x.getJSONArray("alight_location")), Section.read(x.optJSONArray("sections"))));
      }
      if (!list.isEmpty()) choices.put(r.getString("route"), list);
    }
    boolean choicesOnly = rec == null;
    if (choicesOnly) rec = new JSONObject();
    JSONArray rank = choicesOnly ? new JSONArray() : rec.getJSONArray("ranking");
    JSONObject u = null, a = null;
    JSONObject suggested = rec.optJSONObject("recommendation");
    if (suggested == null) suggested = new JSONObject();
    trip = !choicesOnly && (rec.isNull("my_route") || rec.optString("my_route").isEmpty());
    JSONObject home = rec.optJSONObject("home_stop");
    for (int i = 0; i < rank.length(); i++) {
      JSONObject x = rank.getJSONObject(i);
      if (x.optBoolean("skipped")) continue;
      ranking.add(x);
      JSONObject stop = x.optJSONObject("stop");
      String stopId = stop == null ? "" : stop.optString("id");
      String stopName = stop == null ? "" : stop.optString("name");
      if (!trip && x.optString("route").equals(rec.optString("my_route"))
          && home != null && stopId.equals(home.optString("id"))) u = x;
      if (a == null && x.optString("route").equals(suggested.optString("route"))
          && stopName.equals(suggested.optString("stop_name"))) a = x;
    }
    if (trip) {
      // 출발지 · 도착지 모드: 평소 경로가 없으므로 추천이 아닌 가장 빠른 후보를 '다음 후보'로 비교
      for (JSONObject x : ranking) {
        if (x != a) {
          u = x;
          break;
        }
      }
    }
    JSONObject normal = null;
    if ("measured".equals(rec.optString("route_source"))) {
      for (JSONObject o : ranking) if ("기다리기".equals(o.optString("kind"))) { normal = o; break; }
    }
    baseline = normal;
    usual = u;
    alternative = a;
    savedNearby = "saved_nearby".equals(rec.optString("route_source"))
        || "saved_nearby".equals(routes.optString("route_source"));
    String at = (choicesOnly ? routes : rec).optString("generated_at");
    time = at.length() >= 16 ? at.substring(11, 16) : "";
  }

  String eta(JSONObject opt, Choice ch) {
    JSONArray cs = opt == null ? null : opt.optJSONArray("route_choices");
    for (int i = 0; cs != null && i < cs.length(); i++) {
      JSONObject v = cs.optJSONObject(i);
      if (v != null
          && (trip || ch.from.equals(v.optString("alight_stop")))
          && ch.summary.equals(v.optString("summary"))
          && !v.isNull("arrive_at")) return v.optString("arrive_at");
    }
    return "";
  }

  /** 경로 이름 — 출발지 · 도착지 모드는 전체 경로 한 줄, 예전 모드는 "하차 정류장 하차 → 환승" */
  String label(Choice ch) {
    return trip ? ch.summary : ch.key();
  }

  /** 지도에 그릴 선 — 도로 모양으로 바꿨으면 그 선, 아니면 서버가 준 정류장 좌표 */
  List<Pt> shape(Feature f) {
    List<Pt> r = road.get(f);
    return r != null && r.size() >= 2 ? r : f.pts;
  }

  record MapPart(String kind, List<Pt> points, int minutes) {
    MapPart(String kind, List<Pt> points) { this(kind, points, -1); }
    boolean walk() { return !kind.equals("transfer"); }
  }

  record StopPlace(String role, String name, Pt point) {
    String label() { return role + " · " + name; }
  }

  private static String ridingLeg(String summary, int index) {
    List<String> legs = new ArrayList<>();
    for (String step : summary.split(" → ")) {
      if (step.contains("(") && step.endsWith(")") && step.contains("→")) legs.add(step);
    }
    if (index < 0) index += legs.size();
    return index >= 0 && index < legs.size() ? legs.get(index) : "";
  }

  private static void addStop(List<StopPlace> stops, String role, String leg, boolean board, Pt point) {
    int arrow = leg.indexOf('→');
    if (arrow < 0) return;
    String name = board ? leg.substring(leg.indexOf('(') + 1, arrow)
                        : leg.substring(arrow + 1, leg.length() - 1);
    if (!name.isEmpty()) stops.add(new StopPlace(role, name, point));
  }

  List<StopPlace> stopsFor(JSONObject option) {
    List<StopPlace> stops = new ArrayList<>();
    if (option == null) return stops;
    JSONObject stop = option.optJSONObject("stop");
    if (stop != null) {
      double lat = stop.optDouble("lat"), lon = stop.optDouble("lng");
      Pt at = null;
      if (lat >= 33 && lat <= 39 && lon >= 124 && lon <= 132) at = new Pt(lon, lat);
      else for (Feature f : features) {
        if (f.kind.equals("stop") && !stop.optString("id").isEmpty()
            && stop.optString("id").equals(f.value("stop_id"))) { at = f.pts.get(0); break; }
      }
      if (at != null) stops.add(new StopPlace("첫 승차", stop.optString("name", "승차 정류장"), at));
    }
    Feature line = lineFor(option);
    if (line == null) return stops;
    String summary = line.value("summary");
    int split = line.p.optInt("walk_split", -1);
    if (split >= 2 && split <= line.pts.size() - 2) {
      addStop(stops, "환승 하차", ridingLeg(summary, 0), false, line.pts.get(split - 1));
      addStop(stops, "환승 승차", ridingLeg(summary, 1), true, line.pts.get(split));
    }
    // 서울 구간이 누락된 부분 경로를 마지막 하차점으로 오인하지 않는다.
    Pt last = line.pts.get(line.pts.size() - 1), dest = point("destination");
    if (dest != null && RoadSnap.km(last, dest) <= 1.5)
      addStop(stops, "마지막 하차", ridingLeg(summary, -1), false, last);
    return stops;
  }

  Feature boardingWalk(JSONObject option) {
    JSONObject stop = option.optJSONObject("stop");
    if (stop == null || stop.optString("id").isEmpty()) return null;
    for (Feature f : features) {
      if (f.kind.equals("boarding_walk") && f.value("stop_id").equals(stop.optString("id"))) return f;
    }
    return null;
  }

  List<Feature> vehicles(String number) {
    List<Feature> found = new ArrayList<>();
    for (Feature f : features) if (f.kind.equals("bus") && number.equals(f.value("route"))) found.add(f);
    return found;
  }

  static String vehicleLabel(Feature bus) {
    int seats = bus.p.optInt("remain_seat", -1);
    return bus.value("route") + "번 · " + (seats < 0 ? "잔여석 미확인" : "잔여 " + seats + "석");
  }

  /** 하차와 다음 승차 사이를 분리해 보행 좌표가 없을 때도 직선을 긋지 않는다. */
  List<MapPart> mapParts(Feature line) {
    List<MapPart> parts = new ArrayList<>();
    for (JSONObject o : ranking) {
      if (!line.value("summary").equals(o.optString("summary")) || !line.value("route").equals(o.optString("route"))) continue;
      Feature walk = boardingWalk(o);
      if (walk != null) parts.add(new MapPart("boarding_walk", walk.pts, walk.p.optInt("minutes", -1)));
      break;
    }
    int split = line.p.optInt("walk_split", -1);
    if (split >= 2 && split <= line.pts.size() - 2) {
      parts.add(new MapPart("transfer", line.pts.subList(0, split)));
      addWalk(parts, line, "transfer_walk");
      parts.add(new MapPart("transfer", line.pts.subList(split, line.pts.size())));
    } else {
      addWalk(parts, line, "transfer_walk");
      parts.add(new MapPart("transfer", shape(line)));
    }
    addWalk(parts, line, "arrival_walk");
    return parts;
  }

  private void addWalk(List<MapPart> parts, Feature line, String kind) {
    for (Feature f : features) {
      if (f.kind.equals(kind) && f.pts.size() >= 2 && f.value("route").equals(line.value("route"))
          && f.value("summary").equals(line.value("summary"))) {
        parts.add(new MapPart(kind, f.pts));
        return;
      }
    }
  }

  /** 출발지 · 도착지 모드 지도: 상위 경로 선 (main = 1순위) */
  List<Feature> transfers() {
    List<Feature> out = new ArrayList<>();
    for (Feature f : features) if (f.kind.equals("transfer") && f.pts.size() >= 2) out.add(f);
    return out;
  }

  /** 출발지 · 도착지 모드 1 · 2 · 3순위 — A 홈 · B 대안과 같은 서버 ranking 순서 */
  static final int TOP = 3;

  List<JSONObject> top() {
    List<JSONObject> options = new ArrayList<>(ranking.subList(0, Math.min(TOP, ranking.size())));
    if (baseline != null && !options.contains(baseline)) options.add(baseline);
    return options;
  }

  /**
   * 그 선택지의 지도 선 — summary 가 같은 선, 없으면 같은 노선의 선, 그래도 없으면 null.
   * (서버가 실측 추천을 합친 경우 /map 선은 다른 후보일 수 있어 순위 칩과 섞지 않으려고 이렇게 짝지음)
   */
  Feature lineFor(JSONObject option) {
    if (option == null) return null;
    String summary = option.optString("summary"), route = option.optString("route");
    Feature sameRoute = null;
    int candidates = 0;
    for (Feature f : transfers()) {
      if (!route.equals(f.value("route"))) continue;
      if (!summary.isEmpty() && summary.equals(f.value("summary"))) return f;
      sameRoute = f;
      candidates++;
    }
    return summary.isEmpty() && candidates == 1 ? sameRoute : null;
  }

  /** 1 · 2 · 3순위 중 선이 있는 것들 (중복 없이, 순위 순) */
  List<Feature> topLines() {
    List<Feature> out = new ArrayList<>();
    for (JSONObject o : top()) {
      Feature f = lineFor(o);
      if (f != null && !out.contains(f)) out.add(f);
    }
    return out;
  }

  /** 출발지 / 도착지 점 (kind me · destination), 없으면 null */
  Pt point(String kind) {
    for (Feature f : features) if (f.kind.equals(kind) && !f.pts.isEmpty()) return f.pts.get(0);
    return null;
  }

  JSONObject best(String route) {
    for (JSONObject x : ranking) if (route.equals(x.optString("route"))) return x;
    return null;
  }

  boolean hasShape(String route, Choice ch) {
    for (Feature f : features) if (matches(f, route, ch)) return true;
    return false;
  }

  /** 환승 선이 그 경로인지 — 예전 모드는 "하차 → 환승", 출발지 · 도착지 모드는 summary 그대로 */
  static boolean matches(Feature f, String route, Choice ch) {
    return ch != null
        && f.kind.equals("transfer")
        && f.value("route").equals(route)
        && (f.value("summary").equals(ch.key()) || f.value("summary").equals(ch.summary));
  }
}
