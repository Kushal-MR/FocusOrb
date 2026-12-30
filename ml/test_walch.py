"""Run with: python -m unittest discover ml"""

import tempfile
import unittest
from pathlib import Path

import walch


class WalchTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.data = Path(folder.name)
        (self.data / "heart_rate").mkdir()
        (self.data / "labels").mkdir()
        # Made-up numbers in the dataset's format, out of order on purpose.
        self.write("heart_rate/1_heartrate.txt", "8.5,61\n-120.0,75\n0.5,64\n")
        self.write("heart_rate/2_heartrate.txt", "0.0,70\n")
        self.write("labels/1_labeled_sleep.txt", "0 -1\n30 0\n60 2\n90 5\n")

    def write(self, name, text):
        (self.data / name).write_text(text)

    def test_only_subjects_with_both_files_are_listed(self):
        self.assertEqual(walch.subjects(self.data), ["1"])

    def test_heart_rate_is_sorted_and_keeps_earlier_days(self):
        times, bpm = walch.load_heart_rate("1", self.data)
        self.assertEqual(times.tolist(), [-120.0, 0.5, 8.5])
        self.assertEqual(bpm.tolist(), [75, 64, 61])

    def test_a_file_with_one_reading_still_loads(self):
        times, bpm = walch.load_heart_rate("2", self.data)
        self.assertEqual((times.tolist(), bpm.tolist()), ([0.0], [70.0]))

    def test_unscored_epochs_are_kept(self):
        times, stages = walch.load_stages("1", self.data)
        self.assertEqual(times.tolist(), [0, 30, 60, 90])
        self.assertEqual(stages.tolist(), [-1, 0, 2, 5])


if __name__ == "__main__":
    unittest.main()
