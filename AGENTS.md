# Rules for AI coding agents (Member A work)

1. Implement only what the current step prompt lists. Make no architectural decisions.
2. If anything is ambiguous, or needs a contract, schema, dependency, manifest or permission change that the prompt does not list, STOP and report it. Do not guess.
3. Never edit files in `core/model/` or `core/repository/` unless the prompt names the exact file and the exact change. Member B reviews contract changes.
4. Never edit Member B areas: `monitoring/files`, `feature/*`, `ui/*`, `security/auth`, `MainActivity.kt`.
5. Never add a dependency, permission, receiver, service or Gradle setting unless the prompt names it exactly.
6. Evidence rules: timestamps are Long epoch milliseconds; unavailable data is null plus an explicit status (never "N/A", "", 0); records are idempotent by stable ID; standby records are LIGHTWEIGHT_STANDBY / belongsToRepairSession=false / sessionId=null; the 3-day cleanup touches standby rows only; ordinary USB signals never claim a file transfer; UsageStats never claims what happened inside another app.
7. Expected outcomes use typed results or statuses; unexpected failures throw; CancellationException is always rethrown.
8. Source sets: fakes and fixtures live in `app/src/debug`; never reference them from `app/src/main`.
9. Every step ends with: build result, test result (what was run, what was not), files changed, deviations from the prompt, and open questions. Never claim a test passed unless it was run.
10. Real-device behaviour (Usage Access, reboot, Doze, OEM battery managers, USB, SAF providers) cannot be verified by an agent. Say "not verified on a device".
