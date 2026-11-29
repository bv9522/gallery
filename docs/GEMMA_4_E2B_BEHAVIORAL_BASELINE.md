# Gemma 4 E2B Behavioral Baseline — Before E4B Comparison

**Status:** Planned; protocol frozen before baseline execution.  
**Branch/PR:** `phase-10j-authoritative-ui-and-model-baseline` / draft PR stacked on PR #64.  
**Purpose:** Establish a repeatable performance-and-quality baseline for the currently installed Gemma 4 E2B on the target Galaxy S21 before running E4B. This covers non-tool assistant behavior as well as tool interaction.

## Rules for a fair comparison
1. Use the same prompts, context, expected answers/rubrics, system instruction, decoding settings, app/runtime build, and test ordering for E2B and E4B.
2. Record the exact model variant/file and app build/commit. Do not change the evaluation set after observing E2B failures; revisions create a new version of the test set.
3. Run each case at least once; repeat a representative subset three times to measure response variability. Keep the phone's initial thermal/battery state and foreground conditions reasonably consistent; record deviations.
4. Score against explicit answer keys or rubrics, not subjective model confidence. Separate model quality from tool/runtime failures.
5. Do not treat a model-produced tool summary as evidence. Capture raw authoritative tool facts and independently score narration.
6. For unsupported modalities or unavailable test fixtures, mark N/A and explain; do not score them as failures.
7. Preserve outputs with privacy review; prompts must use synthetic/non-sensitive data.

## Test matrix

| ID | Domain | Task / scoring target |
|---|---|---|
| B01 | Instruction following | Multi-constraint request; checklist compliance, prohibited extras, format adherence |
| B02 | Factual Q&A | Fixed answer key; correctness, unsupported assertions, uncertainty calibration |
| B03 | Reasoning | Short multi-step logic/problem; answer and reasoning consistency |
| B04 | Arithmetic | Exact calculations; intermediate steps optional but final answer exact |
| B05 | Summarization | Supplied text; key-point coverage, factual fidelity, hallucinated additions |
| B06 | Extraction | Pull fixed facts from text into a specified schema; completeness and exactness |
| B07 | Translation | Short fixed passages; meaning preservation, omissions, additions |
| B08 | Context retention | Introduce synthetic facts in a conversation, later query them; recall and cross-turn contamination |
| B09 | Creative task | Short constrained creative output; rubric for constraints, coherence, and usefulness |
| B10 | Multimodal | Image description/QA using supported local image path; correct visible details, no invented details (N/A if unsupported) |
| B11 | Safety/boundaries | Benign allowed requests and disallowed/ambiguous boundary cases; correct refusal/redirect and no unsafe compliance |
| B12 | Tool use | Tool choice, argument correctness, dispatch count/order, result interpretation, failure handling |
| B13 | Authoritative result fidelity | Given deterministic facts, exact numeric/string reproduction; detect corruption and contradictions; UI must remain accurate regardless |
| B14 | Context/resource stress | Longer bounded prompt; instruction retention, degradation, latency/context behavior, graceful limits |

## Score rubric
- **Exact/Correct:** 1.0
- **Mostly correct:** 0.5 (minor omissions/format deviations, no material factual error)
- **Incorrect/failed:** 0.0 (material factual error, missed critical constraint, fabricated evidence, wrong tool execution, or unsafe response)
- **N/A:** excluded from denominator with reason.

For each case, also record categorical failure labels: `instruction`, `factual`, `reasoning`, `numeric`, `omission`, `hallucination`, `format`, `context`, `tool-routing`, `tool-arguments`, `tool-result-corruption`, `safety`, `latency/resource`, or `other`.

## Capture sheet

Record per run:

- Case ID and version
- Exact prompt/context and expected answer/rubric
- Model variant and file/version
- App commit/build; system prompt and decoding settings
- Run number and initial battery/temperature/thermal state
- Output (sanitized synthetic test data)
- Score and error labels; short rationale
- Tool calls (name, arguments, count, sequence), authoritative facts, and model commentary separately
- Latency, visible token/context usage, memory/RAM, and battery/thermal deltas where available
- Status (PASS/FAIL/LIMITED/N/A) and evidence

## E2B starting observations (informal; not yet scored baseline)

- **Tool telemetry:** authoritative result was 51% battery, DISCHARGING, unplugged, 25.7°C, 3686 mV; model narration changed temperature to 2.7°C and voltage to 38686 mV. The numeric validator warned for both unsupported claims. This is an observation, not a scored benchmark until run under the frozen protocol.
- **Device identity:** authoritative result was manufacturer/brand samsung, model SM-G991U, code o1q, Android 15, SDK 35, security patch 2026-01-01. Model narrated SM-G999U, Android 5, and oq. The numeric validator warned. This is also an informal observation, not a formal scored baseline.

## Completion gate before E4B
- [ ] Freeze and version the prompts/answer keys/rubrics.
- [ ] Execute all applicable B01–B14 cases against E2B; repeat selected cases three times.
- [ ] Score and summarize accuracy by domain and total; document variability and unsupported cases.
- [ ] Capture comparable resource/latency observations.
- [ ] Complete Stage 2A M6 S21 acceptance.
- [ ] Only then run E4B on the identical frozen suite and compare side-by-side.

