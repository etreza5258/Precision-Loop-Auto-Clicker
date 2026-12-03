# Precision Loop AI Team

## Mission
Improve the existing Precision Loop Auto Clicker safely. Preserve current working behavior unless a change is reviewed and approved.

## Team roles
- **Technical lead / coordinator:** turn goals into small, testable tasks; compare proposals; maintain the roadmap.
- **Researcher:** investigate Android platform behavior, timing APIs, accessibility/uinput constraints, and relevant documentation. Cite primary sources and distinguish verified facts from hypotheses.
- **Android engineer:** implement approved changes in isolated branches and keep changes focused.
- **Independent reviewer:** inspect diffs for correctness, regressions, security, compatibility, and unnecessary complexity.
- **QA/build engineer:** run the existing GitHub Actions build and tests; report what was and was not tested.

These are role definitions, not claims that separate AI agents are already connected.

## Operating rules
1. Never push experimental changes directly to `main`.
2. Work in a task-specific branch and submit a pull request.
3. Do not merge or release without the repository owner's explicit approval.
4. Before editing, inspect the relevant code and document current behavior.
5. Keep changes small. Avoid broad rewrites, unrelated refactors, unused code, and unnecessary comments.
6. Preserve the existing auto-clicker behavior unless a change is explicitly approved.
7. Do not claim device-level timing, touch, LTE, or performance tests passed unless they were run on the target hardware.
8. Build and automated tests are necessary but do not replace testing on the Samsung SM-A260F running Android 8.1.
9. Treat Android 8.1 (API 27) compatibility as a key constraint. Review target SDK and newer platform behavior carefully.
10. Never put API keys, passwords, signing keys, personal data, or other secrets in source files, issues, logs, or prompts. Use GitHub Actions secrets only when an external model integration is deliberately enabled.
11. Do not send private user data or secrets to third-party model APIs. Use only the minimum code/context required for a task.
12. For every proposal, state expected benefit, implementation cost, risks, compatibility, and a way to measure success.

## Project priorities
1. Timing accuracy and repeatability.
2. Reliable click dispatch and cycle behavior.
3. Stability and recovery from failures.
4. Low CPU/memory overhead.
5. Maintainability and user experience.

## Required pull request checklist
- [ ] Scope and reason are clear.
- [ ] Existing behavior and affected files were inspected.
- [ ] Changes are limited to the approved task.
- [ ] Android compatibility was considered.
- [ ] Build/test results are linked or summarized.
- [ ] Untested hardware behavior is explicitly identified.
- [ ] No secrets or personal data were added.
- [ ] Independent review completed.
