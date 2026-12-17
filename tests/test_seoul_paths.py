import unittest
from unittest.mock import Mock

from seoul_paths import sections


class SeoulChoiceTest(unittest.TestCase):
    def test_second_8800_choice_has_its_own_rail_and_walking_sections(self):
        choice = {"from": "국가인권위.안중근활동터(중)", "alight_location": [126.98785, 37.5643167],
                  "transfer": "도보 6분 → 4호선(명동→성신여대입구) → 우이신설경전철(성신여대입구→북한산보국문) → 도보 15분"}
        walk = Mock(side_effect=AssertionError("known walking geometry should be available"))
        parts = sections(choice, [126.9971, 37.6108], walk)
        self.assertEqual(["walk", "subway", "subway", "walk"], [p["mode"] for p in parts])
        self.assertEqual(["4호선", "우이신설경전철"], [p["line"] for p in parts if p["mode"] == "subway"])
        self.assertEqual(parts[1]["to"], parts[2]["from"])
        self.assertTrue(all(len(p["points"]) > 2 for p in parts))

    def test_unknown_candidate_uses_only_its_own_provider_geometry(self):
        choice = {"from": "가", "alight_location": [127, 37.5], "transfer": "버스 99(가→나)", "map_obj": "candidate-99"}
        path = [[127, 37.5], [127.01, 37.51]]
        provider = Mock(return_value=[path])
        parts = sections(choice, path[-1], Mock(), provider)
        provider.assert_called_once_with("candidate-99")
        self.assertEqual(path, parts[0]["points"])
        self.assertEqual([], sections(choice, path[-1], Mock(), lambda _: []))

    def test_missing_walk_cannot_be_reported_as_a_complete_itinerary(self):
        choice = {"from": "다른 정류장", "alight_location": [126.985, 37.565],
                  "transfer": "4호선(명동→성신여대입구)"}
        self.assertEqual([], sections(choice, [126.9971, 37.6108], lambda *_: []))
