# ==========================================================
#  B 실시간 대안 14주차 — 만석 상황 동작 검증 (담당 이창록)
#
#  지난 평일 아침을 팀 서버의 '지난 출근길 재생'(GET /api/v1/alternatives?replay=…)으로 다시 만들어,
#  B 화면 맨 위 상태(여유 · 만석 위험 · 만석)가 실제로 맞았는지, 만석일 때 추천한 대안이 실제로 나았는지 확인합니다.
#
#  - 화면 상태는 앱과 같은 규칙 (AltFormat.banner): '기다리기' board_prob ≥ 0.7 여유 · 0.4~0.7 만석 위험 · 0.4 미만 만석
#  - 실제: 응답의 actual (서버 replay.py 가 수집 기록으로 계산) — full_skipped = 만석이라 못 탄 차 수
#  - 재생은 수집해 둔 기록만 써서 공공 API 한도를 쓰지 않습니다. 받은 응답은 cache/ 에 저장해 다시 요청하지 않습니다.
#
#  실행 (저장소 루트에서):
#    python android-alternatives/verify/full_bus_check.py                 # 서버 기본 http://52.65.2.202:8000/
#    python android-alternatives/verify/full_bus_check.py --server http://127.0.0.1:8000/
#  결과: android-alternatives/verify/full_bus_result.csv · full_bus_report.md
# ==========================================================
import argparse
import csv
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import date, timedelta

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, "cache")
HIGH_FROM, MID_FROM = 0.7, 0.4          # AltFormat.HIGH_FROM · MID_FROM 과 같음
TIMES = ["07:10", "07:20", "07:30", "07:40", "07:50", "08:00", "08:10"]   # 평일 출근 시간대 (8800 만석이 잦은 때)


def status(prob):
    """AltFormat.banner — 평소 버스('기다리기') 확률로 맨 위 상태"""
    if prob is None:
        return "정보 없음"
    if prob >= HIGH_FROM:
        return "여유"
    if prob >= MID_FROM:
        return "만석 위험"
    return "만석"


def get(server, path):
    url = server.rstrip("/") + "/" + path
    with urllib.request.urlopen(url, timeout=120) as r:
        return json.loads(r.read().decode("utf-8"))


def replay(server, at):
    os.makedirs(CACHE, exist_ok=True)
    f = os.path.join(CACHE, at.replace(":", "") + ".json")
    if os.path.exists(f):
        with open(f, encoding="utf-8") as fp:
            return json.load(fp)
    try:
        body = get(server, f"api/v1/alternatives?replay={at}")
    except urllib.error.HTTPError as e:
        body = {"error": json.loads(e.read().decode("utf-8")).get("error", {}), "status": e.code}
    with open(f, "w", encoding="utf-8") as fp:
        json.dump(body, fp, ensure_ascii=False)
    time.sleep(0.5)    # 팀 서버에 부담 주지 않게 한 번에 하나씩
    return body


def row(at, r):
    alts = r.get("alternatives") or {}
    wait = alts.get("기다리기") or {}
    rec = (r.get("recommendation") or {}).get("kind")
    wa = wait.get("actual") or {}
    ra = (alts.get(rec) or {}).get("actual") or {} if rec in alts else {}
    first = next((b for b in wait.get("buses") or [] if b.get("reachable")), None)
    return {
        "at": at,
        "board_prob": wait.get("board_prob"),
        "status": status(wait.get("board_prob")),
        "first_seats": first.get("seats_at_stop") if first else None,
        "recommend": rec,
        "recommend_route": (r.get("recommendation") or {}).get("route"),
        "actual_full_skipped": wa.get("full_skipped"),
        "actual_boarded": wa.get("boarded_at"),
        "wait_total": wa.get("total_min"),
        "rec_total": ra.get("total_min") if rec != "기다리기" else wa.get("total_min"),
    }


def report(rows, server):
    ok = [x for x in rows if x["actual_full_skipped"] is not None]
    full_real = [x for x in ok if x["actual_full_skipped"] > 0]
    by = {s: [x for x in ok if x["status"] == s] for s in ("여유", "만석 위험", "만석")}

    def rate(xs):
        return f"{sum(1 for x in xs if x['actual_full_skipped'] > 0)}/{len(xs)}" + (
            f" ({100 * sum(1 for x in xs if x['actual_full_skipped'] > 0) / len(xs):.0f}%)" if xs else "")

    warned = by["만석 위험"] + by["만석"]
    caught = [x for x in full_real if x["status"] in ("만석 위험", "만석")]
    switched = [x for x in warned if x["recommend"] != "기다리기"
                and x["wait_total"] is not None and x["rec_total"] is not None]
    gain = [x["wait_total"] - x["rec_total"] for x in switched]
    lines = [
        "# B 실시간 대안 — 만석 상황 동작 검증 (14주차)",
        "",
        f"- 방법: 팀 서버 `GET /api/v1/alternatives?replay=…` (`{server}`) 로 평일 아침을 다시 만들고, "
        "화면 상태(앱과 같은 규칙)와 서버가 수집 기록으로 계산한 실제 결과(`actual`)를 비교",
        f"- 범위: 평일 {len({x['at'][:10] for x in rows})}일 × {', '.join(TIMES)} = 요청 {len(rows)}번, "
        f"실제 결과가 있는 경우 {len(ok)}번 (삼성1차아파트 · 8800)",
        "- 실제 만석: 그 시각에 정류장에 갔다면 만석이라 그냥 보낸 차가 1대 이상 (`actual.full_skipped > 0`)",
        "",
        "## 1. 화면 상태별로 실제 만석이었던 비율",
        "",
        "| 화면 맨 위 상태 | 실제 만석 / 경우 |",
        "|---|---|",
        *[f"| {s} | {rate(by[s])} |" for s in ("여유", "만석 위험", "만석")],
        "",
        f"- 실제로 만석이었던 {len(full_real)}번 중 화면이 '만석 위험' 이상으로 알린 경우: "
        f"**{len(caught)}/{len(full_real)}**" + (f" ({100 * len(caught) / len(full_real):.0f}%)" if full_real else ""),
        f"- 화면이 '여유'였는데 실제 만석: {sum(1 for x in by['여유'] if x['actual_full_skipped'] > 0)}번 (놓친 경우)",
        "",
        "## 2. 만석 위험 · 만석일 때 추천한 대안이 실제로 나았나",
        "",
        f"- '만석 위험' 이상 {len(warned)}번 중 '기다리기'가 아닌 대안을 추천: {len(switched)}번",
    ]
    if gain:
        better = sum(1 for g in gain if g > 0)
        same = sum(1 for g in gain if g == 0)
        lines += [
            f"- 추천대로 했을 때 실제 도착이 기다리기보다 빨랐음 **{better}번** · 같음 {same}번 · 늦었음 {len(gain) - better - same}번",
            f"- 평균 {sum(gain) / len(gain):+.1f}분 (+ = 추천이 더 빠름)",
        ]
    lines += ["", "## 3. 경우별 (실제 만석이었거나 화면이 만석 위험 이상)", "",
              "| 시각 | 확률 | 화면 | 첫 차 좌석 | 실제 만석 차 | 추천 | 기다리기 실제(분) | 추천 실제(분) |",
              "|---|---|---|---|---|---|---|---|"]
    for x in rows:
        if (x["actual_full_skipped"] or 0) > 0 or x["status"] in ("만석 위험", "만석"):
            p = "" if x["board_prob"] is None else f"{round(x['board_prob'] * 100)}%"
            rec = f"{x['recommend']} {x['recommend_route'] or ''}".strip()
            lines.append(f"| {x['at'].replace('T', ' ')} | {p} | {x['status']} | {x['first_seats']} | "
                         f"{x['actual_full_skipped']} | {rec} | {x['wait_total']} | {x['rec_total']} |")
    return "\n".join(lines) + "\n"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--server", default="http://52.65.2.202:8000/")
    args = ap.parse_args()
    days = [d for d in get(args.server, "api/v1/replay/days")["days"] if date.fromisoformat(d).weekday() < 5]
    rows = []
    for i, d in enumerate(days, 1):
        for t in TIMES:
            r = replay(args.server, f"{d}T{t}")
            if "error" in r:
                continue
            rows.append(row(f"{d}T{t}", r))
        print(f"\r{i}/{len(days)}일", end="", file=sys.stderr)
    print(file=sys.stderr)
    with open(os.path.join(HERE, "full_bus_result.csv"), "w", encoding="utf-8-sig", newline="") as fp:
        w = csv.DictWriter(fp, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    with open(os.path.join(HERE, "full_bus_report.md"), "w", encoding="utf-8") as fp:
        fp.write(report(rows, args.server))
    print(report(rows, args.server))


if __name__ == "__main__":
    main()
