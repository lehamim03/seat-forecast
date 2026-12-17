"""통합 앱 로컬 검증용 지도 API. 팀 서버의 현재 대중교통 경로에 보행자 경로를 추가한다."""
import os

from fastapi import Depends, FastAPI, HTTPException
import requests

import config
import server

app = FastAPI(title="좌석예보 로컬 지도")
TEAM_URL = os.environ.get("TEAM_SERVER_BASE_URL", "http://52.65.2.202:8000").rstrip("/")


def fetch_team(path, params):
    try:
        response = requests.get(f"{TEAM_URL}/api/v1/{path}", params=params, timeout=(4, 40))
        response.raise_for_status()
        return response.json()
    except (requests.RequestException, ValueError):
        raise HTTPException(502, "팀 서버에서 지도 정보를 가져올 수 없습니다.") from None


def fetch_map(params):
    return fetch_team("map", params)


@app.get("/api/v1/route-choices")
def seoul_choices():
    return server.cached(("local-seoul-choices", TEAM_URL), 120,
                         lambda: server.add_alight_locations(fetch_team("route-choices", {})))


def boarding_boundary(shape, route, last_stop):
    # 실제 GBIS 노선 좌표가 팀 경로의 첫 구간과 처음부터 끝까지 일치할 때만 환승 경계로 사용한다.
    bus = server.cut_line(server.route_line(route["route_id"]), shape[0], last_stop)
    if len(bus) < 2 or len(shape) - len(bus) < 2:
        return None
    if all(abs(a[0] - b[0]) <= 0.000011 and abs(a[1] - b[1]) <= 0.000011
           for a, b in zip(bus, shape)):
        return len(bus)
    return None


@app.get("/api/v1/map")
def map_api(t: server.Trip = Depends()):
    try:
        trip = t.on
    except server.ApiError as error:
        raise HTTPException(error.status, error.message) from None
    params = dict(zip(("from_lat", "from_lng", "to_lat", "to_lng"), t.coords)) if trip else {}
    if trip:
        params.update(from_name=t.from_name, to_name=t.to_name)
    geo = fetch_map(params)
    if not trip or geo.get("walk_geometry_version", 0) >= 2:
        return geo
    try:
        old = server.cached(("local-map-stops", TEAM_URL), 120, lambda: fetch_map({}))
    except HTTPException:
        old = {"features": []}
    for f in geo["features"]:
        p = f["properties"]
        if p["kind"] != "transfer" or not p.get("exact") or p["route"] not in config.ROUTES:
            continue
        first_leg = p["summary"].split(" → ", 1)[0]
        for ref in old["features"]:
            r = ref["properties"]
            if (r["kind"] != "route" or r["route"] != p["route"] or not r.get("dest")
                    or not first_leg.endswith("→" + r["dest"] + ")")):
                continue
            points = ref["geometry"]["coordinates"]
            if points:
                split = boarding_boundary(f["geometry"]["coordinates"], config.ROUTES[p["route"]], points[-1])
                if split is not None:
                    p["walk_split"] = split
            break
    if not any(f["properties"]["kind"] == "bus" for f in geo["features"]):
        server.add_trip_buses(geo["features"])
    return server.add_trip_walks(geo)
