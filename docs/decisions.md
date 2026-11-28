## D-001 File scan persistence
FileScanExecutor (Member B) persists its own result through FileInventoryRepository.saveScanResult. Member A's scheduler/controller only calls execute() and reads the returned FileScanResult. Decided by Member A; Member B to confirm in review.

## D-002 Standby interval
The Lightweight Standby collection interval is a user/developer setting stored in DataStore, defaulting to 30 minutes, never below the WorkManager minimum of 15 minutes. The final default will be chosen after measuring 15, 30 and 60 minutes on real phones.

## D-003 Full-session retention
The app never auto-deletes Full-session records in V1. Only Lightweight Standby records are removed by the 3-day cleanup. Any manual delete/export feature is a later decision.
