---
name: ship
description: Finish a piece of Raah work - changelog, commit, push, wait for the GitHub build, fix failures, then give Moiz the APK link and car checks.
disable-model-invocation: true
---

# Ship

Moiz runs this when a change is ready for the car. Carry it through to a downloadable APK without stopping between steps.

1. **Look.** Run `git status` and read the full diff. Never commit to `main`: use the current work branch, or make one. Commit only what belongs to this change.
2. **Review.** If code under `home/` changed, run the `head-unit-reviewer` agent once on the diff. Fix what it confirms as "Must fix".
3. **Write it down.** Update `CHANGELOG.md` in plain words, from the driver's point of view. If there is something new to check in the car, add a row to `docs/CHECKLIST-RAAH.md`.
4. **Test.** Add or update unit tests for changed logic, and a step in `scripts/home-test.sh` for a changed screen. A cloud session often cannot reach Google's Android servers, so GitHub does the compiling.
5. **Push.** Fetch first. If the remote branch has moved, bring its changes in; never force-push, because other sessions work in this repository. Then commit and push.
6. **Wait for the build.** Find the "Build APK" run for this exact commit: `gh run list --branch <branch> --json databaseId,headSha,status,conclusion`. It takes about 10 minutes. Check both the build job and the two emulator jobs.
7. **If it fails,** read the failing step with `gh run view <id> --log-failed`, fix the cause, and push again. Never skip, delete or loosen a test to get a pass. After three failed attempts, stop and explain what is wrong.
8. **Report,** short and in plain words:
   - the link to the run, where **raah-apk** is under Artifacts, and the version number (0.2.<run number>)
   - install steps: unzip, copy `raah.apk` to the USB stick, open it in the unit's file manager, Install
   - what to check in the car for this change, while parked unless it needs a drive
   - what was **not** tested on the real unit

If the build passed only in part, say so first. Do not merge a pull request unless Moiz asks.
