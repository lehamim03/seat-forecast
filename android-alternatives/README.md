# B · 실시간 대안 (alternatives 모듈)

담당: B (후스렌 → 이창록 인계) · 브랜치 `feature/B-alternatives`

A 홈(`android-home`) · D 로그인(`android-account`) 모듈과 같은 방식으로 **독립된 안드로이드 라이브러리 모듈**로 만들었습니다.
팀 앱 뼈대(app 모듈)가 생기면 이 모듈을 붙이기만 하면 됩니다. 저장소의 다른 파일은 고치지 않았습니다.

**지금 상태: 14주차까지 (10주차 상태별 화면 · API 확인 → 11주차 대안 카드 3장 · 차량별 좌석 → 12주차 1분 자동 갱신 · 만석/좌석 정보 없음 구분 → 13주차 `/alternatives` 서버 연결 · 확률 표시 확인 → 14주차 만석 상황 동작 검증 · 시연 준비).**
서버는 저장소 루트의 팀 예측 서버 `server.py` (실행 방법은 [README의 "예측 서버"](../README.md#예측-서버-앱이-부르는-api)), 운영 주소 `http://52.65.2.202:8000/`.

### 14주차 — 만석 상황 동작 검증 · 시연 준비

- **검증 방법** ([`verify/full_bus_check.py`](verify/full_bus_check.py)): 팀 서버의 지난 출근길 재생(`?replay=`)으로 평일 35일 × 07:10~08:10(10분 간격) = 242번의 아침을 다시 만들고,
  화면 맨 위 상태(앱과 같은 규칙)와 서버가 수집 기록으로 계산한 실제 결과(`actual.full_skipped` = 만석이라 보낸 차 수)를 비교. 재생은 수집 기록만 써서 공공 API 한도를 쓰지 않음.
- **결과** ([`verify/full_bus_report.md`](verify/full_bus_report.md), 삼성1차아파트 · 8800):

  | 화면 맨 위 상태 | 실제로 만석이었던 비율 |
  |---|---|
  | 여유 | 23/161 (14%) |
  | 만석 위험 | 22/56 (39%) |
  | 만석 | **20/25 (80%)** |

  - 상태가 위험해질수록 실제 만석 비율이 뚜렷하게 올라감 — '만석'이라고 하면 5번 중 4번은 실제로 만석.
  - 실제 만석 65번 중 '만석 위험' 이상으로 미리 알린 것 42번(65%), '여유'였는데 만석이었던 놓친 경우 23번 (모델 몫 — 서버 확률 그대로 보여 줌).
  - '만석 위험' 이상에서 다른 대안을 추천한 18번: 실제로 더 빨랐음 9번 · 늦었음 9번, 평균 +7.1분 빠름 (11/12 08:10 은 기다리기 213분 → 7001 131분).
- **검증에서 찾아 고친 것**
  - '첫 차 보내고 다음 차 타기'를 권하는 ① 기다리기 카드에 **첫 차 확률**(예: 12%)이 보이고 '탈 차' 표시도 첫 차에 붙어, 카드 문구(다음 차 · 약 41석)와 숫자가 어긋남
    → 카드 확률 · '탈 차'를 실제로 탈 다음 차 기준으로 (`AltFormat.cardProb` · `rideBus`). 맨 위 상태는 다가오는 첫 차 그대로.
  - 재생 결과 문구 "만석 2대 보내고07:30" 띄어쓰기 — 안드로이드가 문자열 끝 공백을 지워서, 따옴표로 감쌈.
- **테스트** `FullBusReplayTest` (3): 검증 중 저장한 실제 재생 응답(`verify/fixtures/`) — 만석 → 다음 차 · 만석 → 다른 버스(실제로 더 빠름) · 놓친 경우.

#### 시연 순서 (발표용)

팀 서버 주소로 시연 앱을 설치한 뒤 (`$env:SERVER_BASE_URL="http://52.65.2.202:8000/"; ./gradlew :demo:installDebug`):

| 순서 | 보여 줄 것 | 실행 |
|---|---|---|
| 1 | 지금 실시간 (출발지 · 도착지 모드) | `adb shell am start -n kr.ac.kookmin.seatforecast.alternativesdemo/kr.ac.kookmin.seatforecast.alternatives.ui.AlternativesActivity` |
| 2 | **만석 → 첫 차 보내고 다음 차** (10/21 07:10, 첫 차 12% · 다음 차 80%, 실제로 만석 2대) | 위 명령 + `--es replay 2026-10-21T07:10` |
| 3 | **만석 → 다른 버스가 실제로 82분 빨랐음** (11/12 08:10, 8800 만석 3대 · 7001 추천) | 위 명령 + `--es replay 2026-11-12T08:10` |
| 4 | 여유일 때 (11/12 07:40, 80% · 바로 탐) | 위 명령 + `--es replay 2026-11-12T07:40` |
| 5 | 서버가 꺼졌을 때 대비 — 예시 응답 · 오류 · 갱신 실패 화면 | `--es demo_mode example` · `error` · `flaky --ei demo_refresh_sec 10` |

결과 표는 `verify/full_bus_report.md` 를 그대로 보여 주면 됩니다. 다시 만들려면 저장소 루트에서 `python android-alternatives/verify/full_bus_check.py` (받은 응답은 `verify/cache/` 에 저장돼 두 번째부터는 바로 끝남).

### 12월 — 출발지 · 도착지 모드 (A 홈이 정한 약속 그대로)

- **요청**: `GET /api/v1/alternatives?from_lat&from_lng&from_name&to_lat&to_lng&to_name` — 예전 `home_stop` · `route` 는 보내지 않음.
- **여는 법**: `AlternativesActivity.newIntent(context, from, to)` = 인텐트 extra 6개 (`TripExtras`: `from_lat` · `from_lng` · `from_name` · `to_lat` · `to_lng` · `to_name`).
  A 홈 카드(`HomeHost.onOptionClicked(…, from, to)`) · E 푸시(`push.data` 의 from_* · to_* 그대로)에서 엶.
  - 출발지가 없거나 `from_name` 이 "현재 위치"면 GPS (`AltLocation`, A 홈과 같은 방식). **1분 자동 갱신 때마다 GPS 를 다시 읽고**, 못 읽으면 마지막 좌표(처음엔 extra 좌표).
  - 도착지가 없으면 `AlternativesHost.loadLastDestination` (D: destination · last_trip.to), 그래도 없으면 "홈에서 도착지를 정해 주세요".
- **화면**: 머리글 "출발지 → 도착지 · HH:MM 기준", 세 카드 + 지하철 비교 유지. `recommendation.kind` 가 "지하철"이면 지하철 칸에 "★ 추천".
  카드 배지 · 맨 위 상태: `seat_limited=false` → "입석 가능", `seat_known=false` → "좌석 정보 없음". 카드에 경로 한 줄(`summary`).
  `route_source=saved_nearby` → 갱신 줄에 "근처 저장 경로 기준". 오류 message 그대로 + 다시 시도 (503 route_unavailable 등).
- **카드 누르기**: `AlternativesHost.onOptionClicked(context, option, from, to)` (기본은 예전 2인자 메서드).
- **시연 앱**: 기본 서버, `demo_mode example` = `trip_alternatives.json` (docs/examples 복사본). 마지막 도착지 '학교'는 가짜 값.

### 13주차 — `/alternatives` 서버 연결

- 팀 앱에서는 `Alternatives.init(host, new ApiAlternativesSource("https://<서버>/"))` 로 바꾸면 끝 (요청 · 헤더 · 오류 처리는 10주차에 만들어 둠).
- 예시 응답이면 갱신 시각 옆에 `· 예시 데이터` 를 붙여 실제 값이 아님을 알림 (`AlternativesResult.source` — 시연 앱 예시 파일, 또는 서버가 `X-Data-Source: example` 헤더를 보낼 때).
  팀 `server.py` 는 항상 실시간으로 계산하므로 헤더가 없고 표시도 나오지 않습니다.
- 확률 표시 확인: 서버(`live_recommend.api_result`)는 확률을 소수 둘째 자리로 보냄 → 0.70 초록 · 0.69 노랑 · 0.40 노랑 · 0.39 빨강, 좌석을 모르면 0.5(노랑 50%) — `AltFormatTest.serverProbabilitiesShowConsistently`.
- 11/18 팀장님이 `docs/examples/alternatives.json` 을 새 추천 순서로 갱신해(③ 다른 버스 = 3007 · 삼성1차아파트) 시연 앱 복사본과 테스트 기대값을 맞춤.
- 확인(11/24): 팀 `server.py`(가상 버스 데이터) + Firebase 에뮬레이터 토큰으로 시연 앱 `demo_mode=server` → `GET /api/v1/alternatives` 200, 대안 카드 3장 표시 (아래 '시연 앱으로 상태 화면 확인').

| 주차 | 만든 것 | 위치 |
|---|---|---|
| 10주차 1차 | 평소 버스 상태 화면 — **여유**(70% 이상) · **만석 위험**(40~70%) · **만석**(40% 미만) · 우회 중 · 정보 없음 | `ui/AltFormat.banner`, `ui/AlternativesFragment.bindBanner` |
| 10주차 2차 | **조회 중**(로딩) · **오류**(다시 시도) · 로그인 필요 · 대안 없음 상태 화면 | `ui/AlternativesFragment` |
| 10주차 2차 | `GET /api/v1/alternatives` 응답 모델 · 예시 JSON / 서버 데이터 소스 · 오류 응답 처리 | `model/*`, `data/*` |
| 11주차 1차 | 대안 카드 3장 **① 기다리기 ② 걸어가기 ③ 다른 버스** — ★ 추천, 도착 시각, 가장 빠른 대안과 비교, 서울 하차 · 환승 경로 | `ui/OptionCard`, `res/layout/alt_item_option.xml` |
| 11주차 2차 | 카드 안 **다가오는 차량별 남은 좌석** — N번째 · N분 후 · 약 N석/만석/좌석 정보 없음 · 탑승 확률, 걸어가는 동안 지나가는 차 표시, '탈 차' | `ui/AltFormat.busRows`, `res/layout/alt_item_bus.xml` |
| 12주차 1차 | **1분 자동 갱신** — 화면이 보이는 동안만 1분마다 다시 불러옴(덮지 않고 조용히 바꿈), `HH:MM:SS 갱신 · 1분마다 자동 갱신` · `새로고침`, 실패하면 이전 정보를 두고 `갱신하지 못했어요 · HH:MM:SS 정보예요`(빨강), 다른 화면에 갔다 오면 1분이 지났을 때 바로 갱신 | `ui/AlternativesFragment`, `Alternatives.setRefreshIntervalMs`, `AltFormat.nextRefreshDelay` |
| 12주차 2차 | **만석 · 좌석 정보 없음 구분** — `seats_at_stop` 0 = 만석, `-1`(경기도 버스 API 의 '모름') · `null` = 좌석 정보 없음 | `ui/AltFormat.seats` |
| — | 단독 화면 (A 홈 카드 · E 돌발 알림 푸시에서 열기) | `ui/AlternativesActivity` |
| — | 다른 화면과 연결할 콜백 | `AlternativesHost`, `Alternatives.init` |
| — | 단독 실행용 시연 앱 (상태 화면 바로 보기) | `demo/` (팀 앱에 합칠 때는 필요 없음) |

화면은 기획서 11쪽 '실시간 대안' 화면(다가오는 8800 · N분 후 / 이렇게 해보세요 ①②③)을 따랐고,
색 · 카드 모양은 Figma '좌석예보 앱 UI' 공통 값(빨강 `#C8102E`, 회색 바탕 `#F2F3F5`, 흰 카드)과 A 홈 카드 · 확률 배지를 그대로 썼습니다.
색 값은 `res/values/alt_colors.xml` 한 곳에만 있습니다. 리소스 이름은 모두 `alt_` 로 시작해 다른 모듈과 겹치지 않습니다.

### 화면 규칙

| 부분 | 내용 | 규칙 |
|---|---|---|
| 맨 위 | `삼성1차아파트 · 8800 · 07:40 기준` | `home_stop.name` · `my_route` · `generated_at` 시각 |
| 상태 카드 | `만석` 알약 · `다가오는 8800 · 6분 후` · `도착 때 만석 · 탑승 확률 2%` · 안내 문장 | 평소 버스 = `alternatives["기다리기"]`. 상태는 그 `board_prob` 단계 (A 배지와 같은 경계 0.7 · 0.4). 차는 걸어서 탈 수 있는 첫 차(`reachable`) |
| 추천 문장 | `recommendation.message` 그대로 | 없으면 숨김 |
| 제목 | 여유면 `다른 선택지`, 아니면 `이렇게 해보세요` | |
| 카드 순서 · 번호 | ① 기다리기 ② 걸어가기 ③ 다른 버스 | `null` 인 대안은 빼고, 번호는 기획서 그대로 유지 |
| ★ 추천 | `recommendation.kind` 와 같은 카드 (빨간 테두리) | 건너뛰는(`skipped`) 카드는 추천 표시 안 함 |
| 도착 | `도착 HH:MM` · `가장 빨라요` / `+N분` | `total_min` 이 가장 작은 대안과 비교 (건너뜀 · 시간 모름은 비교에서 뺌) |
| 타는 법 | 기다리기 `○○에서 그대로 기다리기` · 걸어가기 `○○까지 도보 N분` · 다른 버스 `○○ · 도보 N분` | 기다리기에서 첫 차가 빨강인데 뒤 차가 탈 만하면 `첫 차 보내고 다음 8800 타기 · 12분 후 · 약 18석` (기획서 11쪽) |
| 서울 | `서울시청 하차 · 도보 6분 → 버스 1711(…) → 도보 4분` | `alight_stop` + `route_choices[0].summary` (추천 경로) |
| 다가오는 차 | `1번째 · 6분 후 · 만석 [탈 차] · 2%` | `seats_at_stop` 0 → 만석, `-1` · null → 좌석 정보 없음(회색). `reachable: false` → 흐리게 + `걸어가는 동안 지나가요`. `buses: []` → `다가오는 차 정보 없음 · 배차간격으로 예상` |
| 알림 | `돌발 · 행사로 +N분 지연 반영` (노랑) / `우회 중 · 이 정류장은 지나가서 탈 수 없어요` (빨강, 카드 흐리게) | 건너뜀이 지연보다 우선 |
| 지하철 | `지하철로 가면 · 도착 HH:MM · 환승 N회 · 도보 N분` + 경로 | `subway` 가 있을 때만 (docs 예시에는 없음) |

## 데이터 형식 (docs/api.md ③ 그대로)

- **`GET /api/v1/alternatives?home_stop=203000063&route=8800`**, 헤더 `Authorization: Bearer <Firebase ID 토큰>` — 요청 값은 ② 홈과 같습니다.
- 응답: `generated_at`, `my_route`, `home_stop{id,name}`, `day`, `recommendation{kind,route,stop_name,message}`,
  `alternatives{"기다리기","걸어가기","다른 버스"}`(각각 선택지 또는 `null`), `subway`(없으면 `null`) — 예시 `docs/examples/alternatives.json`.
- 선택지(`model/Option`)는 A 홈 모듈의 `Option` 과 필드가 같습니다 (`kind`, `route`, `stop`, `walk_min`, `board_prob`, `arrive_at`, `total_min`,
  `delay_min`, `skipped`, `alight_stop`, `buses[]`, `route_choices[]`). null 이 올 수 있는 숫자는 `Integer` 입니다.
- 오류 응답 `{"error": {"code", "message"}}` 은 `SourceException`(`code`, `httpStatus`, 화면에 보여 줄 `message`)으로 바뀝니다.
- 시연 앱의 `demo/src/main/assets/alternatives.json` 은 `docs/examples` 복사본입니다. 원본이 바뀌면 다시 복사하세요 (테스트가 같은지 검사).
  `alt_cases.json` 은 경우 확인용 **가상 값**입니다 (docs 예시 아님).

## 다른 화면과 연결 (AlternativesHost)

alternatives 모듈은 다른 모듈에 직접 의존하지 않습니다. 팀 앱이 `AlternativesHost` 를 구현해 넘깁니다 (A 의 `HomeHost` 와 같은 모양).

```java
public class TeamAltHost implements AlternativesHost {
    public boolean isSignedIn() { return Account.isSignedIn(); }
    public void requestSignIn(Context c) { c.startActivity(new Intent(c, LoginActivity.class)); }
    public void loadUsualTrip(Callback<UsualTrip> cb) {
        new UserRepository().loadSettings(Account.currentUid(), new kr.ac.kookmin.seatforecast.account.Callback<UserSettings>() {
            public void onSuccess(UserSettings s) { cb.onSuccess(new UsualTrip(s.homeStopId, s.myRoute)); }
            public void onError(String message) { cb.onError(message); }
        });
    }
    public void getIdToken(Callback<String> cb) { /* D Account.getIdToken — "Bearer " 는 이 모듈이 붙임 */ }
    // 선택: 카드를 누르면 C 지도에서 경로 보기 / D 탑승 피드백
    public void onOptionClicked(Context c, Option o) { c.startActivity(FeedbackActivity.newIntent(c, o.route, o.stop.id, o.boardProb)); }
}
```

```java
// A 홈 HomeHost.onOptionClicked 에서 실시간 대안 열기
c.startActivity(AlternativesActivity.newIntent(c));                              // 평소 정류장 · 노선
// E 돌발 알림 푸시 (data.screen == "alternatives", data.route)
startActivity(AlternativesActivity.newIntent(this, null, data.get("route")));    // 정류장은 평소 값, 노선만 지정
```

## 팀 앱 모듈에 붙이기

```gradle
// settings.gradle (팀 앱 루트)
include ':alternatives'
project(':alternatives').projectDir = file('android-alternatives/alternatives')   // 팀 앱 위치에 맞게 경로 조정

// app/build.gradle
dependencies { implementation project(':alternatives') }
```

```java
// Application.onCreate — 한 번
Alternatives.init(new TeamAltHost(), new AssetAlternativesSource(this));            // 서버 전: 앱 assets 에 alternatives.json
Alternatives.init(new TeamAltHost(), new ApiAlternativesSource("https://<서버>/"));  // 13주차 서버 연결
```

- 화면 하나로 열 때는 `AlternativesActivity`(모듈 안 `AltTheme`, 흰 상단바), 다른 화면 안에 넣을 때는 `AlternativesFragment.newInstance(stop, route)`.
- 화면이 보이는 동안 1분마다 자동으로 다시 불러옵니다. 간격은 `Alternatives.setRefreshIntervalMs(ms)` (0 이하 = 끔), 바로 다시 불러오려면 `alternativesFragment.reload()`.

## 실행 · 테스트

준비: Android Studio(SDK 35), JDK 17 (A 모듈 README 참고 — Gradle 8.9 는 Java 23 이상에서 실행되지 않음)

```bash
cd android-alternatives
./gradlew :alternatives:testDebugUnitTest   # JVM 단위 테스트 (docs/examples 형식 포함)
./gradlew :demo:installDebug                # 에뮬레이터 · 기기에 설치 → '좌석예보 실시간 대안 시연'
```

| 테스트 | 확인하는 것 |
|---|---|
| `AlternativesParseTest` (8) | `alternatives.json` 읽기 (대안 3개 · 화면 순서 · 필드 값), 정류장 이름 그대로, `subway` 없음, null 필드(`arrive_at` · `total_min` · `seats_at_stop` · 빈 `buses`), 대안 모두 null, 깨진 JSON, 시연 앱 assets 가 원본과 같은지 |
| `ApiAlternativesSourceTest` (7) | **`X-Data-Source` 헤더로 실시간 · 예시 구분(13주차)**, 요청 주소 `/api/v1/alternatives` · 쿼리 `home_stop` · `route` · `Bearer` 헤더, 토큰 없을 때 헤더 없음, 주소 끝 `/`, 오류 응답 `{"error":…}` · 본문 없는 500 · 401 · 서버 꺼짐 |
| `ui.AltFormatTest` (12) | **서버가 보내는 확률의 % · 색 단계(13주차)**, 확률 단계 경계 · % 표시, 평소 버스 상태(만석 · 여유 · 만석 위험 · 우회 · 정보 없음), 카드 번호, 추천 카드, 가장 빠른 대안과 비교, 차량별 좌석(지나가는 차 · 탈 차 · 만석 · 좌석 모름), **만석(0) · 좌석 정보 없음(-1 · null) 구분**, **다음 자동 갱신까지 남은 시간**, 첫 차 보내고 다음 차 |
| `ui.FullBusReplayTest` (3) | **14주차 만석 상황** — 팀 서버 재생 실제 응답으로: 만석 → 다음 차(카드 확률 · '탈 차' = 다음 차), 만석 → 다른 버스(실제로 더 빠름), 여유였는데 실제 만석(놓친 경우) |

### 시연 앱으로 상태 화면 확인

```bash
adb shell am force-stop kr.ac.kookmin.seatforecast.alternativesdemo
adb shell am start -n kr.ac.kookmin.seatforecast.alternativesdemo/kr.ac.kookmin.seatforecast.alternatives.ui.AlternativesActivity --es demo_mode relaxed
```

| `demo_mode` | 화면 |
|---|---|
| (없음) | **만석** — docs 예시 그대로 (평소 8800 · 6분 후 · 만석 · 2%, 추천 ③ 다른 버스 3007) |
| `relaxed` | **여유** — 다가오는 8800 약 14석 · 92%, 추천 ① 기다리기 (시연용 가상 값) |
| `risk` | **만석 위험** — 다가오는 8800 약 3석 · 55% (시연용 가상 값) |
| `cases` | 경우 모음 `alt_cases.json` — 첫 차 보내고 다음 차 · 놓치는 첫 차 · 만석(0)과 좌석 정보 없음(-1 · null) · 돌발 지연 · 우회로 건너뜀 · 지하철 비교 |
| `empty` · `error` · `signed_out` · `loading` | 대안 없음 · 오류(다시 시도) · 로그인 필요 · 조회 중 |
| `live` | 갱신할 때마다 다가오는 차가 1분씩 가까워지고 계산 시각이 지금으로 바뀜 (자동 갱신 확인용) |
| `flaky` | 처음만 성공하고 그다음 갱신은 실패 → 이전 정보 유지 + `갱신하지 못했어요` |
| `server` | **13주차 실제 서버** — `http://10.0.2.2:8000/`(내 컴퓨터의 팀 `server.py`)에 `GET /api/v1/alternatives`, 토큰은 Firebase Auth 에뮬레이터(`10.0.2.2:9099`)에서 익명 가입해 받은 진짜 ID 토큰. 먼저 `android-account/firebase` 에서 에뮬레이터를 켜고, 서버는 `FIREBASE_PROJECT_ID=demo-seat-forecast` · `FIREBASE_AUTH_EMULATOR_HOST=127.0.0.1:9099` 로 켜 두세요 |

자동 갱신은 기본 1분이라, 확인할 때는 간격을 줄여서 여세요: `... --es demo_mode live --ei demo_refresh_sec 10`

`loading` 은 10분 동안 응답하지 않으므로, 다른 모드로 바꿀 때는 위처럼 `force-stop` 을 먼저 하세요.
