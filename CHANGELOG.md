# Raah: releases log

Newest first. Your version is the number of the download, such as 0.2.55. Every version installs over the one before and keeps your settings. Numbers that are missing here were only test builds.

| Version | Date (Pakistan) | In short | In the car |
|---|---|---|---|
| 0.2.71 | 2 Jan 2027 | Directions inside Raah, without internet: pick a place, tap Go, and the next turn is in the widget. One more cause of closing by itself removed | Not tried yet |
| 0.2.64 | 2 Jan 2027 | Welcome sound goes on behind the reverse camera, search for the volume control, road speed limits, music starts by itself | Not tried yet |
| 0.2.55 | 2 Jan 2027 | No more closing by itself, lighter map | No crash on a long drive with several stops. Volume ring still does not work. Map not tried yet |
| 0.2.49 | 2 Jan 2027 | Volume ring tries four ways | Not reported |
| 0.2.46 and 0.2.47 (the same app) | 2 Jan 2027 | New home screen: the glass cockpit | Closed by itself, jerky map, the unit restarted once |
| 0.2.38 | 1 Jan 2027 | Map, drives and fuel, speed chime, Sport, new welcome | Closed by itself, slow to open apps |
| 0.2.17 | 1 Jan 2027 | Fixes after the first drive | Not reported |
| 0.2.14 | 1 Jan 2027 | First Raah | Worked fine |
| 0.1 | 30 Dec 2026 | Raah Test, which checks what the unit can do | Report received |

## 0.2.71 - Directions inside Raah

- Pick a place on Raah's map, see the real distance and time by road, and tap Go. Raah takes you there by itself, without internet and without another app.
- The next turn shows on the home screen: the arrow, the distance, the street, the time and distance left, and the turn after it. The map with your route is beside it. With the wide map, all of it is on the map. Your own widgets come back when you arrive or tap End. Swiping still works on the way.
- The same on the full map, with the time of arrival, End, and a switch for the voice.
- A recorded voice says the turns, with the music turned down for a moment: "In 500 metres, turn right". It does not say street names. It also speaks while another app is open.
- Miss a turn and Raah finds a new way from where you are.
- If the unit loses power on the way, the directions go on after the start, up to six hours later. Only the place you are going to is saved, never where you are.
- The Directions button now opens Raah's own search. Your other map app is next to Go, for live traffic. Choose it in Raah settings > Your apps > Second map app.
- No live traffic, and times are estimates. Turn bans are almost completely missing in the map data, so the road signs always count.
- The download grows by about 88 MB, because all roads of Pakistan are inside.
- The music screen asked Android every second whether it may listen to the song. When the unit's storage stood still, one answer took 21 seconds, and Android can close an app that waits so long. It no longer waits.
- The car log now notes when any Raah screen stands still, not only the home screen, and what it was waiting for.

## 0.2.64 - Speed limits, music by itself, welcome voice in reverse

- Welcome: if the reverse camera opens, the sound and the words play to their end. If the unit breaks the sound off, Raah goes on from the same place instead of starting again.
- The car log says what the unit did to the welcome sound: muted it, held it, changed the volume, or let it play behind another app.
- New in Raah settings > Car log: "Find the unit's volume control". The unit takes no notice of Android's own volume, so the ring still does not work. This search looks in the unit's own apps and system for the control that does work, listens while you change the volume yourself, and saves what it found in Download / Raah / raah-volume.txt. It changes nothing on the unit. The ring gets connected after that.

- Music starts by itself, 5 seconds after the welcome. If the phone is not connected yet, Raah keeps asking for two minutes. Press pause once and it stops trying. Switch: Raah settings > Welcome > Music starts by itself. It is on.
- Road speed limits: the speed dial shows a small round sign with the limit of the road you are on. It works without internet. Where the map does not know the limit, there is no sign. Most motorways and the GT Road are known, most roads in Lahore are not, and some values are old. The sign on the road always counts.
- Where two roads lie too close to tell apart, such as a flyover or a service road, Raah keeps the limit of the road you were on, or shows nothing.
- Set or correct a limit yourself, while parked: tap the sign, or Raah settings > Speed > Set or correct a road. It lists your last ten roads. Raah saves your limit with the road's name and a rough area (about 200 km, or a few km for small streets), never your position.
- New switch in Raah settings > Speed: the chime can follow the road's limit. It is off at first. Your own chime speed still counts where the road's limit is not known. After a change of limit you have 5 seconds to slow down before it chimes.

## 0.2.55 - Raah closing by itself, and the jerky map

- The cause: the car log of 2 January shows the unit's storage not answering for 6 seconds, and its system for 25. Raah's screen waited for them. Android closes a home screen that waits longer than 5 seconds, often without a word, and then asks for the home app again.
- Raah's screen no longer waits. It saves in the background, and asks about music, volume and GPS in the background. A change counts at once, even while the storage is busy. In a power cut the last moments before it can be lost, as before.
- Raah writes half as often while you drive.
- A fault in the moving map: while driving, it asked for more and more redraws until the unit did nothing else. Now there is one at a time.
- The map in the widget is lighter: it moves only when it has something new to show, copies a finished picture while you drive straight, and no longer sways with small errors of the GPS direction. Opening it no longer makes the screen wait for the storage.
- In Lite mode the waves and the artwork move six times a second, both in the same picture. Measured: without the graphics chip, every picture costs the unit nearly the same, however little moves in it.
- The car log notes how long the unit needs to paint the map.
- The car log notes a freeze while it happens, so that the reason is there even if Android closes Raah.
- New test: a simulated unit whose storage and system stop answering. The version from the car (0.2.47) is closed in it and loses its place as home app. This version goes on.
- Not proven: why the whole unit restarted. Nothing on a simulated unit repeats that.

## 0.2.49 - Volume ring on the real unit

- In the car the ring said "Not available". Raah asked the unit for the new volume at once and gave up if it still told the old one. Now it waits for the answer.
- If the unit does nothing, Raah tries three more ways by itself: the unit's own volume bar, single steps as from a volume button, and the music app's own volume. It keeps the way that works.
- "Not available" appears only after all four have failed. The next turn tries them again.
- The car log says which way worked, and the volume before and after. It also notes once which volume moves when the unit's own knob or another app changes it.

## 0.2.46 and 0.2.47 - Glass cockpit, the new home screen

- A new home screen: a capsule of metal and dark glass with three parts, and metal buttons below it. No road and no car on it any more. The welcome and the dua are unchanged.
- Left: your speed on a dial, with the mark of your chime and this drive's distance and time.
- Right: all of the music. Artwork that Raah draws for each song, because Bluetooth sends no cover. Tap it to play or pause, turn the metal ring around it for the volume. The thin light around the artwork is the song's time.
- Middle: clock, date, song, previous and next, and the waves of light. The waves now move with Lite mode on too, in one narrow strip and ten times a second, so that the unit stays free.
- The light around the capsule grows with your speed.
- Widgets: swipe a part to change it, or hold it to choose from a list. For the sides: speed, map, compass, petrol cost, sun, service and music. For the middle: clock and song, a graph of this drive, the sun's path, or one wide map. Raah remembers your choice.
- Your own buttons: Raah settings > Your apps. Choose 4, 6 or 8, what each opens, its colour and its place. All apps always stays.
- Moved: Raah settings is now at the top of All apps, and can also be one of your buttons. The bell that mutes the chime is at the bottom of the speed dial and appears above your chime speed. Mute is also in Raah settings > Speed.
- No longer on the home screen: the greeting, the cassette and the moving road. The cassette is still on the music screen (tap the song).
- The colour is blue at first. A colour that you chose stays.
- The car log says whether the volume ring changed the unit's volume.
- Split-screen keeps the plain cards.
- New letters, Saira, free (SIL Open Font License).

## Also new in 0.2.46 - after the first drive with 0.2.38

- The home screen rests. The scenery is one finished picture, drawn without the graphics chip, so other apps get the whole unit. The moving road and the waves with the music come back if you switch Lite mode off in Raah settings > Theme. Lite mode is on at first again.
- Coming back to Raah shows the same screen at once. Before, it was built again every time, and the list of apps was read again while you waited.
- Moving pictures stop the moment another app opens over Raah.
- If Raah is closed without a message while it is on the screen, it notes that in the car log and goes back to Lite mode. After three times in a day it steps aside for the unit's own home screen.
- The car log notes when the home screen did not answer for three seconds, and where it was busy.
- GPS: the speed now says how many satellites it hears while it waits. The car log notes how long GPS took.
- Voice: if the unit cannot make the welcome's voice, the settings say why and have a button to the unit's speech settings.

## 0.2.38 - New look, the living road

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

## 0.2.38 - Speed chime and Sport

- Speed chime: you set the speed. It sounds once when you go above it, and again only after slowing by 5 km/h. It also works behind other apps.
- A bell button next to the speed mutes it. It lights up while you are above your speed.
- Sport screen: tap the speed. Very large GPS speed and timers for 0 to 60, 80 and 100 km/h with best times. For closed roads or tracks only.

## 0.2.38 - Drives, fuel and service

- Tap the trip card for your drives. Just after the car starts, it shows a summary of the last drive.
- History: every finished drive, with totals for this week, last week, this month and last month.
- Fuel cost of each drive, from your own km per litre and petrol price. Old drives keep the price of their day.
- Fuel log: date, litres, price and odometer. Shows real km per litre between full tanks, cost per km and monthly spend. Exports as CSV.
- Service reminders for oil, tyres, air filter and AC filter. You choose the distance.
- A new drive starts after more than 30 minutes off, instead of 2 hours.

## 0.2.38 - Offline map of Pakistan

- New map screen, without internet: all of Pakistan's roads and streets, the car's position, direction and speed. Way ahead up or north up.
- Search for towns, areas, main roads and about 130,000 places. It forgives spelling. Petrol, hospital, food and other groups list the nearest with one tap.
- No typing while the car moves. The groups and the last six chosen places still work.
- "Directions" on a chosen place hands it to the directions app. Google Maps starts guiding there; other apps show the place first.
- The home screen shows a small live map next to Directions.
- The app file grows by about 42 MB, because the map is inside it.

## 0.2.17 - after the first drive

- Welcome: still comes when the unit closed Raah while it slept. If the sound system does not start, Raah tries again, and the sound can start 3 or 6 seconds later.
- Dim at night: Raah darkens its own screens after sunset or with the headlights if the unit has not.
- Directions has its own app setting and no longer opens Open Headunit, which keeps its own button.
- Speed can be matched to the car's speedometer. The home screen then says that it is adjusted.
- Car log: a page that shows what happened with the key, the brightness and the welcome.

## 0.2.14 - Raah, the home screen

- New app, "Raah", separate from Raah Test. It can be installed next to it.
- Home screen: car, clock, GPS speed, trip, music card, directions card, five app buttons and all apps.
- Twelve drawn cars, twelve paint colours, four wheel styles, own number plate, or your own photo.
- Welcome of 3.6 seconds after a full start or after waking, with our own chime, your own sound or none.
- Six accent colours. Day and night change at sunset, calculated offline, and when the headlights dim the screen.
- Optional: open your music app or Open Headunit after the welcome.
- Music buttons talk to the Bluetooth session directly and send "play" or "pause" instead of a toggle.
- Safety net: after a crash, or three failed starts, Raah stops being the home screen by itself.
- Raah Test: a wrong Android name is now recognised. The unit shows "16" but runs Android 9.

## 0.1 - Raah Test

- Test app with ten cards: device, home app, start-up, music, background music, GPS, sound, speed, app opening, light signal.
- Report saved as a text file and shown in large pages to photograph.
- Results are written to disk at once, so a sudden power cut does not lose them.
- GitHub Actions builds the APK, signs it with one fixed key, and tests the app on an Android 11 emulator.
- Safety net: after a crash, or three failed starts, Raah Test stops being the home app by itself.
- GPS stops when the app is out of sight, and the screen is kept on only during tests.
- Install guide and one-page car checklist.
