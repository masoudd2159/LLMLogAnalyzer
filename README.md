# LLMLogAnalyzer

A thesis-oriented framework for **line-level anomaly detection in Blue Gene/L (BGL) system logs**, using a frozen pretrained Qwen3.5:35B model through local Ollama inference, without fine-tuning on BGL.

The completed full-dataset experiment compares **Hybrid Rule Guard + LLM** against **Prompt-only LLM** on **4,747,963 records**. Hybrid reduced false-positive alerts by **42.79%**, achieved **99.262% recall**, and avoided **5,007 direct LLM calls**. Its trade-off was **2,570 false negatives**, versus zero in Prompt-only.

> **Prompt-only is the control path:** both methods use the same parser, label isolation, normalization, canonical templates, metadata-aware template keys, and template cache. Hybrid adds Rule Guard on cache misses; Prompt-only sends cache misses to the shared LLM. Prompt-only does not send every raw log line to the model.

Selected final summaries and figures are published in [`result/`](result/). They describe one completed experiment, with provenance discrepancies and incomplete archival evidence documented under [Reproducibility](#reproducibility).

## Contents

- [Overview](#overview)
- [Thesis Context](#thesis-context)
- [Research Question](#research-question)
- [Research Contributions](#research-contributions)
- [System Architecture](#system-architecture)
- [Experimental Design](#experimental-design)
- [Dataset and Label Isolation](#dataset-and-label-isolation)
- [Log Normalization and Canonical Templates](#log-normalization-and-canonical-templates)
- [Template Cache](#template-cache)
- [Rule Guard](#rule-guard)
- [Shared LLM Prompt and Output Contract](#shared-llm-prompt-and-output-contract)
- [Model Configuration](#model-configuration)
- [Experimental Environment](#experimental-environment)
- [Final Experimental Results](#final-experimental-results)
- [Result Visualizations](#result-visualizations)
- [Result Artifacts](#result-artifacts)
- [Technology Stack and Project Structure](#technology-stack-and-project-structure)
- [Requirements](#requirements)
- [Installation](#installation)
- [Configuration](#configuration)
- [Smoke Test](#smoke-test)
- [Full Thesis Experiment](#full-thesis-experiment)
- [Validation](#validation)
- [Generated Output](#generated-output)
- [Troubleshooting](#troubleshooting)
- [Reproducibility](#reproducibility)
- [Reproduction Checklist](#reproduction-checklist)
- [Limitations](#limitations)
- [Threats to Validity](#threats-to-validity)
- [Future Work](#future-work)
- [Citation](#citation)

## Overview

LLMLogAnalyzer parses labelled BGL logs, constructs label-free canonical model inputs, reuses template decisions, and optionally resolves recognized patterns through a deterministic Rule Guard. Unresolved records reach a shared prompt and schema-constrained local model request. Predictions are validated, persisted with provenance in MongoDB, and evaluated at the individual-record level. Run-scoped services generate metrics, audit reports, charts, and comparisons.

This is an academic research implementation. Classification and execution results apply to the recorded dataset, model, protocol, hardware, and configuration.

## Thesis Context

**Persian title:** بهبود تشخیص ناهنجاری‌ها در لاگ‌های سیستمی مبتنی بر مدل‌های زبانی بزرگ با بهره‌گیری از مهندسی پرامپت

**English translation:** Improving Anomaly Detection in System Logs Using Large Language Models and Prompt Engineering

- **Author:** Masoud Dabbaghi
- **Degree:** M.Sc. in Computer Engineering – Software Engineering
- **University:** Islamic Azad University, Science and Research Branch, Tehran
- **Advisor:** Dr. Mohammadreza Alizadeh

## Research Question

Can a controlled hybrid architecture preserve high anomaly-detection quality while reducing false-positive alerts, direct LLM calls, token consumption, execution time, and inference workload, without fine-tuning the model?

The comparison measures classification quality and computational efficiency together. Local token and runtime measurements indicate resource use; the published artifacts do not measure monetary inference cost.

## Research Contributions

- A controlled Hybrid Rule Guard + LLM architecture with a Prompt-only control using the same frozen pretrained model, shared prompt, and inference settings.
- Ground-truth isolation, BGL-aware normalization, canonical model inputs, and metadata-aware template caching for large-scale reuse.
- A conservative, domain-specific deterministic Rule Guard that returns traceable decisions or delegates unresolved templates to the LLM.
- Structured JSON output and explicit validation; invalid responses remain `INVALID` and are never silently mapped to a binary class or admitted to the cache.
- Run provenance, separate MongoDB databases, one evaluation per source record, and independent cache reset for each method.
- Full-dataset evaluation over 4,747,963 records, covering final quality, direct-decision quality, cache origins, LLM calls, tokens, latency, runtime, and throughput.
- Reproduction scripts and an implemented artifact/checksum and paired-validation pipeline. The selected published snapshot contains only part of that pipeline's full audit output.

## System Architecture

```mermaid
flowchart TD
    A["BGL.log"] --> B["Parser and ground-truth isolation"]
    B --> C["Shared BGL-aware normalization"]
    C --> D["Canonical template and metadata key"]
    D --> E{"Run-local template cache"}
    E -->|Hit| K["Final prediction"]
    E -->|Miss in Hybrid| F["Rule Guard"]
    E -->|Miss in Prompt-only| H["Shared LLM prompt and settings"]
    F -->|Resolved| K
    F -->|Unresolved| H
    H --> I["Qwen3.5:35B via local Ollama"]
    I --> J["JSON validation"]
    J -->|Valid binary output| V["Prediction and shared cache admission"]
    J -->|Invalid output| X["Explicit INVALID outcome"]
    V --> K
    X --> K
    K --> L["Evaluation and MongoDB persistence"]
    B -.->|Isolated label for evaluation only| L
    L --> M["Metrics, artifacts, charts, and comparison"]
```

Valid direct decisions can establish cache entries. `decisionSource` records `LLM`, `TEMPLATE_GUARD` (Rule Guard), or `TEMPLATE_CACHE`. A cache hit retains `cacheSource=LLM` or `cacheSource=TEMPLATE_GUARD`, identifying the decision that originally established the entry; reuse does not erase its provenance.

## Experimental Design

### Hybrid Rule Guard + LLM

`BGL_TEMPLATE_GUARD=true`: template cache → on a miss, Rule Guard → if unresolved, shared LLM. The guard evaluates only canonical normalized messages and receives no ground-truth label.

### Prompt-only LLM

`BGL_TEMPLATE_GUARD=false`: template cache → on a miss, shared LLM. This control retains all shared preprocessing and caching, and isolates the intended effect of inserting Rule Guard.

### Controlled Variables

Both paths share the BGL input and order, parser, ground-truth isolation, normalization, canonical-template algorithm, metadata-key algorithm, cache policy, LLM prompt, model/digest, generation settings, JSON output contract, validation, persistence, metrics, and artifact services. Each method starts with an independently empty cache and uses its own MongoDB database.

The intended treatment difference is Rule Guard alone. Published run files contain identical stored prompt strings and model settings. Historical component identifiers and commit records are incomplete or inconsistent, so complete identity with the current source cannot be established from this snapshot.

Hybrid ran first (`methodOrder=1`), followed by Prompt-only (`methodOrder=2`). Runtime measurements are observational and were not counterbalanced.

## Dataset and Label Isolation

The classification unit is **one individual log record**, with no preceding/following-record or temporal context. The input is `data/BGL/BGL.log`; the recorded experimental path was `/work/LLMLogAnalyzer/data/BGL/BGL.log`.

| Dataset property | Final evaluation |
|---|---:|
| Dataset | Blue Gene/L (BGL) |
| Scope | `FULL_DATASET` |
| Total records | 4,747,963 |
| Normal records | 4,399,503 (92.661%) |
| Anomaly records | 348,460 (7.339%) |
| Parser errors, each method | 0 |
| Coverage, each method | 100% |

BGL's source label `-` maps to `NORMAL`; other source labels map to `ANOMALY`. The parser retains source ordering and a one-based `recordIndex`.

**The source label is isolated from every prediction stage.** Ground truth scores the completed prediction and supports post-classification audits. It is not used in normalization, canonical-template construction, Rule Guard routing, cache admission, prompt/model input, or prediction. Although the parser computes the truth mapping before routing, classification services do not consult it to decide a class. Raw labelled records are persisted for traceability; the model receives constructed label-free `LOG_TEMPLATE` input.

The bootstrap checks the configured BGL archive MD5; Java preflight computes the actual log SHA-256 and counts raw/parsed lines and parser errors. Dataset identities appear under [Reproducibility](#reproducibility).

## Log Normalization and Canonical Templates

[`BglTemplateExtractor`](src/main/java/masoud/dabbaghi/llmloganalyzer/service/BglTemplateExtractor.java) implements `BGL_NORMALIZATION_V1`, `LOG_TEMPLATE_CANONICAL_V1`, and `BGL_TEMPLATE_KEY_V1` in current source.

It replaces variable node identifiers, unit identifiers, hexadecimal values, IP addresses, dates, paths, floating-point values, and integers with canonical placeholders, then collapses whitespace. Selected exit codes and diagnostic status fields preserve zero/non-zero distinctions through `<ZERO>` and `<NON_ZERO>` rather than losing their operational meaning through generic number replacement.

With metadata enabled, the template key includes category, component, severity, and normalized message. Canonical model input carries the same fields; metadata is upper-cased and keys are lower-cased. The execution cache key also includes prompt version and model name. The intended invariant is:

```text
same template key → same canonical model input
```

Concrete raw examples do not seed decisions. Shared normalization contains BGL domain knowledge and belongs to both methods. The historical run files confirm metadata keys were enabled, but omit these component-version identifiers.

## Template Cache

The cache is a concurrent, run-local, in-memory execution mechanism. It is cleared and checked empty before every independent experiment. MongoDB still receives one evaluation per record, so final metrics reflect all records rather than only distinct templates.

Current source uses `VALID_LLM_TEMPLATE_CACHE_V1`: a valid binary LLM output for a non-empty canonical template can be cached after validation. The Rule Guard is not consulted to approve an LLM cache entry. Direct guard decisions can also enter the cache when enabled. **Invalid LLM outputs never enter the cache.**

A cache entry reuses a validated template-level decision; the cache is not a third classifier. An incorrect initial decision can propagate to repeated records. Cache hits, direct-decision counts, observed templates, and final cache size measure different things: a direct decision is not necessarily a new unique template or a successful cache admission.

## Rule Guard

[`BglTemplateGuard`](src/main/java/masoud/dabbaghi/llmloganalyzer/service/BglTemplateGuard.java) is versioned `BGL_RULE_GUARD_V2` in current source. The snapshot does not record its historical version, so V2 is an implementation identifier rather than a confirmed run identifier.

The Hybrid-only guard evaluates canonical normalized messages using named BGL-specific patterns. Examples include non-zero exit codes and explicit operational failures, standalone diagnostic/register fields, corrected conditions, and selected retryable or user/environment conditions. It does not classify solely because a record contains “error” or “failed”; unresolved messages fall through to the shared LLM. These rules target selected high-confidence patterns, not universal log classification, and their observed accuracy is evaluated rather than assumed.

[`guard_rule_catalog.csv`](src/main/resources/thesis/guard_rule_catalog.csv) records rule names, predictions, families, rationale, development source, and pre-final-development status. It is a development provenance catalog, not final results. Current artifact services generate run-specific guard summaries; those summaries are absent from `result/`.

Direct guard decisions retain named-rule provenance. Repeated templates can subsequently be served through cache entries with a guard origin.

## Shared LLM Prompt and Output Contract

Both methods use the same prompt within their comparison. It asks for binary normal/anomaly classification using only observable evidence in the current record, without surrounding context or class prevalence. Severity or one keyword alone is insufficient; reasons must refer to record evidence.

| Prompt identity | Evidence |
|---|---|
| Published run `promptVersion`, both methods | `BGL_PROMPT_V1` |
| Current source version | `LOG_BINARY_SHARED_V1` |
| Current source prompt SHA-256 | `42807a5ad6432b17dac80f59509b59ad123a3790c87d6f5f43d53eb4508156a7` |

This SHA-256 is verified from the current Java text block; it is **not a confirmed historical run hash**. Published runs store the same flattened, escaped prompt representation but omit `promptSha256`; the manifest also omits shared-prompt identity. Do not substitute current source identifiers for the recorded `BGL_PROMPT_V1`.

[`PromptGenerator.java`](src/main/java/masoud/dabbaghi/llmloganalyzer/service/PromptGenerator.java) contains current instructions. [`CallModelAi.java`](src/main/java/masoud/dabbaghi/llmloganalyzer/service/CallModelAi.java) sends a system prompt and label-free user input with JSON Schema constraints.

The full prompt below is copied from the **current source** text block, with Java incidental indentation removed. It is shared by both current inference paths; it does not establish the historical run hash.

<details>
<summary>Full shared classification prompt</summary>

```text
You are a binary classifier for individual system log records.

OBJECTIVE AND LABELS

Classify the current log record using only the observable evidence contained in that record.

normal = routine operation, informational or diagnostic state, corrected or retryable
condition, or a user/environment condition that does not indicate an actual unresolved failure.

anomaly = evidence that a system component, runtime, storage, network, communication channel,
service, process, or job failed, became unavailable, terminated unexpectedly, or entered a
clearly abnormal operational state.

CLASSIFICATION INSTRUCTIONS

- Evaluate only the current record.
- Do not assume context from preceding or subsequent records.
- Use the available fields and message content only as evidence contained in the current record.
- Do not classify a record solely from severity, category, or the presence of a single keyword.
- Base the prediction on the combined evidence available in the record.
- Distinguish diagnostic or informational state reporting from an actual failure condition.
- Treat corrected, recovered, or explicitly retryable conditions as normal unless the record
  also contains clear evidence of an unresolved failure.
- Do not use dataset class frequency, class prevalence, or information not contained in the record.
- Do not infer consequences or failure impact that are not supported by the observable evidence.
- Apply the same decision criteria consistently to every record.

OUTPUT CONTRACT

Return exactly one compact JSON object and no Markdown, commentary, or surrounding text:

{"prediction":"normal|anomaly","confidence":0.0,"reason":"short evidence-based explanation","category":"hardware|software|network|storage|job|diagnostic|environment|unknown"}

prediction must be exactly normal or anomaly.

confidence must be a JSON number from 0.0 through 1.0.

reason must be at most one short sentence and must refer only to observable evidence
from the current record.

category must be exactly one of:
hardware, software, network, storage, job, diagnostic, environment, unknown.

Do not provide hidden reasoning, chain-of-thought, intermediate analysis, or alternative answers.
```

</details>

A valid response has exactly these four fields (illustrative example):

```json
{
  "prediction": "normal",
  "confidence": 0.95,
  "reason": "The record reports a corrected condition.",
  "category": "hardware"
}
```

`prediction` is `normal` or `anomaly`; `confidence` is a finite JSON number in [0, 1]; `reason` is non-empty and at most 240 characters; `category` is one of `hardware`, `software`, `network`, `storage`, `job`, `diagnostic`, `environment`, or `unknown`. Extra or missing fields and unsupported values fail validation. Current parsing tolerates whitespace and one enclosing Markdown fence, while the prompt requests compact JSON only.

Malformed/truncated JSON, incomplete/API-failed responses, or failed semantic validation produce explicit `INVALID` outcomes. They are excluded from TP/TN/FP/FN and reported separately through `invalidTotal` and `invalidRate`. Transient transport failures, timeouts, HTTP 429, and HTTP 5xx can be retried; invalid semantic output is persisted rather than retried.

## Model Configuration

Recorded settings are shared by both methods; streaming and JSON Schema behavior are verified in current source.

| Setting | Value |
|---|---|
| Model / inference | Qwen3.5:35B (`qwen3.5:35b`), local Ollama |
| Fine-tuning on BGL | None |
| Temperature / top-p / repeat penalty | 0 / 0.9 / 1.0 |
| Seed | 42 |
| Context / maximum output tokens | 8,192 / 160 |
| Thinking / streaming | Disabled / disabled |
| Output | `format=json`; current client submits a JSON Schema |
| Template cache / metadata in key | Enabled / enabled |
| Validate before cache | Enabled |
| Rule Guard | Hybrid enabled; Prompt-only disabled |
| Keep alive | 30 minutes |
| Connect / response timeout | 10 seconds / 15 minutes |
| Retry attempts | 3 total; exponential backoff from 2 to 15 seconds |

The exact model digest is recorded in the manifest and both runs under [Reproducibility](#reproducibility). A model tag alone does not identify the frozen weights. Fixed settings improve repeatability but do not guarantee bit-identical outputs on every serving stack.

## Experimental Environment

Sources: [`execution_environment.json`](result/execution_environment.json), [Hybrid run environment](result/hybrid/run_environment.json), and [Prompt-only run environment](result/prompt_only/run_environment.json).

| Component | Recorded environment |
|---|---|
| OS / architecture | Ubuntu 22.04.5 LTS / x86_64 |
| Kernel | Linux 6.12.90-120.164.amzn2023.x86_64 |
| CPU | Intel Xeon Platinum 8488C, 192 logical CPUs |
| Host RAM | 2,147,443,826,688 bytes (approximately 2.147 TB) |
| GPU / memory | NVIDIA H200 / 143,771 MiB |
| NVIDIA driver | 595.71.05 |
| Java | OpenJDK 17.0.20 |
| Maximum JVM memory | 32,178,700,288 bytes (approximately 29.97 GiB) |
| Framework | Spring Boot 3.5.0, verified in `pom.xml` |
| Maven | 3.9.9 |
| MongoDB | 8.0.30 |
| Ollama | 0.34.0 |
| Python | 3.10.12 |
| Model | Qwen3.5:35B |

> Runtime and throughput are environment-dependent and must be interpreted in the context of this hardware/software stack. Host RAM and maximum JVM memory are separate measurements.

## Final Experimental Results

The manifest marks batch `a38d2f80-e425-4896-ba04-04e40528f500` as `COMPLETED`, `officialThesisRun=true`, and `FULL_DATASET`. Both runs cover all 4,747,963 records with zero parser errors. The batch spans September 10–11, 2026 (UTC).

Values below come from published JSON, with percentages rounded to three decimals unless otherwise stated. The results describe this completed batch; its archival and provenance limitations remain explicit.

### Classification Performance

Anomaly is the positive class. `pp` means percentage points; MCC is a coefficient.

| Metric | Hybrid | Prompt-only | Hybrid − Prompt-only |
|---|---:|---:|---:|
| Accuracy | 98.766% | 97.938% | +0.828 pp |
| Precision | 86.066% | 78.070% | +7.996 pp |
| Recall | 99.262% | 100.000% | -0.738 pp |
| F1 | 92.194% | 87.685% | +4.510 pp |
| Specificity | 98.727% | 97.775% | +0.952 pp |
| Balanced accuracy | 98.995% | 98.888% | +0.107 pp |
| FPR | 1.273% | 2.225% | -0.952 pp |
| FNR | 0.738% | 0.000% | +0.738 pp |
| NPV | 99.941% | 100.000% | -0.059 pp |
| MCC | 0.9180 | 0.8737 | +0.0443 |

Accuracy uses valid outputs. Undefined zero-denominator ratios are reported as 0.0 by the implementation. Balanced accuracy averages recall and specificity; MCC provides an additional measure for the imbalanced dataset. An always-normal classifier would obtain approximately 92.661% accuracy and zero anomaly recall from these class counts; the current full-batch pipeline exports a separate baseline report, which is absent from the selected snapshot.

### Confusion Matrix and Error Trade-off

| Outcome | Hybrid | Prompt-only |
|---|---:|---:|
| True positive (TP) | 345,890 | 348,460 |
| True negative (TN) | 4,343,503 | 4,301,620 |
| False positive (FP) | 56,000 | 97,883 |
| False negative (FN) | 2,570 | 0 |
| Total classification errors (FP + FN) | 58,570 | 97,883 |

Hybrid reduced FP by **41,883 (42.79%)** and total errors by **39,313 (40.16%)**, while maintaining **99.262% recall**. Prompt-only detected every labelled anomaly in this run but generated more false-positive alerts. Hybrid introduced 2,570 false negatives; it did not improve every measure.

### Output Validity

Each method has **4,747,963 valid final outputs**, **0 invalid outcomes**, and **100% valid response rate**. This includes cached and guard predictions; it is not a statement that every record invoked the LLM. Direct LLM outputs also have zero invalid outcomes in the published summaries.

### Decision Sources and Template Cache Results

Sources: per-method `decision_sources_summary.json` and `bgl_experiment_runs.json`.

| Execution measure | Hybrid | Prompt-only |
|---|---:|---:|
| Total records | 4,747,963 | 4,747,963 |
| Cache hits | 4,637,564 | 4,637,564 |
| Cache hit rate | 97.675% | 97.675% |
| Direct decisions | 110,399 | 110,399 |
| Direct-decision share of records | 2.325% | 2.325% |
| Direct LLM calls | 105,392 | 110,399 |
| Direct Rule Guard decisions | 5,007 | 0 |
| Cache hits originating from LLM | 3,742,007 | 4,637,564 |
| Cache hits originating from Rule Guard | 895,557 | 0 |
| Records requiring no direct LLM call | 4,642,571 (97.780%) | 4,637,564 (97.675%) |
| Observed template count | 46,634 | 46,634 |
| Recorded template-label conflicts | 0 | 0 |
| Final cache size | 46,615 | 46,632 |
| LLM-created cache entries | 41,608 (89.259%) | 46,632 (100%) |
| Rule-Guard-created cache entries | 5,007 (10.741%) | 0 |
| Non-cached LLM results | 63,784 | 63,767 |

In Hybrid, LLM accounts for **95.465%** of direct decisions and Rule Guard for **4.535%**. Direct guard decisions are only **0.105%** of all records, but guard-origin cached decisions serve a further 895,557 records. These are reuse counts, not additional direct guard executions.

The non-cached-result counts and cache sizes are reported as recorded. The selected snapshot lacks template/admission audit rows needed to explain every excluded entry. Zero observed label conflicts is a post-classification audit result, not a label-based cache-admission criterion.

### Direct Decision Quality

Direct populations are descriptive within each method and are **not necessarily matched causal populations**. Their anomaly counts differ: 2,286 for Hybrid's direct population versus 3,108 for Prompt-only. Equal population sizes and equal cache-hit totals do not establish equal record membership. The primary comparison uses final outcomes over all source records.

| Direct population metric | Hybrid: all direct | Prompt-only: all direct / LLM | Hybrid: LLM | Hybrid: Rule Guard |
|---|---:|---:|---:|---:|
| Records | 110,399 | 110,399 | 105,392 | 5,007 |
| TP | 2,281 | 3,108 | 176 | 2,105 |
| TN | 101,478 | 106,295 | 98,594 | 2,884 |
| FP | 6,635 | 996 | 6,617 | 18 |
| FN | 5 | 0 | 5 | 0 |
| Accuracy | 93.985% | 99.098% | 93.717% | 99.641% |
| Precision | 25.583% | 75.731% | 2.591% | 99.152% |
| Recall | 99.781% | 100.000% | 97.238% | 100.000% |
| F1 | 40.725% | 86.190% | 5.047% | 99.574% |
| Specificity | 93.863% | 99.072% | 93.711% | 99.380% |
| FPR | 6.137% | 0.928% | 6.289% | 0.620% |
| FNR | 0.219% | 0.000% | 2.762% | 0.000% |
| NPV | 99.995% | 100.000% | 99.995% | 100.000% |
| Balanced accuracy | 96.822% | 99.536% | 95.474% | 99.690% |
| MCC | 0.4894 | 0.8662 | 0.1534 | 0.9927 |

All four populated direct groups have zero invalid outcomes. Hybrid's direct LLM subset has low precision (2.591%) and F1 (5.047%), while its Rule Guard subset has 99.152% precision and 99.574% F1. These groups contain different records and class mixtures; the guard result does not establish superior general classification capability. Prompt-only has no direct Rule Guard population (`applicable=false`); its zero-filled guard metrics are placeholders, not measured performance.

### LLM Call Reduction

Rule Guard avoided **5,007 direct LLM calls**, reducing calls from 110,399 to 105,392 (**4.535% relative reduction**). Both methods already avoid direct LLM invocation for 97.675% of records through template caching. The guard's incremental call reduction is measured against this cached control, not against 4.7 million uncached requests.

### Runtime and Throughput

| Execution measure | Hybrid | Prompt-only |
|---|---:|---:|
| Processing duration | 37,819,040 ms | 39,615,760 ms |
| Duration (hours:minutes:seconds) | 10:30:19.040 | 11:00:15.760 |
| Recorded mean response time per record | 7.865 ms | 8.239 ms |
| Throughput | 125.544 records/s | 119.850 records/s |

The recorded processing duration fell by **1,796,720 ms**, or **29 minutes 56.720 seconds (4.535%)**. Throughput increased by **4.751%**. The mean stored record response time is a separate metric from processing duration divided by record count; the latter includes broader loop/persistence overhead. Batch timestamps also include steps beyond the measured processing loop.

The workload reduction is consistent with avoiding some expensive LLM calls. Mean direct LLM response time is identical in the published summaries; the experiment does not show that the LLM itself became faster. Fixed execution order and the recorded environment limit causal interpretation of runtime differences.

### Token Usage

Sources: [Hybrid token summary](result/hybrid/token_usage_summary.json) and [Prompt-only token summary](result/prompt_only/token_usage_summary.json).

| Token measure | Hybrid | Prompt-only | Fewer tokens in Hybrid |
|---|---:|---:|---:|
| Prompt tokens | 134,316,237 | 140,697,380 | 6,381,143 |
| Output tokens | 4,158,908 | 4,356,491 | 197,583 |
| Total tokens | 138,475,145 | 145,053,871 | 6,578,726 |
| Mean total tokens per direct LLM call | 1,313.906 | 1,313.906 | Approximately 0 |

Total token processing decreased by **4.535%**. Every direct call has token metadata, with zero missing metadata in both summaries. Mean prompt/output tokens per call are approximately 1,274.444 / 39.461 in both methods; prompt median/p95 are 1,259 / 1,373, and output median/p95 are 40 / 46. Reduced aggregate workload comes primarily from fewer invocations, rather than smaller requests. No currency savings or energy measurements are reported.

### Direct LLM Latency

Machine-readable values are available in [`comparison_summary.json`](result/comparison/comparison_summary.json); no values are estimated from the figure.

| Direct LLM response time | Hybrid | Prompt-only |
|---|---:|---:|
| Mean | 354.325 ms | 354.325 ms |
| Median / p50 | 340 ms | 345 ms |
| p95 | 469 ms | 402 ms |
| p99 | 510 ms | 429 ms |

A p90 value is not published. Hybrid has slightly lower median latency and higher tail latency in these summaries. Direct LLM latency applies only to records reaching the model; it differs from the all-record system response-time average because most records use the cache. The method-specific LLM populations are not matched latency samples.

### Interpretation

Within this BGL experiment, Hybrid's final predictions reduce false-positive alerts and total errors while accepting a small loss of recall. Template caching dominates invocation avoidance in both methods; Rule Guard provides an additional 4.535% reduction in direct calls and tokens and establishes decisions that are reused for repeated templates. Final system performance reflects normalization, routing, cache reuse, and the LLM together, rather than isolated LLM capability.

## Result Visualizations

All 24 existing PNGs are represented below. JSON is authoritative for numerical values. Images are retained as published: chart titles and captions are not uniformly accurate.

### Main Comparison Figures

![Hybrid versus Prompt-only overall accuracy, precision, recall, and F1](result/comparison/01_overall_metrics_comparison.png)

![Hybrid versus Prompt-only TP, TN, FP, and FN counts](result/comparison/02_confusion_matrix_comparison.png)

![Hybrid versus Prompt-only false-positive and false-negative rates](result/comparison/03_fpr_fnr_comparison.png)

The next figure displays MCC multiplied by 100 for plotting. The coefficients are **0.9180** and **0.8737**, not percentages; balanced accuracy is a percentage.

![Balanced accuracy and scaled MCC comparison; MCC coefficients are reported in the results table](result/comparison/04_balanced_accuracy_mcc_comparison.png)

![Hybrid versus Prompt-only throughput in records per second and processing runtime in hours](result/comparison/06_throughput_and_runtime_comparison.png)

![Hybrid versus Prompt-only prompt, output, and total token consumption](result/comparison/08_token_usage_comparison.png)

<details>
<summary>Additional comparison figures</summary>

The direct-path figure's subtitle describes LLM-only records, but its Hybrid bars use **all direct decisions, including Rule Guard**. See the direct-decision table for separate LLM and guard results.

![Descriptive comparison of all direct-decision metrics, including Hybrid guard decisions](result/comparison/05_direct_path_metrics_comparison.png)

![Method-specific direct LLM p50, p95, and p99 response times in milliseconds](result/comparison/07_direct_llm_latency_percentiles.png)

</details>

<details>
<summary>Hybrid result gallery</summary>

Figure 06 uses different native units on one axis; bar heights across those measures are not directly comparable.

![Hybrid overall accuracy, precision, recall, and F1](result/hybrid/01_overall_classification_performance.png)

![Hybrid TP, TN, FP, and FN confusion counts](result/hybrid/02_confusion_matrix.png)

![Hybrid normal and anomaly ground-truth distribution](result/hybrid/03_ground_truth_class_distribution.png)

![Hybrid cache, direct LLM, and Rule Guard decision sources](result/hybrid/04_decision_source_composition.png)

![Hybrid direct LLM and Rule Guard quality metrics](result/hybrid/05_direct_llm_vs_rule_guard.png)

![Hybrid throughput, direct LLM mean response time, and runtime in native units](result/hybrid/06_performance_and_execution_efficiency.png)

![Hybrid template-cache hit and direct-decision counts](result/hybrid/07_template_cache_hit_rate.png)

![Hybrid prompt, output, and total token usage](result/hybrid/08_token_usage_summary.png)

</details>

<details>
<summary>Prompt-only result gallery</summary>

The first three images in this directory incorrectly retain **Hybrid** titles/captions; their classification counts match the **Prompt-only** JSON, and the ground-truth distribution is shared. The token chart also contains overlapping labels. Method attribution here follows the JSON and directory, not the embedded titles. Guard zeros in figure 05 indicate an unused route.

![Prompt-only overall accuracy, precision, recall, and F1](result/prompt_only/01_overall_classification_performance.png)

![Prompt-only TP, TN, FP, and FN confusion counts](result/prompt_only/02_confusion_matrix.png)

![Prompt-only normal and anomaly ground-truth distribution](result/prompt_only/03_ground_truth_class_distribution.png)

![Prompt-only cache, direct LLM, and Rule Guard decision sources](result/prompt_only/04_decision_source_composition.png)

![Prompt-only direct LLM and Rule Guard quality metrics](result/prompt_only/05_direct_llm_vs_rule_guard.png)

![Prompt-only throughput, direct LLM mean response time, and runtime in native units](result/prompt_only/06_performance_and_execution_efficiency.png)

![Prompt-only template-cache hit and direct-decision counts](result/prompt_only/07_template_cache_hit_rate.png)

![Prompt-only prompt, output, and total token usage](result/prompt_only/08_token_usage_summary.png)

</details>

## Result Artifacts

`result/` is the selected publication snapshot for the final reported batch: its JSON files share the same batch/run identities and its numbered figures summarize those results. It is not the complete raw archive produced at the absolute `results/thesis/<experimentBatchId>/` paths in the manifest, and it cannot satisfy the current full-batch validator on its own.

```text
result/
├── experiment_manifest.json
├── execution_environment.json
├── comparison/
│   ├── comparison_summary.json
│   └── 01_overall_metrics_comparison.png … 08_token_usage_comparison.png
├── hybrid/
│   ├── bgl_experiment_runs.json
│   ├── metrics_summary.json
│   ├── direct_metrics_summary.json
│   ├── decision_sources_summary.json
│   ├── token_usage_summary.json
│   ├── run_environment.json
│   └── 01_overall_classification_performance.png … 08_token_usage_summary.png
└── prompt_only/
    ├── bgl_experiment_runs.json
    ├── metrics_summary.json
    ├── direct_metrics_summary.json
    ├── decision_sources_summary.json
    ├── token_usage_summary.json
    ├── run_environment.json
    └── 01_overall_classification_performance.png … 08_token_usage_summary.png
```

Ellipses represent the eight numbered PNGs in each directory; every exact filename appears in the galleries above.

| JSON artifact | Purpose |
|---|---|
| Root `experiment_manifest.json` | Batch identity, scope, run IDs, frozen settings, dataset/model identities, artifact locations, and completion status |
| Root `execution_environment.json` | Host hardware/software, resource information, and bootstrap provenance |
| `comparison/comparison_summary.json` | Side-by-side metrics, deltas, latency percentiles, and aggregate call/error reductions |
| Per-method `bgl_experiment_runs.json` | Run status, prompt representation, settings, dataset scope, routing counters, and source/environment provenance |
| Per-method `metrics_summary.json` | Final record-level metrics, confusion counts, class distribution, validity, execution measurements, and consistency flags |
| Per-method `direct_metrics_summary.json` | All-direct, direct-LLM, and direct-guard quality metrics |
| Per-method `decision_sources_summary.json` | Decision-source counts, cache origins, hit rates, and cache sizes |
| Per-method `token_usage_summary.json` | Aggregate and per-call prompt/output token statistics and metadata completeness |
| Per-method `run_environment.json` | Database, execution order, model settings, serving environment, and Git/worktree state |

Current reproduction generates a richer batch under `results/thesis/<experimentBatchId>/`: preflight/scope reports, full component identities, template/admission analyses, latency/confidence/error reports, Always-Normal baseline, guard summaries, compressed paired outcomes/error records, logs, `final_*.png` charts, and `artifact_sha256.txt` inventories. These additional files are implemented outputs, not files present in the published `result/` snapshot. `EXPORT_FULL_LOG_EVALUATIONS=true` requests optional exact-run MongoDB exports in the bootstrap flow.

## Technology Stack and Project Structure

Java 17, Spring Boot 3.5.0, Maven Wrapper/Maven 3.9.9, MongoDB, Ollama, Qwen3.5:35B, Bash, Python 3 validation utilities, and JFreeChart 1.5.3 are used by the repository. The production pipeline and charts are Java-based; [`requirements.txt`](requirements.txt) declares no Python packages. BGL is the dataset input. The `thesis/` directory contains supporting literature PDFs.

```text
LLMLogAnalyzer/
├── .env.example
├── .mvn/wrapper/maven-wrapper.properties
├── mvnw / mvnw.cmd
├── pom.xml
├── requirements.txt
├── src/main/java/masoud/dabbaghi/llmloganalyzer/
│   ├── LlmLogAnalyzerApplication.java
│   ├── config/          Experiment, preflight, artifact, chart, and comparison runners
│   ├── controller/      BGL controller
│   ├── dto/             Parsed record representation
│   ├── entity/          Model and log-type identifiers
│   ├── evaluation/      Run metadata, persisted outcomes, repositories, metrics
│   ├── service/         Parsing, normalization, cache, guard, prompt, Ollama client
│   ├── thesis/          Scope validation, artifact export, paired comparison
│   └── visualization/   JFreeChart generation
├── src/main/resources/
│   ├── application.properties
│   └── thesis/guard_rule_catalog.csv
├── src/test/java/masoud/dabbaghi/llmloganalyzer/
├── scripts/
│   ├── bootstrap_and_run_full_bgl_thesis.sh
│   ├── run_bgl_thesis_experiments.sh
│   ├── validate_full_bgl_thesis_results.py
│   └── tests/test_validate_full_bgl_thesis_results.py
├── result/              Published final summaries and 24 numbered figures
└── thesis/              A_core/, B_related/, C_supporting/ literature
```

`data/BGL/BGL.log` and `results/thesis/<experimentBatchId>/` are runtime input/output locations, not included in this checkout. Configuration defaults and service locations are defined in [`application.properties`](src/main/resources/application.properties) and [`.env.example`](.env.example).

## Requirements

The bootstrap accepts **Ubuntu 22.04 or 24.04, 64-bit x86_64 or aarch64**. The reported thesis experiment used x86_64; accepting another architecture does not establish equivalent performance. Java 17, Python 3, Bash, MongoDB Community 8.x (the installer uses the 8.0 repository), Ollama, the frozen Qwen model, and the original BGL dataset are required. Maven Wrapper supplies Maven 3.9.9; standalone Maven is unnecessary.

Resource preflight requires **60 GiB free disk** and warns below **32 GiB RAM**. These are script thresholds, not guarantees that every 35B deployment has sufficient resources. GPU acceleration is optional to the scripts, which specify no GPU/VRAM minimum; CPU inference may take substantially longer. Fresh installation needs Internet access and sudo privileges for package/service changes. MongoDB data and experiment exports need additional storage as runs accumulate.

## Installation

### Option 1 — Automated bootstrap (Recommended)

The `Qwen3.5-35B` branch is available in the upstream repository, and both execution scripts enforce this branch name. Clone it directly rather than the repository's default branch. A branch name is mutable; record the exact intended source commit for each new experiment.

On a fresh supported Ubuntu host:

```bash
sudo apt-get update
sudo apt-get install -y git ca-certificates
git clone --branch Qwen3.5-35B --single-branch https://github.com/masoudd2159/LLMLogAnalyzer.git
cd LLMLogAnalyzer
chmod +x mvnw scripts/*.sh
git branch --show-current
git rev-parse HEAD
git status --short
./scripts/bootstrap_and_run_full_bgl_thesis.sh
```

The branch must be `Qwen3.5-35B` and the worktree must be clean before official execution. The upstream scripts and wrapper carry executable permissions; if permission changes appear in `git status`, resolve and record them before proceeding. Do not assume either historical commit in the published snapshot is an unambiguous reproduction target.

The bootstrap performs these verified stages:

1. Validates Ubuntu release/architecture, checks disk/RAM, and records host resources.
2. Installs/checks base tools, selects Java 17, installs/checks MongoDB 8.x, starts services, and pings MongoDB.
3. Installs/checks Ollama, starts it, waits for its API, downloads `qwen3.5:35b` when absent, and verifies the exact frozen digest.
4. Downloads the configured Zenodo BGL archive when needed, checks its MD5, verifies the extracted dataset, and preserves a non-matching existing file rather than overwriting it.
5. Creates `.env` if absent, exports official defaults, clears `BGL_MAX_RECORDS`, and runs `./mvnw clean test`.
6. Delegates dataset preflight, Hybrid inference/artifacts, Prompt-only inference/artifacts, and paired comparison to the scientific runner.
7. Runs the full-batch validator against the newly created batch, optionally exports exact-run MongoDB records, writes environment/log files, and packages that validated batch with an archive checksum.

This command launches a long-running full experiment. It does not provide a limited smoke mode. The bootstrap installs current available packages when missing; it does not pin every software version to the historical environment. Existing compatible installations are checked, and the exact model digest remains mandatory. GPU driver installation is not part of this workflow.

### Option 2 — Manual installation

Clone the same required branch using the commands above, but skip the bootstrap command. The following setup assumes a fresh supported Ubuntu host with systemd and local services; run commands from the repository root unless indicated otherwise.

#### 1. Base tools, Java 17, and Python 3

```bash
sudo apt-get update
sudo apt-get install -y openjdk-17-jdk python3 python3-pip python3-venv \
  curl wget unzip gnupg ca-certificates coreutils findutils tar gzip
java17_binary="$(dpkg -L openjdk-17-jdk-headless | awk '/\/bin\/java$/ {print; exit}')"
export JAVA_HOME="${java17_binary%/bin/java}"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
python3 --version
./mvnw --version
```

Verify Java reports major version **17** and Maven Wrapper also uses Java 17. Python validation uses the standard library; no `pip install` step is required by this repository.

#### 2. MongoDB Community Edition

Install from MongoDB's **8.0** APT repository, as the bootstrap does. The recorded environment used 8.0.30; the installer accepts an existing 8.x server and does not pin that patch version. These commands follow the [official Ubuntu installation documentation](https://www.mongodb.com/docs/v8.0/tutorial/install-mongodb-on-ubuntu/).

```bash
curl -fsSL https://pgp.mongodb.com/server-8.0.asc \
  | sudo gpg --batch --yes --dearmor -o /usr/share/keyrings/mongodb-server-8.0.gpg
ubuntu_codename="$(. /etc/os-release; printf '%s' "$VERSION_CODENAME")"
# Supported releases: jammy (22.04), noble (24.04).
printf 'deb [ arch=amd64,arm64 signed-by=/usr/share/keyrings/mongodb-server-8.0.gpg ] https://repo.mongodb.org/apt/ubuntu %s/mongodb-org/8.0 multiverse\n' "$ubuntu_codename" \
  | sudo tee /etc/apt/sources.list.d/mongodb-org-8.0.list
sudo apt-get update
sudo apt-get install -y mongodb-org
sudo systemctl enable --now mongod
mongod --version
mongosh --quiet --eval 'db.runCommand({ ping: 1 })'
```

The ping must succeed before inference. Default method databases are `hybrid` and `prompt_only`, reached through the configured URIs. `mongoexport` is needed only for the optional full MongoDB export.

#### 3. Ollama and the frozen model

The following uses the same installer URL as the bootstrap. See [Ollama's Linux documentation](https://docs.ollama.com/linux) for service setup and installation of a specific runtime version when reproducing the recorded stack.

```bash
curl -fsSL https://ollama.com/install.sh -o /tmp/llmloganalyzer-ollama-install.sh
sh /tmp/llmloganalyzer-ollama-install.sh
sudo systemctl enable --now ollama
ollama --version
curl -fsS http://127.0.0.1:11434/api/tags
ollama pull qwen3.5:35b
ollama list
ollama show qwen3.5:35b
curl -fsS http://127.0.0.1:11434/api/tags | python3 -c '
import json, sys
required = "qwen3.5:35b"
expected = "98b1a5b573de9e362894c166100e1f4b84ef4b88712f4a5e8375d2a325e72f19"
models = json.load(sys.stdin).get("models", [])
actual = next((m.get("digest") for m in models
               if m.get("name") == required or m.get("model") == required), None)
print("Model digest:", actual)
if actual != expected:
    raise SystemExit("Model missing or digest differs from the frozen thesis model")
'
```

An official run must use this exact digest. A successful tag download is insufficient if the tag now resolves to different weights. Setting `MODEL_VERSION` or changing the expected digest cannot substitute for the frozen model; official inference queries Ollama metadata and verifies it.

On hosts without systemd, the bootstrap falls back to `mongod --config /etc/mongod.conf --fork` with appropriate privileges and `ollama serve`. For manual setup, keep `ollama serve` running in another terminal and confirm both availability checks above before continuing.

#### 4. Original BGL dataset

The bootstrap's actual source is Zenodo record `8196385`. For a fresh manual installation:

```bash
(
set -e
mkdir -p data/BGL
curl --fail --location --retry 5 --retry-delay 5 \
  --output /tmp/LLMLogAnalyzer-BGL.zip \
  'https://zenodo.org/records/8196385/files/BGL.zip?download=1'
printf '%s  %s\n' '4452953c470f2d95fcb32d5f6e733f7a' /tmp/LLMLogAnalyzer-BGL.zip \
  | md5sum --check -
bgl_member="$(unzip -Z1 /tmp/LLMLogAnalyzer-BGL.zip | awk '/(^|\/)BGL\.log$/ {print}')"
test "$(printf '%s\n' "$bgl_member" | wc -l)" -eq 1
# Extract only after the archive checksum check succeeds.
test ! -e data/BGL/BGL.log
unzip -p /tmp/LLMLogAnalyzer-BGL.zip "$bgl_member" > data/BGL/BGL.log
test -s data/BGL/BGL.log
printf '%s  %s\n' '666130b15ef44eb32fd02bd053e6c6e007c37696b5e7e8b9d8e45b729876a5d2' data/BGL/BGL.log \
  | sha256sum --check -
test "$(wc -l < data/BGL/BGL.log)" -eq 4747963
wc -l data/BGL/BGL.log
)
```

Stop if any check fails. The published extracted-log SHA-256 is `666130b15ef44eb32fd02bd053e6c6e007c37696b5e7e8b9d8e45b729876a5d2` and its line count is **4,747,963**. Do not overwrite an existing dataset without first preserving it and verifying its identity. The prepared-host runner supports `BGL_DATASET_PATH` for another location; the bootstrap deliberately uses `data/BGL/BGL.log` and verifies an existing dataset against its installation marker or the official archive.

#### 5. Project configuration

```bash
if [ ! -e .env ]; then cp .env.example .env; fi
```

If `.env` already exists, preserve it and review its values rather than overwriting it. Configure services and dataset location using the reference below; retain the frozen scientific settings. Local `.env`, dataset inputs, and generated `results/` are ignored by Git. The Java application itself does not automatically read `.env`; the scientific shell runner loads it for its child processes.

## Configuration

Use [`.env.example`](.env.example) as the starting configuration. The paired shell runner accepts simple, **unquoted `KEY=value` lines**, skips comments/blank lines, and preserves values already exported by its caller; it does not evaluate shell substitutions. `BGL_MAX_RECORDS` is read only from the invoking environment. When invoking Maven directly, export the needed variables yourself; copying `.env` alone does not configure a direct Java launch.

The bootstrap exports frozen model/settings, local service URIs, official dataset path, and output location before invoking the runner. Use the prepared-host runner for supported location overrides. **For the standard official workflow, leave `BGL_MAX_RECORDS` unset**; the runner then derives the full record count and scope through preflight.

### Dataset, services, and output

| Variable | Purpose | Default/example | Required for official run |
|---|---|---|---|
| `BGL_DATASET_PATH` | Original labelled dataset | `data/BGL/BGL.log` | Yes; readable verified input. Bootstrap fixes this path |
| `BGL_MAX_RECORDS` | Caller-supplied record limit | Unset; smoke example `100` | Leave unset for the standard full run; never carry over a smoke limit |
| `MONGODB_HYBRID_URI` | Hybrid method database | `mongodb://127.0.0.1:27017/hybrid` | Yes; retain database name `hybrid` |
| `MONGODB_PROMPT_ONLY_URI` | Prompt-only database | `mongodb://127.0.0.1:27017/prompt_only` | Yes; retain database name `prompt_only` |
| `MONGODB_URI` | Single Java process connection | `mongodb://127.0.0.1:27017/LLMLogAnalyzer` | Paired runner replaces it with each method URI |
| `OLLAMA_BASE_URL` | Model-serving endpoint | `http://127.0.0.1:11434` | Yes; bootstrap uses this local endpoint |
| `THESIS_RESULTS_DIR` | Runner output root, relative to repository | `results/thesis` | Keep this value for bootstrap; prepared runner supports a relative override |
| `EXPORT_FULL_LOG_EVALUATIONS` | Optional validated exact-run MongoDB exports | `false`; `true` enables export | No; bootstrap option supplied in its invoking environment |
| `BGL_BATCH_SIZE` | MongoDB persistence batch size | `1000` | No extra override required |
| `BGL_TEMPLATE_CACHE` | Shared template cache | `true` | Must be `true` in both methods |
| `BGL_TEMPLATE_GUARD` | Rule Guard for a single process | `true` | Runner sets Hybrid `true`, Prompt-only `false`; do not use as a paired-mode selector |
| `CHART_SCOPE` | Standalone chart selection | `latest-run` | Runner sets `run` for exact-run artifacts |
| `CHART_OUTPUT_DIR` | Standalone artifact/chart output | `results` | Runner sets the current batch/method directory |
| `RUN_ID` | Exact run selected for export/charts | Empty outside orchestration | Runner captures and supplies each method's run ID |
| `SERVER_PORT` | Web-controller port | `8081` | Not used by non-web experiment profiles |

To enable full MongoDB exports in the end-to-end workflow:

```bash
EXPORT_FULL_LOG_EVALUATIONS=true ./scripts/bootstrap_and_run_full_bgl_thesis.sh
```

Set this option in the caller's environment, not only in `.env`: the bootstrap reads it before the runner loads `.env`. The optional export requires `mongoexport`, filters by the validated `runId`, verifies gzip integrity and exact record count, and refreshes method checksums. It increases storage requirements.

### Frozen model and operational settings

| Variable | Purpose | Default/example | Required for official run |
|---|---|---|---|
| `MODEL_NAME` | Ollama model tag | `qwen3.5:35b` | Exact value required |
| `MODEL_VERSION` | Model identity resolution | `AUTO` | Official runs always resolve the actual digest from Ollama |
| `MODEL_EXPECTED_DIGEST` | Frozen weights identity | `98b1a5b573de9e362894c166100e1f4b84ef4b88712f4a5e8375d2a325e72f19` | Must be set and match the actual model |
| `TEMPERATURE` | Sampling temperature | `0` | Exact value required |
| `TOP_P` | Nucleus sampling | `0.9` | Exact value required |
| `REPEAT_PENALTY` | Repetition penalty | `1.0` | Exact value required |
| `SEED` | Inference seed | `42` | Exact value required |
| `FORMAT` | Structured output | `json` | Exact runner value required; client sends JSON Schema |
| `THINKING` | Model thinking mode | `false` | Must be disabled |
| `NUM_CTX` | Context budget | `8192` | Exact value required |
| `NUM_PREDICT` | Maximum output tokens | `160` | Exact value required |
| `KEEP_ALIVE` | Model residency | `30m` | Default provided; retain recorded value for reproduction |
| `OLLAMA_CONNECT_TIMEOUT` | Connection timeout | `10s` | Configured value required; default provided |
| `OLLAMA_RESPONSE_TIMEOUT` | Completion timeout | `15m` | Configured value required; default provided |
| `OLLAMA_MAX_ATTEMPTS` | Total request attempts | `3` | At least one; retain recorded value for reproduction |
| `OLLAMA_RETRY_INITIAL_BACKOFF` | Initial retry backoff | `2s` | Default provided |
| `OLLAMA_RETRY_MAX_BACKOFF` | Maximum retry backoff | `15s` | Default provided |

Frozen generation/cache settings are enforced rather than treated as tunable official experiment parameters. Operational defaults match the reported configuration and are retained in run metadata. Metadata in template keys and validation before cache admission are fixed properties in current `application.properties`; they are not additional user-facing environment switches.

<details>
<summary>Runner-managed scope, provenance, and artifact variables</summary>

These variables exist in the scripts/application configuration, but normal reproduction should let the runner derive them. Manually setting an official flag does not establish full scope or valid provenance.

| Variable(s) | Purpose | Default/example | Required for official run |
|---|---|---|---|
| `BGL_LIMIT_EXPLICIT` | Whether caller supplied a record limit | Application default `false` | Derived from invoking environment |
| `BGL_EVALUATION_SCOPE` | Authoritative scope | Application default `LIMITED_FIRST_N` | Runner derives `FULL_DATASET` for a full run |
| `BGL_FULL_DATASET_LINE_COUNT` | Preflight dataset size | Application default `0` | Runner supplies actual raw-line count |
| `BGL_OFFICIAL_THESIS_RUN` | Official scope flag | Application default `false` | Derived through preflight plan |
| `GIT_COMMIT` | Exact source identity | Application default `UNRECORDED` | Runner supplies `git rev-parse HEAD` |
| `WORKTREE_CLEAN` | Recorded clean state | Application default `false` | Runner checks actual Git status; must be true |
| `EXPERIMENT_BATCH_ID` | Pair identity | Newly generated UUID | Supplied for both methods |
| `EXPERIMENT_DATABASE_NAME` | Method database identity | `hybrid` / `prompt_only` | Supplied per method |
| `EXPERIMENT_METHOD_ORDER` | Execution order | `1` / `2` | Supplied per method |
| `EXPERIMENT_RUN_ID_FILE` | Captures method run UUID | `<method>/.run_id` | Supplied by runner |
| `THESIS_PREFLIGHT_REPORT` | Dataset audit report path | `<batch>/bgl_preprocessing_report.json` | Supplied by runner |
| `THESIS_HYBRID_DIR`, `THESIS_PROMPT_ONLY_DIR` | Comparison input paths | `<batch>/hybrid`, `<batch>/prompt_only` | Supplied by runner |
| `THESIS_COMPARISON_DIR` | Comparison output | `<batch>/comparison` | Supplied by runner |
| `THESIS_MANIFEST_FILE` | Batch manifest output | `<batch>/experiment_manifest.json` | Supplied by runner |
| `THESIS_OVERALL_STARTED_AT` | Batch start in UTC | Generated timestamp | Supplied by runner |

</details>

## Smoke Test

After manual preparation and configuration, check Java, MongoDB, Ollama, and model identity using the commands above, then run the available pre-run tests:

```bash
./mvnw clean test
python3 -m unittest discover -s scripts/tests -p "test_*.py"
BGL_MAX_RECORDS=100 ./scripts/run_bgl_thesis_experiments.sh
```

The explicit positive limit creates `LIMITED_FIRST_N` for development only; **limited runs are not thesis evidence**. The input must contain at least 100 records, and preflight still scans the dataset to establish scope. The branch-name requirement still applies. This runs both inference paths, exports their artifacts, and compares them under a new UUID at `results/thesis/<experimentBatchId>/` by default. It does not install dependencies or package results. The final full-dataset validator intentionally rejects limited batches.

Set the limit in the invoking environment as shown: the runner ignores `BGL_MAX_RECORDS` entries in `.env`. Do not use the bootstrap for a limited run because it clears limits. An explicit limit equal to the full preflight line count is treated as full scope; smaller limits such as 100 are development runs.

## Full Thesis Experiment

### Prepared-host scientific runner

After setup, pre-run tests, and a clean worktree:

```bash
unset BGL_MAX_RECORDS
./scripts/run_bgl_thesis_experiments.sh
```

The runner loads `.env` while preserving caller-supplied variables, checks the branch and frozen settings, creates a fresh batch UUID, performs dataset preflight, derives `FULL_DATASET` scope, and requires zero parser errors and a clean worktree for official execution. Each method resets its in-memory cache and uses a separate MongoDB database. Hybrid runs first, then Prompt-only; their artifacts, checksum inventories, and paired comparison are generated using exact run IDs.

This runner assumes dependencies, services, model, and dataset are ready. It does not install them, run the Maven test suite, invoke the final Python batch validator, perform the optional full MongoDB export, or create the handoff archive. Continue with [Validation](#validation) after it finishes.

### Official end-to-end reproduction

For the preferred clean-machine workflow, run:

```bash
./scripts/bootstrap_and_run_full_bgl_thesis.sh
```

The bootstrap adds installation/readiness checks, Maven tests, final validation of the new batch, optional full exports, environment/bootstrap logs, and packaging. It enforces local service locations, official dataset/model defaults, and `results/thesis` output, even when `.env` has alternative values.

```text
Preflight → Hybrid inference → Hybrid artifacts → Prompt-only inference
→ Prompt-only artifacts → paired comparison → validation → packaging
```

Hybrid uses database `hybrid`; Prompt-only uses `prompt_only`. Each stores `bgl_experiment_runs` and `log_evaluations`. `runId` scopes one method execution; `experimentBatchId` links the comparison. Current persistence enforces uniqueness for `(runId, recordIndex)`. Retain these identities when inspecting metrics or querying records.

## Validation

Available checks for development and reproduction:

```bash
./mvnw clean test
python3 -m unittest discover -s scripts/tests -p "test_*.py"
python3 -m py_compile scripts/validate_full_bgl_thesis_results.py
bash -n scripts/run_bgl_thesis_experiments.sh
bash -n scripts/bootstrap_and_run_full_bgl_thesis.sh
git diff --check
```

Validate a **complete newly generated batch**, replacing the batch ID below with its directory name:

```bash
python3 scripts/validate_full_bgl_thesis_results.py \
  "results/thesis/<experimentBatchId>"
```

The validator checks completed full scope, 100% coverage, zero parser errors, dataset/model identities, frozen component versions and settings, clean-worktree evidence, compatible run identities, required reports, checksums, confusion/source accounting, and paired outcomes. Do not run this command against `result/` expecting it to pass: the published subset lacks required files and records incompatible provenance.

Current source exports `paired_outcomes.csv.gz` with:

```text
recordIndex,templateKey,realResult,aiResult,correct,decisionSource,cacheSource
```

`recordIndex` identifies the source position; `templateKey` identifies the canonical input; `realResult` is isolated ground truth; `aiResult` is the final prediction; `correct` records agreement; `decisionSource` identifies the current route; and `cacheSource` identifies the original source on a cache hit.

Paired comparison streams both files, checks matching `recordIndex`, `templateKey`, and `realResult`, and requires simultaneous EOF. It reports `bothCorrect`, `bothWrong`, `hybridCorrectPromptWrong`, `hybridWrongPromptCorrect`, and `differentFinalPredictionCount`. **Neither paired rows nor the disagreement summary is included in this snapshot**, so exact paired disagreement counts cannot be recovered or verified here from aggregate confusion matrices. No statistical significance test is implemented.

## Generated Output

The runner prints its `experimentBatchId`, both `runId` values, and the result directory. Each invocation creates a new UUID and refuses to overwrite an existing batch. By default, smoke and full runs use the same layout:

```text
results/thesis/<experimentBatchId>/
├── bgl_preprocessing_report.json
├── bgl_evaluation_plan.json
├── experiment_manifest.json
├── hybrid/       Run metadata, reports, paired rows, charts, checksums, run.log
├── prompt_only/  Same artifact contract for the independent control run
└── comparison/   Metrics, descriptive populations, paired disagreements, charts, checksums
```

The scope in the plan/manifest distinguishes a limited development batch from full thesis evidence. The end-to-end bootstrap additionally writes `execution_environment.json` and `bootstrap.log` at the batch root, and creates these sibling handoff files after successful scientific validation:

```text
results/thesis/LLMLogAnalyzer_FULL_BGL_<experimentBatchId>.tar.gz
results/thesis/LLMLogAnalyzer_FULL_BGL_<experimentBatchId>.tar.gz.sha256
```

The prepared-host runner does not create the archive or the root bootstrap environment/log files. `result/` remains the curated/published snapshot committed with this repository; `results/thesis/<experimentBatchId>/` is the complete generated experimental batch. Newly generated figure filenames differ from the 24 numbered publication figures.

| Generated location / file | Content |
|---|---|
| Root `bgl_preprocessing_report.json` | Dataset path/SHA-256, raw/parsed lines, parser errors, and ground-truth counts |
| Root `bgl_evaluation_plan.json` | Derived scope, requested limit, records to evaluate, and official flag |
| Root `experiment_manifest.json` | Pair/run IDs, database identities, exact source/model/dataset identities, component versions, frozen settings, scope, and status |
| Each method: `bgl_experiment_runs.json` | Frozen run identity/configuration, status, routing counters, and processing metadata |
| Each method: `metrics_summary.json`, `direct_metrics_summary.json` | Final and direct-population quality metrics, confusion counts, validity, and execution measures |
| Each method: `decision_sources_summary.json` | Direct decisions, cache hits/origins, hit rates, and cache size |
| Each method: `evaluation_scope_summary.json` | Coverage, parser accounting, evaluated records, and scope checks |
| Each method: `latency_summary.json` | Direct LLM response-time and Ollama duration statistics |
| Each method: `token_usage_summary.json`, `confidence_summary.json` | Model token metadata/statistics and confidence distribution |
| Each method: `error_summary.json` | Invalid/incorrect outcomes and error-template summaries |
| Each method: `template_analysis.csv`, `template_summary.json` | Template-level frequency, source, and error analysis plus compact summary |
| Each method: `validation_analysis.csv` | Cache-admission validation status/reasons and outcome analysis |
| Each method: `baseline_always_normal.json` | Run-scoped Always-Normal quality baseline |
| Each method: `guard_rule_summary.csv`, `guard_rule_summary.json` | Observed named guard decisions and cache reuse |
| Each method: `paired_outcomes.csv.gz` | One comparable row per record with prediction, truth, correctness, and provenance |
| Each method: `misclassified_records.jsonl.gz`, `invalid_outputs.jsonl.gz` | Compressed exact-run error/invalid records |
| Each method: `run_environment.json`, `run.log`, `.run_id` | Environment/provenance, process output, and captured run UUID |
| Each method: `final_*.png` | Quality, confusion, validity, response-time, source/cache, direct-path, distribution/error, latency, and error-template charts |
| `comparison/comparison_summary.json`, `comparison_table.csv` | Side-by-side metrics and deltas in JSON/CSV |
| `comparison/direct_populations_descriptive.json` | Method-specific direct populations and their interpretation caveat |
| `comparison/paired_disagreement_summary.json` | Exact paired correctness and prediction-disagreement counts |
| `comparison/comparison_*.png` | Main metrics, LLM calls, cache rates, runtime, and throughput |
| Each method and comparison: `artifact_sha256.txt` | SHA-256 inventory of directory artifacts |
| Each method: optional `log_evaluations_full.json.gz` | Validated exact-run MongoDB export when requested through bootstrap |

Keep the complete batch and checksum inventories together. From its root, method/comparison inventories can also be checked directly:

```bash
cd "results/thesis/<experimentBatchId>"
(cd hybrid && sha256sum --check artifact_sha256.txt)
(cd prompt_only && sha256sum --check artifact_sha256.txt)
(cd comparison && sha256sum --check artifact_sha256.txt)
```

If a stage fails, inspect the failure manifest and available `run.log`/bootstrap log; partial files do not constitute a completed validated experiment.

## Troubleshooting

| Issue | Remedy |
|---|---|
| Wrong branch or detached HEAD | Use the branch-specific clone command; in an existing clone, `git fetch origin Qwen3.5-35B` then switch to that branch. Both scripts enforce its name |
| Dirty worktree | Inspect `git status --short` and `git diff`; preserve changes by committing them to the intended source or stashing unrelated work. Official runs require actual clean state |
| Java version mismatch | Install `openjdk-17-jdk` and use the Java 17 `JAVA_HOME`/`PATH` setup above; check both `java -version` and `./mvnw --version` |
| MongoDB unavailable | On systemd hosts, run `sudo systemctl enable --now mongod`; repeat the `mongosh` ping and check the configured method URIs. Use the documented fallback on non-systemd hosts |
| Ollama unavailable | Start its service or keep `ollama serve` running; verify `/api/tags` at the configured endpoint before inference |
| `qwen3.5:35b` missing | Run `ollama pull qwen3.5:35b`, then verify model presence and exact digest |
| Model digest mismatch | Check the full `/api/tags` digest. Obtain the exact frozen model build; if the tag changed, a tag pull alone cannot reproduce it. Do not bypass the official digest check |
| Missing BGL dataset | Follow verified archive download/extraction above; check `BGL_DATASET_PATH`. Bootstrap uses the official default path |
| Dataset checksum mismatch | Preserve the existing file and compare with a freshly verified archive. Bootstrap does not overwrite a non-matching non-empty dataset; explicitly move it aside before retrying |
| Record limit accidentally set | `unset BGL_MAX_RECORDS` before the full scientific runner; inspect the generated plan for `FULL_DATASET`. The bootstrap clears limits |
| Parser errors / incomplete coverage | Inspect `bgl_preprocessing_report.json` and input integrity/format; full preflight requires zero errors and every raw line parsed |
| Insufficient disk | Check `df -h .` and free capacity deliberately. Bootstrap requires 60 GiB free; accumulated database data and optional full exports need additional space |
| Missing result artifacts | Inspect method `run.log` and manifest status/failed step. Resolve the failed export/chart stage and generate a complete new batch; the published `result/` subset is not a full-batch validation target |
| Checksum validation failure | Identify missing/changed files with `sha256sum --check`. Preserve evidence and regenerate from the correct run or rerun; do not rewrite inventories merely to conceal a mismatch |
| Final validator failure | Run the documented validator on the full UUID batch and address the precise stderr invariant. Do not package or describe a failed/limited batch as official evidence |

## Reproducibility

### Recorded Identities

| Identity | Published value |
|---|---|
| `experimentBatchId` | `a38d2f80-e425-4896-ba04-04e40528f500` |
| Hybrid `runId` / database | `1268f6d9-81f0-472a-977b-decac4554ec8` / `hybrid` |
| Prompt-only `runId` / database | `d870243f-7d25-49aa-b9f3-b0a01de5346c` / `prompt_only` |
| Dataset SHA-256 | `666130b15ef44eb32fd02bd053e6c6e007c37696b5e7e8b9d8e45b729876a5d2` |
| Model digest | `98b1a5b573de9e362894c166100e1f4b84ef4b88712f4a5e8375d2a325e72f19` |
| Manifest `gitCommit` | `3657ed490a958e89459476a2491e0123566c6f81` |
| Both runs and environment reports `gitCommit` (published source reference) | `3657ed490a958e89459476a2491e0123566c6f81` |
| Published prompt version, both runs | `BGL_PROMPT_V1` |

The bootstrap's configured BGL archive is `BGL.zip` from Zenodo record `8196385`, with MD5 `4452953c470f2d95fcb32d5f6e733f7a`. This archive checksum differs in purpose from the SHA-256 of the extracted `BGL.log` above.

The published snapshot has conflicting historical source identifiers and incomplete archival evidence. These caveats limit exact source attribution and independent verification; the aggregate results are retained as recorded.

<details>
<summary>Historical provenance and archival caveats</summary>

### Provenance Discrepancies and Archival Limits

- **Historical experiment/source commit is unresolved.** The published JSON `gitCommit` fields have been normalized to the public source snapshot `3657ed490a958e89459476a2491e0123566c6f81` (the manifest's identifier). Before normalization, the original run and environment records reported `f9ded78cd57e288ee1f648d4b8409c22a8f6f506`. This original identifier is not recoverable from the current public repository. The edited JSON fields identify the published source, not a verified historical execution checkout. No source equivalence or clean historical execution is established by this metadata normalization.
- **Recorded worktrees were dirty.** Root environment reports `worktreeCleanBeforeRun=false`; both per-method environments report `workingTreeClean=false`. Both runs are marked official, but these fields conflict with the clean-worktree requirements in current scripts. The selected summaries do not establish which uncommitted changes affected execution.
- **Prompt/component identities are incomplete.** Runs record `BGL_PROMPT_V1`, whereas current source and validator expect `LOG_BINARY_SHARED_V1`. Stored prompt strings match between methods, but no historical prompt hash is recorded. Historical guard, normalization, model-input, template-key, and cache-policy version fields are absent. Current version constants and the current prompt hash are documented separately, not retroactively assigned to the experiment.
- **Full validation evidence is absent.** The subset omits preprocessing/evaluation plans, scope/admission/template reports, checksum inventories, paired rows/disagreement counts, and validator approval output. Summary consistency flags support their recorded accounting, but do not prove this subset passed the current end-to-end validator. Manifest artifact paths refer to the original absolute execution layout.

These discrepancies do not change the published aggregate results. They limit historical source attribution, independent paired verification, and exact reproduction. The earlier README's `914f87d151d97dd0723c859d04bd63a9542b08ac` is not confirmed by the final manifest and is not used as the experiment commit.

</details>

### Reproduction Controls

For a new experiment, record the exact source commit and clean state; verify dataset SHA-256 and model digest; retain prompt text/version/hash and all component versions; use the frozen inference settings; start each method with an empty cache; maintain separate databases and run-scoped queries; evaluate `FULL_DATASET`; require zero parser errors and 100% coverage; retain generated artifact inventories and paired outputs; and run final validation on that complete batch. Preserve the original outputs and provenance together rather than replacing missing evidence with current defaults.

## Reproduction Checklist

For a new official full-dataset batch:

- [ ] Required `Qwen3.5-35B` branch and exact intended source commit recorded
- [ ] Git worktree clean, with executable script/wrapper permissions resolved
- [ ] Original BGL dataset verified against the archive and extracted-file checksum
- [ ] Dataset SHA-256, raw/parsed counts, and zero parser errors recorded by preflight
- [ ] Required Qwen model present and its actual Ollama digest matches the frozen digest
- [ ] MongoDB ping and Ollama API checks succeed
- [ ] Maven tests and Python validator tests pass
- [ ] `BGL_MAX_RECORDS` unset in the invoking environment
- [ ] Authoritative plan records `FULL_DATASET`, full record count, and official scope
- [ ] Independent databases and empty cache at the start of each method
- [ ] Hybrid and Prompt-only both completed with 100% coverage
- [ ] Comparison generated for the same batch/run identities
- [ ] Paired rows align on source index, template key, and ground truth
- [ ] Final full-batch Python validator passes
- [ ] Artifact checksum inventories retained and verified
- [ ] Complete batch retained; bootstrap archive/checksum retained when using the end-to-end flow

## Limitations

- Evaluation is based on BGL, with BGL-specific normalization, operational assumptions, and Rule Guard patterns. Transfer to other systems is unverified.
- Records are classified independently; there is no multi-line, temporal, or sequence context.
- This experiment evaluates Qwen3.5:35B with a fixed prompt/configuration and no BGL fine-tuning. Other LLM families and model sizes may behave differently.
- Template caching can propagate an incorrect initial decision. Record-level system quality and direct-model capability should be interpreted separately.
- Direct-decision populations and LLM latency samples are not necessarily matched between methods; their metrics describe selected routes rather than controlled causal effects.
- Runtime and throughput depend on hardware, serving/runtime versions, persistence, and fixed Hybrid-first order. No monetary cost, energy benchmark, or statistical significance claim is supported.
- Published provenance discrepancies and missing raw audit artifacts restrict independent historical verification. Deterministic settings alone do not guarantee bit-identical output.
- The results establish behavior for this dataset/model/protocol; universal anomaly-detection performance and production readiness have not been demonstrated.

## Threats to Validity

**Internal validity:** shared controls are intended to isolate Rule Guard, but template reuse amplifies initial decisions and prior rule/prompt development can influence results. Isolated labels, independent cache reset, run-scoped persistence, and paired validation reduce confounding; incomplete historical evidence prevents a complete retrospective audit.

**Construct validity:** BGL source labels, the binary mapping, canonicalization, and the prompt's definition of unresolved failure operationalize one notion of anomaly. Accuracy alone may conceal imbalance, and INVALID exclusion requires separate validity reporting; the full confusion matrix and complementary measures support interpretation.

**External validity:** one log source and one model/configuration cannot establish transfer across system vocabularies, anomaly definitions, organizations, or LLM families. BGL-specific rules and normalization require independent evaluation elsewhere.

**Reproducibility validity:** mutable branch/model tags and differences in serving stacks can change execution. Recorded hashes, exact commits, clean-state checks, component versions, and retained checksum/paired artifacts strengthen new runs; the published historical commit/worktree/prompt discrepancies remain unresolved.

**Performance validity:** Hybrid-first execution, host/service state, persistence overhead, and method-specific direct-LLM populations affect runtime and latency interpretation. Aggregate workload reductions and final record-level quality are distinct from per-call speed or matched causal routing effects; no significance test or counterbalanced speed experiment is reported.

## Future Work

Future evaluation can compare other LLM families and smaller/larger models, intelligent routing between small and large models, and limited fine-tuning/adapters/PEFT against the frozen-model approach. Extensions include streaming detection, concept drift and changing templates, more advanced cache policies, and multi-line/temporal context. Real organizational datasets, RAG with external operational knowledge, agent-based root-cause analysis, and measured operational deployment would test usefulness beyond the current BGL experiment.

## Citation

Suggested thesis citation (English title is a translation):

```text
Dabbaghi, Masoud. 2026. Improving Anomaly Detection in System Logs Using
Large Language Models and Prompt Engineering. M.Sc. thesis in Computer
Engineering – Software Engineering, Islamic Azad University,
Science and Research Branch, Tehran. Advisor: Mohammadreza Alizadeh.
```

For software/results citations, identify LLMLogAnalyzer and batch `a38d2f80-e425-4896-ba04-04e40528f500`, and cite the source/provenance caveats above. No DOI, formal citation file, or repository-level license file is present in this checkout.
