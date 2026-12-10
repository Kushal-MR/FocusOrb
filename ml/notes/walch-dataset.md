# Learning sleep staging from two-minute heart-rate readings

Start with one question: given the pulse readings your watch actually saves, can you distinguish wake from sleep in someone whose data you have never trained on? Walch provides paired watch readings and laboratory labels to test that question.

## 1. What to download and how to read it

- **Cohort.** At the University of Michigan, 39 volunteers wore an Apple Watch for 7–14 days of step tracking, followed by one eight-hour laboratory sleep opportunity with simultaneous wrist accelerometry, optical heart rate (HR) and polysomnography (PSG). Four transmission failures, three sleep apnea cases and one REM behavior disorder exclusion left 31 participants aged 19–55. Some recordings end early when the battery dies. [Dataset and protocol](https://physionet.org/content/sleep-accel/1.0.0/) · [Paper, Table 1](https://doi.org/10.1093/sleep/zsz180)
- **Access.** On the version 1.0.0 page, choose **Files → Download the ZIP file** (550.1 MB compressed, 2.2 GB unpacked). For this project you can download just the files under `heart_rate/` and `labels/`. Access is open without registration under the Open Data Commons Attribution License v1.0. Credit the dataset and follow PhysioNet’s citation instructions for the paper and repository. The root includes `LICENSE.txt` and `SHA256SUMS.txt`. [Files and terms](https://physionet.org/content/sleep-accel/1.0.0/#files)

Join the headerless text files by random subject ID. In every row, `t` is seconds relative to PSG start. Negative timestamps can belong to earlier ambulatory recordings. [Data dictionary](https://physionet.org/content/sleep-accel/1.0.0/#description) · [File-format audit](https://github.com/ameyypawar/sleep-accel-dl#what-the-files-actually-contain)

| Path | Fields in file order | Separator |
|---|---|---|
| `heart_rate/<id>_heartrate.txt` | t, optical HR in beats/min | comma |
| `motion/<id>_acceleration.txt` | t, x, y, z acceleration in g | whitespace |
| `steps/<id>_steps.txt` | t, step count from t until the next timestamp | comma |
| `labels/<id>_labeled_sleep.txt` | t, stage of the 30-second epoch starting at t | whitespace |

- Overnight HR timestamps are irregular. The paper describes roughly 8–10 seconds between readings. Measure intervals inside each PSG night because the same file can include much sparser daytime readings. [Example HR file](https://physionet.org/content/sleep-accel/1.0.0/heart_rate/1066528_heartrate.txt) · [Paper](https://doi.org/10.1093/sleep/zsz180)
- **Label audit.** Counting all 31 label files gives 27,211 epochs. Among the 26,417 with documented stage codes, **0 wake 9.2%, 1 N1 6.9%, 2 N2 49.0%, 3 N3 12.6%, 5 REM 22.3%**. Treat the 438 rows coded −1 as unscored. Another 356 contain **4**, whose meaning I could not verify in the release dictionary. Exclude and count these separately for the first experiment. Recount classes after forming two-minute targets. [Released labels](https://physionet.org/content/sleep-accel/1.0.0/labels/) · [Documented codes](https://physionet.org/content/sleep-accel/1.0.0/#description)

## 2. What Walch’s model could see

- Each 30-second prediction used a centered ten-minute neighborhood. Acceleration became smoothed activity counts. The authors interpolated HR to one-second spacing, filtered it with a difference of Gaussians (widths 120 and 600 seconds), scaled by each person’s 90th percentile absolute deviation from their nightly mean HR, then took the local standard deviation. This measures changes in bpm over minutes. Beat-to-beat variability requires individual beat intervals. [Walch et al., feature extraction](https://doi.org/10.1093/sleep/zsz180)
- The **clock proxy** estimated circadian sleep drive. Each person’s preceding days of steps supplied a typical activity pattern. Activity and time of day determined assumed light exposure, which drove a mathematical circadian model. Main results use its normalized output. The authors also tested a fixed cosine aligned to recording start and elapsed recording time. [Methods and supplement](https://doi.org/10.1093/sleep/zsz180)

**Apple Watch neural-net results** from repeated subject-level splits. Each cell gives accuracy / Cohen’s κ. Binary results fix sleep sensitivity at 93%. Three-class results use the best accuracy in the paper’s threshold search. [Table 5](https://academic.oup.com/view-large/190561634) · [Table 6](https://academic.oup.com/view-large/190561635)

| Inputs | Sleep/wake | Wake/NREM/REM |
|---|---:|---:|
| HR | 87.4% / 0.190 | 69.8% / 0.040 |
| Motion + HR | 89.0% / 0.353 | 72.3% / 0.256 |
| Motion + HR + clock | 90.1% / 0.449 | 72.3% / 0.277 |

HR alone detected only 26.3% of wake epochs at that binary threshold. That explains how a seemingly accurate sleep detector can miss most awakenings. [Table 5](https://academic.oup.com/view-large/190561634)

## 3. Turn a Walch night into a FocusOrb night

1. **Set the grid.** Use consecutive half-open bins [0,120), [120,240), … from PSG start. On the phone anchor at recorded session start. Avoid anchoring training to the first PSG-confirmed sleep epoch, which would reveal a label. Eight hours gives 240 bins. The Watch 2R spike found 167–253 individual readings per night and nightly maximum gaps of 3.3–6.7 minutes. [Spike results](../../docs/spike-results.md)
2. **Thin HR before computing features.** Within each bin keep the reading nearest its midpoint, breaking ties toward the earlier timestamp. Leave empty bins missing. As a sensitivity check, average all readings in each bin. The mean uses many Apple readings where OHealth usually supplies one, so it may exaggerate performance. OHealth’s internal averaging is unverified. For a closer simulation, replay one spike night’s timestamp offsets and gaps against Walch HR. Use identical post-sampling features on both devices and keep split sessions separate.
3. **Choose the prediction target.** For [0,120), read the labels at 0, 30, 60 and 90 seconds. Collapse stages to the intended classes first. With four valid epochs, assign a strict majority (at least three votes). Flag other bins as mixed and partial or unknown bins as unusable. Report how many each rule removes, since transitions become underrepresented. Alternatively score one sparse-HR prediction against each original epoch to expose errors around transitions.
4. **Prevent leakage.** Hold out one entire participant at a time. Fit scaling, imputation and class weights on training subjects only. Tune thresholds on inner subject splits. Include an always-majority baseline, per-class recall, confusion matrix and per-subject κ. OHealth’s displayed stages can measure agreement only. Its Health Connect sessions supplied no stage labels. [Spike results](../../docs/spike-results.md)

## 4. Later external tests

- **MESA Sleep** offers 2,056 home PSG recordings with annotations. Use oximeter pulse downsampled to the same cadence to test transfer to an older cohort and another sensor. Register with NSRR and submit its data-access request and use agreement for approval. [MESA signals](https://sleepdata.org/datasets/mesa/pages/polysomnography-introduction.md) · [NSRR access](https://sleepdata.org/showcase/where-to-start)
- **DREAMT** pairs Empatica E4 wrist signals with clinical PSG in 100 participants. It adds a different wearable and sleep-clinic population. Version 2.0.0 requires PhysioNet registration and a signed restricted-data agreement. [DREAMT access and files](https://physionet.org/content/dreamt/2.0.0/)

## 5. Build it in this order

- Plot one subject’s sparse HR over their PSG stages. Mark gaps and mixed bins. Predict the majority class and hand-check one confusion matrix. [Read Walch et al., Figure 1](https://doi.org/10.1093/sleep/zsz180)
- Implement binary logistic regression in NumPy using bpm, change since the previous reading and elapsed time between readings. Derive the sigmoid, log loss and gradient. Compare HR alone with a separate elapsed-night baseline. [Watch StatQuest’s Logistic Regression](https://www.youtube.com/watch?v=yIYKR4sgzI8)
- Implement κ from the confusion matrix using observed agreement and chance agreement from the row and column totals. Run all 31 held-out subjects before extending logistic regression to three-class softmax. [Read Cohen’s original paper](https://doi.org/10.1177/001316446002000104)
