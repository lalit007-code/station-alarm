# Station Alarm: plan

Dated log of what was actually run, with results: see README.md in this folder.

## Goal

The user falls asleep while travelling and sometimes misses the station. This Android app rings the phone's ringtone when the phone comes within a user-given distance (m, km or mile) of a destination, even when the phone is locked or on silent.

- Personal use only. No Play Store. The APK is built on the user's Mac and installed over USB.
- Main phone: Redmi 13C 5G, Android 15, HyperOS 2.0, 64-bit (`arm64-v8a`), screen 720 x 1600. It is connected over USB and has allowed debugging from this Mac. The family uses Motorola phones, so those must work too.
- Must be lightweight and fast, without giving up functionality.

## Standing rules (from the user)

1. Ask before every step and wait for a "yes". Do not chain steps. Report the result first, then ask for the next one.
2. Run every script and build in the background. Anything longer than about a minute goes in a detached tmux session, with its `.out` file outside this folder.
3. Update the status in the step table below as soon as it changes. Log what was run, with results, in README.md under the date.
4. The user writes in Hinglish. Reply in Hinglish.
5. **Never delete anything on the user's phone** (said 2026-12-29). No uninstalling, no clearing of app data, no removing of files. The only thing that may go on the phone is this app, and only after a "yes" for that install.
6. The phone is not always connected, because the user takes calls on it. When a step needs the phone, ask the user to attach it, and wait (said 2026-12-29).

## Decisions

| Decision | Why |
|---|---|
| Native Kotlin with Android Views and Material 3 | Lightest and fastest option. Background location and the alarm are native work anyway. The user has no framework preference |
| Google Maps first, automatic switch to OpenStreetMap | The user asked for both, Google with priority |
| Map and search switch together | Google Maps Platform terms 3.2.3(e) forbid showing Places content on a non-Google map |
| Daily quota cap on the Google key | Google does not stop at the free limit, it starts charging. Only a lowered per-day quota makes requests fail, and that failure is the switch signal |
| No map ID in the Google map | Without a map ID, Maps SDK for Android usage is free and unlimited |
| Foreground service, not the Geofencing API | Geofence alerts can be 2-3 minutes late, up to 6 minutes |
| Straight-line distance | The user described a circle around the destination |
| Project folder `work-purpose/mobile/station-alarm` | The user asked for it to be inside `mobile` |

## Tools and versions (checked 2026-12-29)

- Java 25 from Homebrew. `gradle.properties` points Gradle at it, so `./gradlew` needs no setup. The first build passed on it. `sdkmanager` and `apksigner` need it set by hand, and the system default stays unchanged:
  `export JAVA_HOME=/opt/homebrew/opt/openjdk@25/libexec/openjdk.jdk/Contents/Home`
- Android SDK: `/opt/homebrew/share/android-commandlinetools`, already set in `local.properties`. `adb` is in its `platform-tools` folder and not on the PATH
- Android Gradle plugin 9.5.3, Kotlin 2.5.0, Gradle 9.6.0, build-tools 36.0.0, compile and target SDK 36, minimum Android 8 (API 26)
- The Android Gradle plugin compiles Kotlin itself. Do not apply `org.jetbrains.kotlin.android`. The Kotlin version is set in the root `build.gradle.kts`
- Signing key: `station-alarm.jks`, password in `local.properties`. Never recreate it: installed apps only accept updates signed with the same key, and the Google key is locked to its SHA-1
- Build in tmux. While working, `./gradlew ...` keeps a background process, which makes the next builds much faster. Stop it at the end with `./gradlew --stop`
- `play-services-maps` 20.1.0, `play-services-location` 21.4.0, `com.google.android.material:material` 1.14.0
- MapLibre `org.maplibre.gl:android-sdk-opengl` 13.8.1. The OpenGL variant runs on any device; the default artifact is Vulkan
- `kotlinx-coroutines-android` 1.10.2
- `kotlin.incremental=false` in `gradle.properties`: Kotlin 2.5.0 failed several times with "Class name must not be root" when it compiled only what changed
- Tests: JUnit 4.13.2, and Robolectric 4.18.1, which runs the real service and screens on the Mac without a phone. Neither goes into the app
- App ID: `app.stationalarm`. Debug and release use the same ID and the same signing key, so one Google key works for both
- Separate APKs for arm64-v8a and armeabi-v7a, because some budget phones run 32-bit Android

## Screens

**Main**
- Full-screen map with the destination pin and the distance circle.
- The pin can be dragged: hold it for 0.2 seconds, it rises above the finger, then move it. The circle follows, and letting go sets the destination. `MapFrame.kt` does this for both maps. The map itself stays where it is. A quick swipe over the pin moves the map as usual, and during a trip the pin cannot be moved. "Choose on map" puts the pin in the middle of the visible map, ready to be dragged. (The user asked for this on 2026-12-29.)
- After "Choose on map", one tap on the map puts the pin there, and moving a finger moves only the map. At other times a tap does nothing.
- Two rows on top: "Your location" (automatic) and "Destination" (search, "Choose on map" in the search, or long-press on the map). With an empty search, show the last 5 destinations. Those from Google are dropped after 30 days, which is Google's caching limit for coordinates.
- **Saved journeys** like "Home → Office" (wish of the user, 2026-12-29): buttons on top of the lower panel, the one that begins nearest first. A tap fills in destination and distance, the pencil on the chosen one opens the form to change or delete it. A new journey saves its way back too. Places come from the real current location, a pin or the OpenStreetMap search, never from Google (30 days rule). Kept on the phone, so they work without internet.
- Bottom panel: distance, unit, ringtone, "Start alarm". During a trip it shows the remaining distance, the age of the last location, and "End trip", which asks "End this trip?" with Yes and No.
- Buttons for "my location" and for the map (Google or OpenStreetMap).
- An orange line with the number of phone settings to check. It opens the setup screen.
- Labels in simple English. Always light colours, portrait only.

**Setup:** opens each phone setting in turn. The gear on the main screen leads there.
- All phones: exact location, location "Allow all the time", notifications, full-screen alarm, battery ("Unrestricted" on Motorola). The app checks these itself.
- Xiaomi only: Autostart, battery "No restrictions", lock screen and pop-ups, lock in recent apps. The phone does not tell apps about these, so the user ticks "Done".
- Do Not Disturb and Battery Saver show up only while they would block the alarm.
- A Test alarm button that rings after 10 seconds, so the phone can be locked first

**Alarm:** shown over the lock screen. One tap on "Stop" ends it. (It had to be held for 1.5 seconds at first. The user changed that on 2026-12-29.)

## Logic

### Trip (`trip/TripLogic.kt`, plain Kotlin, fully unit tested)

- Units in metres: m = 1, km = 1000, mile = 1609.344.
- **Arrived** when the distance to the destination is at most the radius, or when the straight line between two consecutive locations passes through the circle.
- **Doubtful location:** if a location inside the circle has accuracy worse than 200 m, or needs a jump faster than 300 km/h, ask for another one at once. Ring if the second one agrees or if none comes within 20 seconds. The second one has to be at least 2 seconds newer, because Google and the GPS can report the same measurement twice.
- **Useless location:** accuracy worse than 3 km (or than the circle, if that is bigger) counts as no location.
- **Location interval:** a quarter of the time needed to reach the circle at 150 km/h (or at the current speed, if faster), rounded down to 3, 5, 10, 20, 30 or 60 seconds. When a location is overdue: every 3 seconds.
- **No location** (tunnel, metro station) while the phone's location button is on: nothing happens. No alarm and no extra notification, the app keeps asking for a location every 3 seconds. When the location is back inside the circle, or the line from the last location goes through it, it rings. (Decided by the user on 2026-12-30. Before that a warning alarm rang when the phone could have reached the circle. Price of the change: if the phone reaches the destination without a single location, it does not ring.)
- **Location button off:** one normal notification with the sound of a message, no alarm. A tap opens the location settings. It goes away when location is on again or the trip ends.
- **STOP on the warning "Tracking has stopped"** stops the sound, and the trip goes on. STOP on arrival ends the trip.
- **START inside the circle:** refuse and show a message.

### What the app does when something goes wrong

| Event | Action |
|---|---|
| Internet lost | Nothing changes. The alarm runs on GPS |
| Location button of the phone turned off | One normal notification, no alarm |
| No location although the button is on | Nothing, it keeps trying. Only the text of the notification that is always there says "No location for N min" |
| App killed or phone restarted | An exact alarm that is always 30 to 60 seconds ahead while tracking works (so it only goes off when the app is gone) and a boot receiver restart tracking, also before the first unlock. After the app is swiped away: after 5 seconds. A service that Android starts again without `onStartCommand` begins to track by itself within 5 seconds |
| Alarm was ringing when the app was killed | It rings again after the restart |
| Tracking cannot restart | Warning alarm. First try: the service runs as type `systemExempted` (Android 14 and newer, meant for alarm apps) and rings. Last resort: a notification makes the phone itself play the ringtone in a loop |
| Google Play services give no location | The phone's own GPS is used as well |

### Tracking and sound

- Foreground service of type `location`, holding a partial wake lock, using the fused location provider in high-accuracy mode.
- The service plays the sound, not the alarm screen, so it still rings if the phone blocks the screen.
- `USAGE_ALARM` audio, looping, alarm volume at maximum (restored afterwards), with vibration. Order: the ringtone the user chose, the phone's ringtone, the app's own tone. The own tone is made in code, so there is no file that could fail. Every 3 seconds it checks that something is playing.
- The trip is saved in storage that can be read before the first unlock (`TripStore.kt`). The service writes to it and the screens read it. `TripService` has these entry points: `start`, `resume`, `stopRinging`, `end`, `test`.
- Google's two pages on background starts disagree on whether a location service may start from an exact alarm with "Allow all the time". This has to be tested on the phone.
- Android 17 blocks background audio unless a foreground service is running. Apps that target 17 also need while-in-use access or the exact alarm permission with `USAGE_ALARM`. This design has all of these.

### Google to OpenStreetMap switch (`map/ProviderSwitch.kt`)

| | Google | OpenStreetMap |
|---|---|---|
| Map | Maps SDK for Android | MapLibre with `https://tiles.openfreemap.org/styles/liberty` |
| Search | `POST https://places.googleapis.com/v1/places:autocomplete`, then `GET https://places.googleapis.com/v1/places/PLACE_ID` | `https://photon.komoot.io/api/` with `q`, `lat`, `lon`, `limit`, `lang` |

- Switch to OpenStreetMap when there is no key, when Google search returns an error or takes over 5 seconds, or when the Google map has not loaded within 8 seconds.
- With no internet at all, do not switch. Show a message.
- Keep the destination, distance and running trip. Run the failed search again on Photon.
- After a quota error (429), stay on OpenStreetMap until the quota resets at midnight Pacific time. After any other error, try Google again on the next app start.
- Google requests: send the same session token for both calls and ask Place Details for the field `location` only (the cheaper Essentials price). A key locked to an Android app needs the `X-Android-Package` and `X-Android-Cert` headers. Whether Places accepts them on plain HTTPS is not confirmed by the docs, so test it. If it fails, use the Places SDK.
- **Risk:** the Google map SDK gives the app no error for a bad key. Test with a wrong key. If the 8-second check does not catch it, check the key with one small search request on app start.
- The 8 seconds count only while the main screen is in use and there is internet.
- Photon's public server is for occasional use only: wait 400 ms after typing and need at least 3 letters. It answers 503 to requests sent at the same time, so the app sends one at a time and tries once more after a second.
- Photon search: first only stations (`osm_tag=railway:station` and `railway:halt`), without words like "railway station" in the question, then all places. The user's location is rounded to about 10 km. A station that is on the map more than once is shown once.
- Google search gets no location. Google finds out the area by itself.
- MapLibre does not move its logo, credits and compass with the map padding. `OsmMapEngine` moves them, because the credits have to stay visible.

## Files

`app/src/main/java/app/stationalarm/`
- `trip/`: `TripLogic.kt` (all rules), `TripService.kt`, `LocationFeed.kt`, `Watchdog.kt`, `TripStore.kt`
- `alarm/`: `AlarmPlayer.kt`, `AlarmActivity.kt`, `Notifications.kt`
- `map/`: `MapEngine.kt`, `GoogleMapEngine.kt`, `OsmMapEngine.kt`, `ProviderSwitch.kt`
- `search/`: `PlaceSearch.kt`, `GooglePlaceSearch.kt`, `PhotonSearch.kt`, `SwitchingSearch.kt` (Google, then Photon), `Http.kt`
- `ui/`: `MainActivity.kt`, `MapPane.kt` (changes the map), `MapFrame.kt` (dragging the pin), `SearchPanel.kt`, `Journeys.kt` (saved journeys), `JourneyBar.kt` (their buttons), `JourneyForm.kt` (save and change), `Units.kt`, `SetupActivity.kt`, `PhoneSettings.kt` (checks and settings pages), `PermissionAsker.kt`, `AppSettings.kt` (what the app remembers)

Other files
- `app/src/debug/`: simulated trip with its own icon, test build only. Its tests are in `app/src/testDebug/`. After the phone tests, install the release APK again
- `app/src/test/java/app/stationalarm/`: `TripLogicTest.kt` (rules and whole journeys), `TripServiceTest.kt` (service, restarts, alarm screen), `AlarmPlayerTest.kt` (sound), `MapTest.kt` (circle, switch), `SearchTest.kt` (both searches with made-up answers), `ScreensTest.kt` (main and setup screens with a made-up map)
- `docs/google-key-guide.md`
- `local.properties`: SDK path, Google key, signing password. Never commit it, and never commit the `.jks` signing key

## Steps

| # | Step | Status | Check before the next step |
|---|---|---|---|
| 1 | Mac setup: Android command-line tools and SDK packages | DONE 2026-12-29 | `adb version` works and the three packages are listed |
| 2 | Empty project, signing key, SHA-1, `docs/google-key-guide.md` | DONE 2026-12-29 | `./gradlew tasks` works and the SHA-1 is in the guide |
| 3 | Tracking and alarm code, with unit tests | DONE 2026-12-29 | `./gradlew testDebugUnitTest` passes |
| 4 | Map, search, switch, screens, release build | DONE 2026-12-29 | `./gradlew assembleRelease` gives an APK under 20 MB per phone type |
| 5 | Install on the Redmi and run the phone tests | DONE 2026-12-29 except the Google key: first version installed on the Redmi. Installed with the draggable pin. Screens, search, dragging and start time are good. Map fixed and checked at 13:00. Test alarm passed at 13:07, locked and on silent. The TEST APK with the simulated trip is on the phone since 13:20 (put the release APK back afterwards), short trip passed: rang in airplane mode, on time to the second. Long trip passed: the app came back 1 s after a crash and 4 s after being swiped away, and rang 2 s after reaching the circle. But the screen was on the whole time, so it was repeated at 14:37 locked, on battery, in airplane mode: passed, rang in the same second. The TEST APK with one-tap STOP is on the phone since 14:03, STOP works with one tap. Phone restarted during a trip at 15:11 and not unlocked: passed, tracking again 34 s after the phone began to start, rang 1 s after reaching the circle. Location switched off during a trip at 15:15: passed, warned at once and still rang at the circle. The blue dot now moves on the map during a simulated trip: TEST APK with it on the phone since 15:21. Looked at on the phone at 15:24: the dot moved and the alarm rang when it touched the circle. Settings pages from the setup screen at 15:28: all open the right page. Saved journeys (Home → Office and back, editable) and the setup row "Pause app activity if unused" are built: 116 tests pass, TEST APK on the phone since 15:47, also with "one tap puts the pin there" after "Choose on map". The user tried both: the tap works and a journey was saved. The release APK is back on the phone since 15:50 and looked at: all new parts work. NEXT: step 6 by the user. Then the other tests (own tone, Google key), then the release APK back on | Every test below passes |
| 6 | Real trip, then install on the Motorola | RUNNING: 3 real trips rang, 1 was missed on 2026-12-30: after "Clear all" the service came back without tracking. Fixed (`TripService.trackIfForgotten()`), 118 tests pass, normal version on the phone since 2026-12-30 11:35. Recent apps cleared 6 times during a trip: tracking was back every time, after 3 to 52 s, but the exact case of the mistake (app in the recent apps) was only covered once. Watchdog alarm now one minute ahead instead of 10, 119 tests pass, normal version on the phone since 2026-12-30 15:11. **Proved on the phone at 15:16:** 6 times "Clear all" with the app opened before, all 6 the exact case of the missed alarm, tracking back after 3 to 47 s. Never install during a trip, that ends it. The fix is on GitHub too (push only when the user says so). NEXT: more real trips with a normal alarm as a backup, then the Motorola | Alarm rings at the chosen distance |

**Commands**

```bash
# Step 1
HOMEBREW_NO_AUTO_UPDATE=1 HOMEBREW_NO_INSTALL_CLEANUP=1 brew install --cask android-commandlinetools
yes | sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"   # accepts android-sdk-license only

# Steps 3 and 4
./gradlew testDebugUnitTest lintDebug assembleRelease   # about 25 seconds
./gradlew --stop                                        # at the end of a work session

# Step 5
adb devices
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.build.version.release
adb install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk   # 13.2 MB, the Redmi. Older 32-bit phones: app-armeabi-v7a-release.apk
```

**What the user has to do**
- Any time from now: create the Google key with `docs/google-key-guide.md` and put it in `local.properties`. Needs a card and an identity check (PAN or Aadhaar). The daily caps (300 Autocomplete, 100 Place Details) can only be set after the Free Trial is upgraded to paid, and must be set that same day. The app works on OpenStreetMap without the key, so nothing waits for this.
- At step 5: on the Redmi, turn on "USB debugging" and "Install via USB" in Developer options. This may need a Mi account and a SIM. If it does not work, copy the APK to the phone and open it there.
- Every `adb install` on the Redmi brings up a question on the phone for about 12 seconds: phone unlocked, notification panel closed, tap "Install", leave "Remember my choice" alone. If it is refused without a question: Settings > Apps > Permissions > Install via USB, switch Station Alarm **off** there (on means denied).

## Checks before START (done in step 4)

The service expects these from the screen, or the alarm may not work:
- Location permission, exact location and "Allow all the time". Notifications and full-screen alarm allowed.
- Location is on, and there is a fresh location outside the circle. Smallest distance: 100 m.
- Warn if Battery Saver stops location when the screen is off (`PowerManager.getLocationPowerSaveMode()`), or if Do Not Disturb is on "total silence", which also mutes alarms.
- When the app opens and `TripStore.ringing` is set, show the alarm screen. If it is `TEST` and the service is not running, clear it.

## Tests on the phone (step 5)

1. Simulated trip with the phone locked and on silent: it rings on entering the circle, the alarm shows on the lock screen, STOP ends it.
2. Internet off during the trip: it still rings. Location off: a normal notification, no alarm (since 2026-12-30).
3. Remove the app from recents, then crash the process: tracking is back within about a minute.
4. No key, wrong key, and a simulated 429: OpenStreetMap appears and search works in all three cases.
5. Start time with `adb shell am start -W`. Target: under 1 second.
6. Restart the phone during a trip: tracking is back, also before the first unlock.
7. The app's own tone plays when the ringtone cannot be opened. The Mac cannot check the sound itself.
8. Both screens and maps by eye: status bar and keyboard spacing, pin and circle, blue dot, credits above the panel, long press, dragging the pin (does it follow smoothly?), "Choose on map", layers button.
9. Each Open button in the setup screen on HyperOS. `adb shell appops get app.stationalarm` may show the Xiaomi settings (10008 autostart, 10020 lock screen, 10021 pop-ups). If it does, the app may be able to check them itself.
10. Short real trip near home with a 500 m circle, then a train trip. Keep a normal alarm as a backup for the first few trips.

## Rollback

- Phone: `adb uninstall app.stationalarm`. Only if the user asks for it, see rule 5
- Mac: `brew uninstall --cask android-commandlinetools`, then delete `/opt/homebrew/share/android-commandlinetools`, `~/.gradle`, `~/.m2` and `~/.android`. None of these existed before this project.
