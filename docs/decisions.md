# Architecture and policy decisions

## D-027 — Partial-baseline activation policy

**Status:** Confirmed

**Authority:** Android Repair Session Audit Project Master Reference. The user-confirmed
interpretation is that the Master Reference supersedes conflicting wording in `Explanation.txt`.

**Decision:** An incomplete baseline does not activate monitoring. A newly created session remains
`PREPARING`; owner confirmation acknowledges the incomplete run and authorizes retry or
reconciliation only. The session may enter `ACTIVE`, and the operating mode may enter
`FULL_REPAIR_SESSION`, only after a complete baseline covering the frozen selected scope is
available. Until that point, the previous operating mode and its schedules remain in effect.

**Consequences:** Partial runs and their receipts remain PARTIAL historical evidence. Confirmation
must be tied to the run being retried and cannot be carried forward. Recovery from interrupted
baseline preparation does not create a session-monitoring gap or claim missed activity was
reconstructed. Recovery of an interrupted active session remains separate and preserves its
existing baseline and unknown-gap semantics.

**Record note:** No pre-existing D-027 decision file or entry was present in the repository copy.
This entry records the policy resolution requested before integration.