# Initial Technical Audit — Precision Loop

## Status
Not started. This document defines the first team assignment; it does not claim that an audit or test has already been completed.

## Objective
Understand the current repository before proposing or implementing changes. Do not modify application source during this audit.

## Scope
- Gradle configuration and GitHub Actions build workflow.
- Android manifest, permissions, services, accessibility configuration, and resources.
- MainActivity and UI flow.
- AutoClickService click scheduling, dispatch, timing calculations, and error handling.
- FloatingService lifecycle, foreground notification, and countdown behavior.
- NtpTimeSync clock model, synchronization cadence, timeout/retry behavior, and effect on scheduling.
- CycleReportStore and crash logging.
- Native uinput test and its relationship to the Android app.
- Existing tests, build artifacts, and known platform limitations.

## Required outputs
1. A concise architecture map showing components and their responsibilities.
2. A file-by-file summary of critical timing and click paths.
3. A list of confirmed defects, each with file/line evidence and reproduction or validation method.
4. A separate list of hypotheses and unknowns (do not present guesses as facts).
5. A prioritized improvement backlog: P0/P1/P2, expected benefit, risk, effort, and test plan.
6. Compatibility risks for Android 8.1 / API 27 and the target device.
7. A baseline build/test result from GitHub Actions, if the workflow can be run. Clearly state if it was not run.
8. Recommendations for safe instrumentation to measure timing accuracy on the real device.

## Audit constraints
- Read-only: do not change app source, Gradle files, or the existing Android build workflow.
- Do not change the default branch.
- Do not claim sub-millisecond or hardware-level accuracy without measurements.
- Do not recommend disabling Android security protections as a routine solution.
- Do not introduce paid services or API dependencies in the audit.
- Cite official Android/Gradle/GitHub documentation for platform claims.

## Completion format
Use the headings: Executive summary, Current architecture, Verified findings, Risks and unknowns, Prioritized recommendations, Build/test evidence, Questions requiring owner approval.
