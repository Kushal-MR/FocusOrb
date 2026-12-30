"""Read the heart rate and sleep stages of the Walch et al. dataset.

Download `heart_rate/` and `labels/` from
https://physionet.org/content/sleep-accel/1.0.0/ into `ml/data/`,
which Git ignores. This file only reads. What to do with gaps and
stages is decided in the experiments, see notes/walch-dataset.md.
"""

from pathlib import Path

import numpy as np

DATA = Path(__file__).parent / "data"

# 4 is missing on purpose: the dataset doesn't say what it means.
STAGES = {0: "wake", 1: "N1", 2: "N2", 3: "N3", 5: "REM"}


def subjects(data=DATA):
    """IDs of everyone who has both a heart rate file and a label file."""
    data = Path(data)
    heart = {p.name.removesuffix("_heartrate.txt") for p in data.glob("heart_rate/*_heartrate.txt")}
    labels = {p.name.removesuffix("_labeled_sleep.txt") for p in data.glob("labels/*_labeled_sleep.txt")}
    return sorted(heart & labels)


def load_heart_rate(subject, data=DATA):
    """Times (seconds from the start of the lab night) and beats per minute.

    Negative times are from the days before the lab night.
    """
    rows = np.loadtxt(Path(data) / "heart_rate" / f"{subject}_heartrate.txt", delimiter=",", ndmin=2)
    rows = rows[np.argsort(rows[:, 0], kind="stable")]
    return rows[:, 0], rows[:, 1]


def load_stages(subject, data=DATA):
    """Start times and stage codes of the 30-second epochs.

    Codes outside STAGES are kept, so an experiment can count what it leaves out.
    """
    rows = np.loadtxt(Path(data) / "labels" / f"{subject}_labeled_sleep.txt", ndmin=2)
    return rows[:, 0], rows[:, 1].astype(int)
