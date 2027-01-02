import unittest

from ui_smoke_test import wait_for_search


class SearchSmokeTests(unittest.TestCase):
    def test_requires_results_of_selected_type_in_both_languages(self):
        for text, playlists in [("Found 1 tracks (All)", False), ("找到 10 首歌曲（聚合）", False),
                                ("Found 5 song lists (All)", True), ("找到 2 个歌单（聚合）", True)]:
            with self.subTest(text=text):
                self.assertEqual(text, wait_for_search(lambda: text, lambda: None, playlists=playlists, timeout=0))
                with self.assertRaises(TimeoutError):
                    wait_for_search(lambda: text, lambda: None, playlists=not playlists, timeout=0)

    def test_timeout_errors_and_empty_results_fail(self):
        for text in ("", "Search failed: offline", "搜索失败：网络错误", "Found 0 tracks (All)", "找到 0 个歌单（聚合）"):
            with self.subTest(text=text), self.assertRaises((TimeoutError, RuntimeError)):
                wait_for_search(lambda: text, lambda: None, playlists=False, timeout=0)
