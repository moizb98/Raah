# Raah: a car home screen for my head unit

Raah ("road" in Urdu) is a personal Android home-screen app for one car head unit. It is for my own use, not for sale or the Play Store.

Work in phases. **Build Phase 0 first, then stop** and wait for my test results from the car before starting Phase 1.

## My setup

| Item | Detail |
|---|---|
| Car | Toyota Yaris 1.3 GLi CVT |
| Head unit | Nakamichi NAM5210, possibly not an original one |
| Android | 9 (API 28). The unit shows "16", but that is only a label |
| RAM | Reports 6.4 GB, not confirmed. Keep to a 2 GB budget. 32-bit system |
| Screen | 10 inch, 1280 x 720, 160 dpi, landscape |
| Installing apps | APK install works |
| Internet in car | Not always available |
| Phone | OnePlus Nord CE 5G |
| Android Auto | Open Headunit, wired only |
| Bluetooth music app | Title, artist and position; play, pause, next, previous. No cover art, no seek. Keeps playing in the background |
| Key off | Probably sleeps and wakes again (it ran 3.3 days without a restart), but can also lose power. Handle both |
| Headlights | Dim the screen from 255 to 76. Android stays in day mode |

## Rules

1. **Original work only.** The idea was inspired by car home-screen apps such as Ignis, but do not copy any app's name, screens, layout, artwork, animations, sounds or text. No car-maker logos or badges.
2. **Light first.** Target: smooth on 2 GB RAM, under 150 MB memory in use, no 3D engine, no video backgrounds, no heavy blur.
3. **Offline first.** Everything works without internet unless marked otherwise. No accounts, ads, analytics or paid services.
4. **Never fake a value.** If the unit does not provide something, hide it or say "Not available".
5. **Safe to remove.** Raah must never block access to the stock home screen, radio, reverse camera or settings. Uninstalling restores everything.
6. **Glanceable.** Touch targets at least 64 dp, high contrast, no typing while moving.
7. Assume nothing about the head unit. Where behaviour is unknown, test it and report it.
8. I am a beginner with Android tooling. Explain any step I must do in plain words.

## Out of scope

OBD adapter and engine data, CarPlay, a goodbye screen, synced lyrics, voice control, video backgrounds.

## Technical choices

- Kotlin, minSdk 26, targetSdk 30. Prefer plain Views and Canvas over heavy frameworks. Justify every added library.
- Build the APK with **GitHub Actions** on each push and attach it as a downloadable artifact, because a cloud coding session may not reach Google's Android servers.
- Use one fixed signing key from the first build, so that updates install over the old version and keep my settings. Keep the key in GitHub Actions secrets, not in the code, and tell me how to back it up.
- Android 11 hides other installed apps by default: declare the needed `<queries>` for launchable apps.
- Song information comes from other apps' media sessions, which needs Notification access granted by me. Some cheap units hide that permission screen, so Phase 0 must check it.
- The unit may cold boot or wake from sleep when the key turns. Handle both.
- Save data as it changes. Never rely on a shutdown event, because the power is cut without warning.

## Phase 0: test app ("Raah Test")

A small, plain APK with one screen of results and a "Save report" button that writes a text file and shows the same text large enough to photograph.

It must find out:

1. **Device:** model, exact Android version, resolution, density, free RAM, free storage, 32-bit or 64-bit.
2. **Home app:** can Raah be set as the default home app, and does the choice survive a restart?
3. **Start-up:** does the unit cold boot or wake from sleep? Which boot or screen-on events arrive, and how long after power-on?
4. **Music:** can Notification access be granted? For each active media session, list the app, title, artist, art, duration, position, and which controls it supports (seek included).
5. **Bluetooth music in the background (critical):** does music keep playing when the Bluetooth app is no longer on screen? Test full screen, and split-screen or picture-in-picture if the unit supports them. This decides how the music card can work.
6. **GPS:** time to first fix, update rate, accuracy, speed and heading.
7. **Sound:** can a welcome sound play over music without stopping it, and how soon after boot is audio ready?
8. **Speed:** frame rate of a simple 2D car animation.
9. **App opening:** list launchable apps and confirm that Open Headunit and the Bluetooth music app can be opened by Raah.
10. **Light signal:** does Android's day/night mode change when the headlights turn on?

Include a one-page test checklist for me to follow while **parked**.

**Stop here and wait for my report.**

## Phase 1: core home screen

- **Setup:** name (default "Moiz"), car, colour, theme, sound, permissions, one step at a time.
- **Welcome:** a short original 2D animation, 3 to 4 seconds, tap to skip. Car reveals from the dark, "Welcome, Moiz", optional sound. Option to play only after the car has been off for a while.
- **Home:** car picture, clock and date, GPS speed, trip time and distance, music card, map card, large app buttons, full app list.
- **Car library:** about 12 original stylised drawings of generic body types: small hatchback, hatchback, compact sedan, sedan, executive sedan, crossover, SUV, large off-roader, pickup, MPV, kei van, coupe. Changeable paint colour, a few rim styles, and a number plate with my own text.
- **My own car:** use a photo from USB or storage instead of a drawing.
- **My own sound:** any audio file up to 20 seconds, with the volume evened out.
- **Themes:** at least 5 accent colours of our own.
- **Day and night:** switches at local sunset, calculated offline. Manual override.
- **Lite mode:** on by default; reduces animations further.
- **Auto-start:** after the welcome, open an app of my choice (Bluetooth music or Open Headunit). Off by default.
- **Music card:** play/pause, next, previous. Title, artist, art and seek only if Phase 0 shows they are available.

## Phase 2: map, Sport and fuel

- **Map card:** dark, simple, offline. My position, direction and speed on Lahore's main roads. No search, routing or traffic. Use OpenStreetMap data with the required credit on screen, packaged as a small offline file. Do not bulk-download map tiles from OpenStreetMap's servers. Compare a light offline map library with a custom drawing of main roads, and pick by memory use.
- **Directions:** one large button that opens Open Headunit, where my phone runs Google Maps.
- **Sport:** large GPS speed, plus a 0-60, 0-80 and 0-100 km/h timer with best times. State the likely GPS error. Show "Closed road or track only".
- **Fuel log:** date, litres, price and odometer. Shows km per litre, cost per km and monthly spend. Export to CSV. Entry only while stopped.

## Later ideas, only when I ask

Speed alert, service and document reminders, trip history, last parked location, offline prayer times, travel dua audio, music visualiser.

## Done means

- The build passes and the APK is downloadable.
- You tested what can be tested without the car, and listed plainly what was **not** tested on the real unit.
- You gave me short install steps using a USB stick, and what to check in the car.
- `CHANGELOG.md` is updated.
