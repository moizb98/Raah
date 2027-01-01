# Changelog

## Driving view

- Your Yaris is now on the left, in its own lane, seen from close behind, with the road running ahead of it.
- What you use while driving is on the right, nearest to the driver: the map and Directions at the top, and below them the song with much larger music buttons.
- The speed chime button is now to the right of the speed, and your drive is in a box under the clock instead of on the milestone.
- The light waves run along the left edge of the road and along a lane line on the right.

The sections from here down to "Offline map of Pakistan" arrived together in 0.2.38.

## New look - the living road

- Home screen: your own Yaris on a motorway with hills. Trees, posts, lane marks and wheels move at the real GPS speed, and rest when the car stands. The light follows the time of day: day, sunset or sunrise, and night.
- The speed stands large in the sky, inside an open dial with a moving needle and a mark at your chime speed. The trip is painted on a milestone, and the live map and Directions are on a motorway sign.
- Music on the home screen: a small cassette whose reels turn, the song and artist, and the time of the song as a winding little road.
- At night, lamps pass along the road under a sky with stars. By day the sky is blue.
- The large buttons have our own line icons for music, Open Headunit, radio, car settings and settings. Other apps keep their icons.
- New music screen: large cassette on a night road, with a calm or an energetic mood. Choose the mood once and Raah remembers it for that song. "Let Raah judge" listens to the unit's own sound, if the unit allows it.
- The song is light along the road: waves in your colour run along both edges on the home screen, and below the cassette on the music screen. They follow play, pause and the mood, not the beat, and sink to a thin line when the music stops.
- Welcome: the headlights come on in the dark, then your own words, shown and spoken. Write them in Settings > Welcome. The voice is made once on the unit, without internet. Then the travel dua for 4 seconds, in silence.
- The colours have English names. Your chosen colour stays.
- Settings > Your car: "My Yaris", a drawing or your own photo. The twelve drawings are unchanged.
- Lite mode is now off at first. Switch it on if the screen is not smooth.
- If the unit cannot keep up with the moving pictures, Raah shows half as many, evenly spaced. The car log says how many a second it managed.
- New letters, Barlow and Amiri Quran, both free (SIL Open Font License).

## Speed chime and Sport

- Speed chime: you set the speed. It sounds once when you go above it, and again only after slowing by 5 km/h. It also works behind other apps.
- A bell button next to the speed mutes it. It lights up while you are above your speed.
- Sport screen: tap the speed. Very large GPS speed and timers for 0 to 60, 80 and 100 km/h with best times. For closed roads or tracks only.

## Drives, fuel and service

- Tap the trip card for your drives. Just after the car starts, it shows a summary of the last drive.
- History: every finished drive, with totals for this week, last week, this month and last month.
- Fuel cost of each drive, from your own km per litre and petrol price. Old drives keep the price of their day.
- Fuel log: date, litres, price and odometer. Shows real km per litre between full tanks, cost per km and monthly spend. Exports as CSV.
- Service reminders for oil, tyres, air filter and AC filter. You choose the distance.
- A new drive starts after more than 30 minutes off, instead of 2 hours.

## Offline map of Pakistan

- New map screen, without internet: all of Pakistan's roads and streets, the car's position, direction and speed. Way ahead up or north up.
- Search for towns, areas, main roads and about 130,000 places. It forgives spelling. Petrol, hospital, food and other groups list the nearest with one tap.
- No typing while the car moves. The groups and the last six chosen places still work.
- "Directions" on a chosen place hands it to the directions app. Google Maps starts guiding there; other apps show the place first.
- The home screen shows a small live map next to Directions.
- The app file grows by about 42 MB, because the map is inside it.

## 0.2.15 and later - after the first drive

- Welcome: still comes when the unit closed Raah while it slept. If the sound system does not start, Raah tries again, and the sound can start 3 or 6 seconds later.
- Dim at night: Raah darkens its own screens after sunset or with the headlights if the unit has not.
- Directions has its own app setting and no longer opens Open Headunit, which keeps its own button.
- Speed can be matched to the car's speedometer. The home screen then says that it is adjusted.
- Car log: a page that shows what happened with the key, the brightness and the welcome.

## 0.2 - Phase 1: Raah, the home screen

- New app, "Raah", separate from Raah Test. It can be installed next to it.
- Home screen: car, clock, GPS speed, trip, music card, directions card, five app buttons and all apps.
- Twelve drawn cars, twelve paint colours, four wheel styles, own number plate, or your own photo.
- Welcome of 3.6 seconds after a full start or after waking, with our own chime, your own sound or none.
- Six accent colours. Day and night change at sunset, calculated offline, and when the headlights dim the screen.
- Optional: open your music app or Open Headunit after the welcome.
- Music buttons talk to the Bluetooth session directly and send "play" or "pause" instead of a toggle.
- Safety net: after a crash, or three failed starts, Raah stops being the home screen by itself.
- Raah Test: a wrong Android name is now recognised. The unit shows "16" but runs Android 9.

## 0.1 - Phase 0: Raah Test

- Test app with ten cards: device, home app, start-up, music, background music, GPS, sound, speed, app opening, light signal.
- Report saved as a text file and shown in large pages to photograph.
- Results are written to disk at once, so a sudden power cut does not lose them.
- GitHub Actions builds the APK, signs it with one fixed key, and tests the app on an Android 11 emulator.
- Safety net: after a crash, or three failed starts, Raah Test stops being the home app by itself.
- GPS stops when the app is out of sight, and the screen is kept on only during tests.
- Install guide and one-page car checklist.
