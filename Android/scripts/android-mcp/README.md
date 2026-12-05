# Android MCP roadmap test runner

From the `Android` directory, in Windows PowerShell 5.1 or PowerShell 7:

```powershell
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -List
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 01 -DryRun
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 01 -Tier Device -PendingDevice -DryRun
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 00
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 01
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 02 -Tier PC
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -Chunk 01 -AggregateOnly -PriorRunDirectory '<PC-run-directory>','<S21-run-directory>'
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -TestId T01-07
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -TestId T07-05a,T07-05b,T07-05c
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -All
.\scripts\android-mcp\Invoke-AndroidMcpTests.ps1 -All -IncludeSupplementary
```

`-Chunk` accepts `00`–`11`. Multiple explicit IDs can be supplied as a comma-separated list, e.g. `-TestId T04-07,T10-42`. `-All` runs all mapped, eligible methods for numbered cases, **not** the complete unfiltered Gradle suite, human acceptance, or the release gate. `-IncludeSupplementary` adds the supplementary entries for the selected scope; an explicit supplementary `-TestId` works without it. `-Tier All` is the default. `-PendingDevice` requires `-Tier Device` and restricts the selected scope to cases explicitly marked `devicePending: true` in the manifest. This is the reviewed-evidence queue: it excludes already accepted device coverage such as T01-07, even when selecting its entire chunk. Set the flag back to true whenever the mapped instrumentation test or the relevant transport implementation changes. Clear it only after reviewing fresh exact-method AndroidJUnitRunner PASS evidence; a successful build, skipped method, or PC pass is not sufficient. `-DryRun` lists exact methods, deduplication, execution locations and conditional prerequisites without running Gradle, probing the phone or writing evidence. Use `-List` to see the full acceptance/prerequisite descriptions. Review the plan before running on the S21.

## PC vs. S21

- **PC:** Configure the project SDK and a compatible Java installation (`JAVA_HOME` or `java.exe` on `PATH`). The wrapper in `Android/src` runs `:app:testShizukuDebugUnitTest` once for the selection. The run-local `pc.init.gradle` uses the same include-pattern API as repeated `--tests` arguments, without the Windows command-line length limit. Only the test task is forced fresh; Gradle can reuse the daemon and build dependencies. XML and HTML go directly into this run's directory.
- **S21:** Preflight discovers ADB from `local.properties`, SDK environment variables, the standard Windows SDK location, or `PATH`. Only an online Samsung Galaxy S21 `SM-G991U` with API 35+, arm64 and foreground Android user 0 is accepted. Specify `-DeviceSerial <serial>` if more than one eligible phone is online. Termux tests check the package, RUN_COMMAND service and existing Gallery permission; the existing transport checks its private configuration/utilities where applicable. Shizuku tests check manager discovery and server process; the existing test assumptions check binder and caller authorization before I/O. Rish identities/errors and real Gemma interactions are not automated by this runner.
- **Deployment:** One Gradle invocation assembles the Shizuku target and instrumentation APKs. The runner verifies the installed app APK is byte-identical to that target before deployment; if it isn't, use the separate owner-approved signed in-place Gallery update. The runner **never updates, uninstalls or clears Gallery**. Only the matching test APK may be installed in place (`-r -t`, no grant/downgrade); it is reused when its hash already matches. The runner verifies identities again before dispatch and uses `adb -s` on every device command. This intentionally avoids potential installer/cleanup behavior in the broad `connected…AndroidTest` task. The existing AndroidJUnitRunner receives one comma-delimited list of exact `class#method` filters. No packages, permissions, Android settings, Termux configuration, Shizuku state or special access are changed to satisfy prerequisites. Use only synthetic test fixtures; no personal data is needed.

A failed or blocked batch does not prevent independent results from being collected. No switch skips preflight. Do not run another deployment/test tool on the same S21 while this runner is using it.

**Cross-run aggregation:** `-PriorRunDirectory` imports exact-method results from earlier run folders and re-reads the original JUnit XML or AndroidJUnitRunner stream. Normal execution imports only methods excluded by the current `-Tier`, then runs the selected tier. To combine two already-completed tiers without rerunning either one, use `-Tier All` (the default) with `-AggregateOnly` and pass each prior run directory. Aggregate-only mode performs no Gradle, ADB, APK, or phone operation; any required method without validated prior evidence remains `NOT EXECUTED`, so the result stays incomplete. Every source run and the current checkout must have the same branch, exact commit, clean worktree, schema and variant. Duplicate method evidence, missing raw files, summary/raw-result mismatches, or differing commits are rejected. Do not relax commit matching: a changed production implementation can invalidate an earlier test result.

## Case classification and completion gates

Every manifest case has an explicit `automationClass` and `completionGate`:

| Automation class | Completion gate |
|---|---|
| `AUTOMATED` | Every required mapped PC/JVM or instrumentation method has exact PASS evidence. |
| `HYBRID` | Every mapped automated method passes **and** the owner confirms the remaining real-device/model interaction. |
| `NOT IMPLEMENTED` | The mapped tests are absent or incomplete; the missing coverage must be implemented or explicitly resolved before acceptance. |

Runtime case status is separate from automation class. The runner reports `AUTOMATED`, `HYBRID`, `NOT IMPLEMENTED`, `BLOCKED`, `FAIL`, `SKIPPED`, or `NOT EXECUTED`. It never invents `OWNER ACCEPTED`: Brian must explicitly confirm the required S21/model/visual check, after which the owner acceptance and evidence are recorded in the roadmap. A successful PC run alone can never satisfy a hybrid gate.

**Execution order:** for each chunk, run every mapped `PC` method first (including supplementary cases when required), reconcile exact-method evidence, and only then run mapped `Device` methods or perform real Gemma/owner acceptance. Do not repeat a method with valid recorded evidence merely because it was excluded by the other tier. Keep the source tree/commit unchanged between PC and Device runs if importing same-commit prior evidence; update the roadmap after the chunk's tier runs and owner confirmations are complete.

## Results and evidence

| Status | Meaning |
|---|---|
| `PASS` / `FAIL` | Exact method outcome from fresh JUnit XML or AndroidJUnitRunner's per-method instrumentation status, not a successful build. |
| `BLOCKED` | A prerequisite or safe deployment condition was not met. |
| `SKIPPED` | The runner explicitly ignored the method or a JUnit assumption excluded it. |
| `NOT EXECUTED` | An existing method was tier-excluded or lacks usable execution evidence. |
| `NOT IMPLEMENTED` | No mapped executable requirement, or existing mapped tests cover only part of the requirement. This does not change historical roadmap acceptance or N/A decisions. |
| `HYBRID ACCEPTANCE REQUIRED` | The mapped tests passed, but documented owner, device, or accessory acceptance remains. |

Cases show each required method. A PC pass is not an S21 pass; a blocked, skipped or tier-excluded required method never produces a case pass. Exit codes: `0` success, `1` mapped test failure, `2` incomplete/blocked/skipped, `3` input, runner or evidence failure (takes precedence; individual test outcomes are retained). `-AllowIncomplete` allows a zero exit for missing or human coverage and intentional tier exclusions only. It does **not** forgive blocked/skipped/missing results for selected executable methods, test failures or evidence errors, and never changes displayed statuses.

Run evidence is under `Android/build/reports/android-mcp-runs/<run-id>/`, or specify `-OutputDirectory`. Each run writes `summary.md`, `summary.json`, `test-results.csv`, raw per-command stdout/stderr, APK metadata/hashes when built, and original JVM XML/HTML when generated. For S21 runs the raw instrumentation status stream is the authoritative equivalent; this path does not generate AGP connected XML/HTML or per-method timings. The runner does not collect general logcat or full package/permission dumps from the personal phone. Keep raw logs local and review them before sharing; test assertion or build output can contain environment details.

Copy the `BEGIN/END ANDROID MCP TEST RUN` block into ChatGPT or DeepAI Code. Add `-CopySummary` to copy it to the Windows clipboard, or redirect standard output to a text file. The block includes method and case statuses, what remains unverified, prerequisite failures and runner/evidence errors. Use `summary.json` for automation, including the exact task arguments and device serial when identified.

## Add a mapping

Edit `test-manifest.json`. Add a `tests` entry keyed `ShortClass#method` with the exact fully qualified Kotlin class, `@Test` method, source set, tier and prerequisite gate. Reference that key from one or more case rows; shared keys run once. `profiles` define build tasks and execution locations. `coverage` is `Automated` only when the mapped methods cover the requirement, `Hybrid` for a mapped portion plus owner acceptance, `Partial` for a missing automated portion, or `Manual`/`Unmapped` for cases without a mapping. Record the remaining gap and use the roadmap as the authority for acceptance. Each row also has a `deviceSuitability`, `suitabilityReason`, and `devicePrerequisites`; these are triage labels, not execution authorization or a substitute for exact test-source review. The current 198 numbered rows classify as 12 existing device mappings, 21 Android instrumentation candidates, 15 PC/JVM-only, 9 model-mediated, 9 conditional hardware/permission, 69 owner-manual, and 63 unmapped/requires-design. Candidate rows require new test-local synthetic fixtures and a safety review before adding an executable mapping. Conditional prerequisites may be observed but must never be created by the runner. New device mappings must be reviewed for synthetic fixtures, privileges, provider gates and safe setup; don't merely add a new gate string. The runner intentionally rejects real-Gemma executable mappings until a supported preflight and fixture policy exists. At the 2026-12-05 checkpoint the manifest maps 220 exact methods: 203 PC JVM and 17 S21 methods. Twelve numbered cases have at least one S21 method; the remaining 186 are not S21-mapped (many have PC-only coverage and 78 have no mapped methods). New additions in `AndroidFrameworkReadOnlyInstrumentedTest` and the four T01 Termux transport methods are compile-only until separately authorized and observed on the phone. The four T01 methods are model-free: they call the Termux client directly and never create a Gemma session. Their existing Termux package/RUN_COMMAND prerequisites are observed, never granted or changed by the runner. Run `-List` and the affected chunk's `-DryRun` to validate references and source methods before executing.
