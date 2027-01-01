# Raah: a car home screen for my head unit

Raah ("road" in Urdu) is a personal Android home-screen app for one car head unit. It is for my own use, not for sale or the Play Store.

There are no phases. Do the whole of what I ask for in one go, and do not stop to wait for car results unless the work cannot continue without them. Say what still needs checking in the car.

Raah is in `home/`. Raah Test, the finished app that found out what the unit can do, is in `app/`. `CHANGELOG.md` shows what is already built: read it before starting. Where it differs from the feature lists below, the changelog is newer.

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
- Song information comes from other apps' media sessions, which needs Notification access granted by me. Some cheap units hide that permission screen.
- The unit may cold boot or wake from sleep when the key turns. Handle both.
- Save data as it changes. Never rely on a shutdown event, because the power is cut without warning.

## Features: core home screen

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
- **Music card:** play/pause, next, previous. Title, artist, art and seek only if the unit provides them (see My setup).

## Features: map, Sport and fuel

- **Map card:** dark, simple, offline. My position, direction and speed on Lahore's main roads. No search, routing or traffic. Use OpenStreetMap data with the required credit on screen, packaged as a small offline file. Do not bulk-download map tiles from OpenStreetMap's servers. Compare a light offline map library with a custom drawing of main roads, and pick by memory use.
- **Directions:** one large button that opens Open Headunit, where my phone runs Google Maps.
- **Sport:** large GPS speed, plus a 0-60, 0-80 and 0-100 km/h timer with best times. State the likely GPS error. Show "Closed road or track only".
- **Fuel log:** date, litres, price and odometer. Shows km per litre, cost per km and monthly spend. Export to CSV. Entry only while stopped.

## Later ideas, only when I ask

Speed alert, service and document reminders, trip history, last parked location, offline prayer times, travel dua audio, music visualiser.

## Shortcuts

- `/ship`: I type this when a change is ready. Changelog, push, build, fixes, APK link and car checks.
- `/car-report`: I send photos or notes from the car. Record the facts, then fix the faults.
- `head-unit-reviewer`: checks a finished change against the rules above. Once per change, not per edit.
- A check stops any commit that contains a signing key. Never work around it.

## Done means

- The build passes and the APK is downloadable.
- You tested what can be tested without the car, and listed plainly what was **not** tested on the real unit.
- You gave me short install steps using a USB stick, and what to check in the car.
- `CHANGELOG.md` is updated.
