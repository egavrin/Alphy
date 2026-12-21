# Memory measurements on the Fold

The strongest change was the time to open a library of 192 notes. It fell from 5.85 seconds to 0.52 seconds on this phone. Entering a literal search and seeing its result took 40 ms longer. Peak resident memory rose by about 5 MiB. The battery result is inconclusive.

## Method and scope

The test phone was an OPPO CPH2765 on Android 17. Android reported the open display at 2248 × 2480 and density 520. The phone was charging over USB. All inputs were synthetic. The test used the debug builds and Android instrumentation. Each run created a separate database. A launch measured by `am start -W -S` counts only if Android reported `COLD`.

The two reference runs used the product sources from `3c24df31388ddc80bfb6df2ea53d4b82d5fcf621` with measurement instrumentation. The first used the same isolated application ID as the final run. The second used a separate ID and included power monitors. Each reference column is a single run. The final column gives the median of three separate runs on the same physical phone. These are engineering samples. Build caches, instrumentation, thermal state and the order of the runs can affect them.

| Workload | Original | Original with power probes | Final median | Final range |
| --- | ---: | ---: | ---: | ---: |
| Cold launch, ms | 675 | 770 | 501 | 486–510 |
| Write 192 records, ms | 5,181 | 5,616 | 121 | 113–131 |
| List 192 records, median of five reads, ms | 3,238 | 2,616 | 8.26 | 8.20–8.27 |
| Open Memory until records and search control are ready, ms | 5,852 | 5,314 | 522 | 520–526 |
| Enter `Archive 177` and see the matching row, ms | 178 | 176 | 218 | 209–224 |
| Scan an already loaded list, median of ten scans, ms | 9.40 | 4.72 | 2.38 | 2.36–2.40 |
| First semantic ranking of 18 records, including model startup, ms | 1,989 | 2,184 | 1,160 | 1,101–1,371 |
| Process proportional set size after search, MiB | 456.85 | 456.21 | 443.31 | 437.78–446.58 |
| Process peak resident set size, MiB | 632.29 | 634.93 | 636.79 | 635.32–638.38 |
| Battery energy used | Unavailable | Unavailable | Unavailable | Unavailable |

`MemoryContinuityTest.offlineArchiveMeasurements` uses identical English and Russian notes and the same visible result on both versions. The in-memory scan excludes UI work. The UI measurement includes text entry, filtering, composition, accessibility observation and scheduling. The faster scan alone does not explain the extra UI time. All runs found the Russian music lesson in the first three results for an English query.

The original private path had no persistent library index to time. The 18-record row measures the common on-demand embedding and ranking operation on both builds. A separate experiment below measures preparation of a reusable index. The workloads have different sizes and should be compared separately.

## Retrieval after reopening the database

`MemoryRetrievalJourneyTest.compareAcrossSessions` stored 256 eligible records across the seven areas, closed the database and reopened it. Thirteen queries had a target. Five required an empty result. The test checks the target ID among the first three hits and requires no hits on absent cases. It includes a time window, two languages, numbers, a correction and a deletion. Query order was fixed. The same small corpus informed development, so these results do not estimate general recall.

| Method | Target in first three | Correct empty result | Median time per query |
| --- | ---: | ---: | ---: |
| Literal substring | 4/13 | 5/5 | 2.74 ms |
| Bilingual lexical and typed filters | 13/13 | 5/5 | 45.28 ms |
| Prepared on-device vectors in RAM | 9/13 | 5/5 | 79.40 ms |
| AppSearch with synthetic vectors | 9/13 | 5/5 | 66.98 ms |
| Complete private recall path | 13/13 | 5/5 | 124.71 ms |

The first four methods start from prepared data. The complete path also enforces scope and reads the vault. The vector comparisons used a similarity cutoff of 0.82. The lexical path alone matched every target in this sample. The sample does not establish a quality benefit from embeddings.

Preparing 256 private records in RAM took 14.72 seconds. The AppSearch comparison took 14.47 seconds and ran second. Both used the bundled 164,626,432-byte model with 768 dimensions and unchanged quantization. No private records went to AppSearch. The test observed zero records to rebuild on an unchanged pass, one after an edit and zero after deletion. The superseded and deleted content no longer matched. Peak resident memory for this separate workload was 576.34 MiB.

A second workflow created 526 records and reopened the archive. It checked the full ticket number against a longer number and a different prefix. It also checked a numeric prefix and a code that starts with a known search term. The first run returned three candidates for the exact ticket. After changing candidate selection, only the requested record matched. An edit removed the old key. Deletion followed by reopening produced no match. The check covered the library, a private answer, disclosure review and phone-action lookup. Both the emulator and the Fold passed. This is a separate correctness check and is excluded from the latency table.

Preparation is optional and available in the foreground. An interactive query can embed at most 16 new candidates. Session preparation covers at most 512 records. Large libraries can therefore have incomplete semantic coverage. Literal and lexical retrieval remain available.

## Limits and next checks

The battery energy counter returned the unsupported value `Long.MIN_VALUE`. All 14 [Android power monitor](https://developer.android.com/reference/android/os/PowerMonitorReadings) readings stayed at zero at both endpoints of the instrumented runs. USB supplied power throughout. These readings cannot establish consumption or savings. Repeat both builds with an independent power meter or a device with working energy counters and controlled charging.

For this device, use 600 ms for opening 192 notes, 225 ms for the literal UI search, 15 seconds for preparing 256 records and 650 MiB for peak RSS as provisional regression alerts. They round up the observed high values. The separate improvement goal for UI search is the original 178 ms. Measure more runs before enforcing a release threshold. Next, test held-out paraphrases, distractors, conflicting revisions and more than 512 records on other hardware.

## Reproduce the run

The local delivery directory is `../outputs/alphy-memory-20261221` relative to the checkout. It contains the two baselines under `baseline/phone` and `baseline/power`. The latter also contains the original measurement sources. The final samples, launch output, APK fingerprints and test commands are under `acceptance/delivery-performance`. Each JSON file contains the raw samples. See `retrieval.json` for the expected presence, rank, hit count and latency of every method.

Use an isolated device or an authorized test package. The following commands assume the supplied side-by-side APK and its matching test APK are installed. Set `ANDROID_SERIAL` to that device. Keep the screen unlocked and open. Run the first group three times and save the JSON after each run.

```sh
qa=com.alpha.assistant.memoryqa
runner="$qa.test/androidx.test.runner.AndroidJUnitRunner"
adb shell am start -W -S -n "$qa/com.alpha.assistant.MainActivity"
adb shell am instrument -w -r -e windowOnly true -e class \
  'com.alpha.assistant.memory.MemoryContinuityTest#offlineArchiveMeasurements' "$runner"
adb exec-out run-as "$qa" cat files/memory-measurement.json
```

Run the retrieval comparison and identifier check once. Preserve the comparison JSON and the two-test runner log separately.

```sh
adb shell am instrument -w -r -e windowOnly true -e class \
  com.alpha.assistant.memory.MemoryRetrievalJourneyTest "$runner"
adb exec-out run-as "$qa" cat files/qa-retrieval.json
```
