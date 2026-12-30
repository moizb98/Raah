# Changelog

## 0.1 - Phase 0: Raah Test

- Test app with ten cards: device, home app, start-up, music, background music, GPS, sound, speed, app opening, light signal.
- Report saved as a text file and shown in large pages to photograph.
- Results are written to disk at once, so a sudden power cut does not lose them.
- GitHub Actions builds the APK, signs it with one fixed key, and tests the app on an Android 11 emulator.
- Safety net: after a crash, or three failed starts, Raah Test stops being the home app by itself.
- GPS stops when the app is out of sight, and the screen is kept on only during tests.
- Install guide and one-page car checklist.
