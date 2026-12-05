"""서울 하차 정류장에서 목적지까지, 선택한 교통편 순서대로 실측 선형을 조합한다."""
import json
import math
import re
from functools import lru_cache
from pathlib import Path


@lru_cache(maxsize=2)
def geometry(kind):
    path = Path(__file__).resolve().parent / "data_map" / f"seoul_{kind}.json"
    with path.open(encoding="utf-8") as stream:
        return json.load(stream)


def distance(a, b):
    return math.hypot((a[0] - b[0]) * 88300, (a[1] - b[1]) * 111000)


def walk_key(a, b):
    return ",".join(f"{n:.6f}" for n in (*a, *b))


def provider_rides(steps, map_object, fetch_lanes):
    """ODsay의 해당 후보 식별자로 받은 노선선을 승차 순서대로 연결한다."""
    if not map_object or not fetch_lanes:
        return []
    lanes = fetch_lanes(map_object)
    if len(lanes) != len(steps) or any(len(line) < 2 for line in lanes):
        return []
    result = []
    for step, line in zip(steps, lanes):
        match = re.fullmatch(r"(.+?)\((.+)→(.+)\)", step)
        if not match:
            return []
        service, start, end = match.groups()
        result.append({"source": "ODsay", "line": service.removeprefix("버스 "), "points": line,
                       "board": line[0], "alight": line[-1], "from": start, "to": end})
    return result


def sections(choice, destination, fetch_walk, fetch_lanes=None):
    origin = choice.get("alight_location")
    if not origin or not choice.get("transfer"):
        return []
    steps = [s for s in choice["transfer"].split(" → ") if not s.startswith("도보 ")]
    rides = [geometry("rides").get(s) for s in steps]
    if not steps:
        return []
    if not all(rides):
        rides = provider_rides(steps, choice.get("map_obj"), fetch_lanes)
        if not rides:
            return []
    output = []

    def walk(a, b, start, end):
        if distance(a, b) <= 12:
            return True
        cached = geometry("walks").get(walk_key(a, b))
        points = cached["points"] if cached else fetch_walk(a, b)
        if len(points) < 2:
            return False
        output.append({"mode": "walk", "from": start, "to": end, "points": points, "source": "TMAP"})
        return True

    previous = None
    for step, ride in zip(steps, rides):
        station_transfer = (previous and previous["mode"] == "subway" and not step.startswith("버스 ")
                            and previous["to"] == ride["from"])
        if not station_transfer and not walk(previous["alight"] if previous else origin, ride["board"],
                                             previous["to"] if previous else choice["from"], ride["from"]):
            return []
        mode = "bus" if step.startswith("버스 ") else "subway"
        output.append({"mode": mode,
                       "from": ride["from"], "to": ride["to"], "line": ride["line"],
                       "source": ride["source"], "points": ride["points"]})
        previous = {**ride, "mode": mode}
    if not walk(previous["alight"], destination, previous["to"], "국민대학교"):
        return []
    return output
