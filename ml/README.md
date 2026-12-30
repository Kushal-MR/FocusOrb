# ml

Python. Two separate questions, two separate pieces of work.

**Status:** started. `walch.py` reads the dataset (needs NumPy). Next: plot one person's heart rate against their sleep stages.

## 1. Sleep stages from heart rate
OHealth writes sleep start/end times to Health Connect but no stages, so stages are estimated from heart rate alone.

- Train on a public polysomnography-labelled dataset with wrist heart rate (Walch et al., PhysioNet), resampled to 2-minute heart rate with no motion data, so training data matches what the watch actually provides.
- Evaluate with leave-one-subject-out cross-validation; report per-class metrics and Cohen's κ, not only accuracy.
- Run on real nights. OHealth's on-screen stages are compared as *agreement with another algorithm*, not as ground truth.

## 2. Habits ↔ sleep
Which daily habits (water, focus sessions) go with better sleep that night. Reported as correlations with effect sizes, confidence intervals and sample size — correlation is not causation.
