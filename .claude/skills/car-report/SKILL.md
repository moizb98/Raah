---
name: car-report
description: Use when Moiz brings results from the car - photos of the car log or screens, or notes on what worked or failed on the real head unit. Records the facts and fixes the faults.
---

# Car report

1. **Read everything he sent,** every photo included. Quote a value only if it is legible; otherwise ask for that one photo again.
2. **Sort each point** into one of these:
   - *Fact about the unit:* how the hardware or its Android behaves
   - *Fault:* Raah did something wrong
   - *Passed:* a checklist row that worked
   - *Unclear:* needs one more check
3. **Record the facts** in the "My setup" table in `CLAUDE.md`, replacing what they correct. Write "Probably" or "not confirmed" when the evidence is thin. Never turn a guess into a fact.
4. **Find the cause of each fault** in the code before changing anything, using the car log's times. If several causes fit, say which evidence would decide, and add it to the car log if it is missing.
5. **Fix the faults** and add a test that would have caught each one where that is possible without the car.
6. **Update `docs/CHECKLIST-RAAH.md`:** keep rows that failed, are unclear or were affected by the fix, and add new ones needed.
7. **Report:** each point he raised, its cause, and whether it is fixed. Then tell him to type `/ship` for the new APK.

Music, GPS and key-off behaviour differ between the emulator and the unit. When they disagree, the car is right.
