# Station Alarm: work log

An Android app that rings when the phone comes within a chosen distance of a destination. Design, rules and step status: see plan.md in this folder.

# 2026-12-29

## Planning

- Plan approved by the user. Native Kotlin, Google Maps first with an automatic switch to OpenStreetMap, install over USB.
- Phones: Redmi (main), Motorola (family).
- Project folder: `work-purpose/station-alarm`. The user allowed renaming `mobile` or making a new main folder. `mobile` was left as it is because the running session uses it.

## Step 1: Mac setup

- Before: no Android SDK, no `adb`, no `~/.gradle`, no `~/.android`. Java 25 and 26 from Homebrew. 14 GB disk free.
- Command, run in tmux session `sa-setup`:
  `HOMEBREW_NO_AUTO_UPDATE=1 HOMEBREW_NO_INSTALL_CLEANUP=1 brew install --cask android-commandlinetools`
- Result: installed, version 15859902, in `/opt/homebrew/share/android-commandlinetools`.
- Command, run in tmux session `sa-sdk` with `JAVA_HOME` set to Java 25:
  `yes | sdkmanager "platform-tools" "platforms;android-36" "build-tools;36.0.0"`
- Result: all three installed. platform-tools 37.0.3, platform 36 (revision 2), build-tools 36.0.0.
- Licence accepted: `android-sdk-license` only, the one these packages need.
- Size: 534 MB. Disk free afterwards: 14 GB.
- `adb` is not on the PATH. Use `/opt/homebrew/share/android-commandlinetools/platform-tools/adb`.
- `sdkmanager` prints a deprecation warning (Google now prefers the `android` command) but still works.
- System default Java and shell settings were not changed.

Step 1 is done. Next is step 2, waiting for the user's yes.

## Step 2: project, signing key, Google key guide

- The user asked for this folder to be inside `mobile`. Moved from `work-purpose/station-alarm` to `work-purpose/mobile/station-alarm`. `plan.md` updated.
- Downloaded Gradle 9.6.0 (checksum verified) in tmux session `sa-gradle` and generated the Gradle wrapper with it.
- Wrote an empty app: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts`, manifest, a placeholder `MainActivity.kt`.
- Created the signing key `station-alarm.jks` (alias `station-alarm`, valid 100 years). Its random password is in `local.properties`. Both files are readable only by this Mac user and are in `.gitignore`.
- SHA-1 of the key: `ED:E8:10:E2:87:8F:CD:E4:8D:35:8B:D9:3E:96:B7:75:33:36:AD:E8`
- First build, in tmux session `sa-build`: `./gradlew --no-daemon assembleDebug assembleRelease`. Successful in 1m 18s, on Java 25.
- Result: one APK each for arm64-v8a and armeabi-v7a. Release 20 KB, debug 955 KB (empty app). `apksigner` shows the same SHA-1 in the release APK.
- Wrote `docs/google-key-guide.md` (in Hinglish, for the user) from Google's docs.
- Found while checking the docs:
  - Accounts with an Indian billing address must verify identity within 30 days (PAN, passport, driving licence or voter ID plus an address proof, or Aadhaar through DigiLocker).
  - A Free Trial account is not charged, but it cannot change quotas. Daily caps have to be set on the day it is upgraded to paid.
  - The two quota names in the guide come from a third-party page, not from Google's docs. Check them against the user's console.
- Disk: `~/.gradle` is 1.0 GB. 12 GB free afterwards.

Step 2 is done. Next is step 3, waiting for the user's yes. The Google key is with the user and blocks nothing.

## Step 3: tracking and alarm

- The user connected the Redmi over USB and allowed debugging from this Mac. Read only: Redmi 13C 5G, Android 15, HyperOS 2.0.209, `arm64-v8a`, 720 x 1600, Google Play services 26.49, location on, 43 GB free. **Nothing was installed, changed or deleted on the phone.**
- The user said: "please do not delete anything on my phone". Now rule 5 in plan.md.
- The user had downloaded Expo Go. It is not needed, because the app is native Kotlin.
- Wrote the tracking (`trip/`) and the alarm (`alarm/`), 1 screen, texts, manifest permissions. Added `play-services-location` 21.4.0, and for tests JUnit 4.13.2 and Robolectric 4.18.1.
- Wrote 57 tests: 34 for the rules (with simulated journeys at 20 to 160 km/h, weak locations and lost locations), 17 for the service, restarts and the alarm screen, 6 for the sound.
- Command, run in tmux: `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease`
- Result: all 57 tests pass. Lint: 0 errors, 5 warnings that do not matter here (newer SDK and Gradle available, no app icon yet, backup setting). Release APK 283 KB per phone type, debug 3.4 MB. The SHA-1 in the APK matches the signing key.
- In the simulated journeys the alarm rang at most 4.5 seconds after entering the circle.
- Checked the tests themselves: broke 12 rules one at a time in a copy of the project. The tests noticed all 12.
- Mistakes found and fixed on the way:
  - The backup alarm (played by the phone itself) lost its full volume as soon as the service closed.
  - Without the location permission, STOP would have made the alarm ring again at once.
  - A test alarm started just before a trip would have ended that trip.
  - The same location reported by both Google and the GPS counted as a second opinion.
- Changed from the plan: the top speed is remembered for an hour, not 15 minutes. New rules for jumps over 300 km/h and for locations worse than 3 km. STOP on a warning keeps the trip running. All are in plan.md under Logic.
- Drew the alarm screen on the Mac at the Redmi's size, also with large text and a long station name. It looks right.
- Not tested yet, because it needs the phone: the real sound, the lock screen, and whether HyperOS lets tracking start again in the background. That is step 5.
- `FakeTrip.kt` (the simulated trip for the phone) is not written yet. It belongs to step 5.
- Disk: `~/.gradle` 1.6 GB, new `~/.m2` 224 MB (Robolectric). 11 GB free. The Gradle process was stopped. The `adb` server that `adb devices` started is still running on the Mac.

Step 3 is done. Next is step 4, waiting for the user's yes.

## Step 4: map, search, screens

- Wrote the two maps (`map/`), the two searches (`search/`) and the screens (`ui/`): main, search and setup. Also the app icon, texts, colours and manifest entries. Added `play-services-maps` 20.1.0, MapLibre 13.8.1, Material 1.14.0 and coroutines 1.10.2.
- Wrote 42 new tests: 23 for the screens, 12 for the search, 7 for the circle and the switch. 99 tests in all.
- Command, run in tmux: `./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease`
- Result: all 99 tests pass. Lint: 0 errors, 8 warnings that do not matter here. Release APK 13.2 MB for `arm64-v8a` and 10.2 MB for `armeabi-v7a` (target: under 20 MB). 11.1 MB of it is the engine of the free map. The SHA-1 in the APK matches the signing key.
- Checked the tests themselves: broke 12 rules one at a time in a copy. They noticed 10. Added checks for the other two, which are noticed now.
- Tried the app's own search code against the real servers, with station names only: "mughalsarai" finds "Pt. Deen Dayal Upadhyaya Junction", "kanpur railway station" finds "Kanpur Central". 0.3 to 1.5 seconds per search. A made-up Google key gets an error at once, and a server that does not answer is given up after 5 seconds. Both lead to the switch.
- Drew the screens on the Mac at the Redmi's size, also with large text, and looked at them. That led to a wider distance field and white cards.
- Found and fixed on the way:
  - The credits of OpenStreetMap would have been hidden behind the bottom panel. They have to stay visible.
  - Kotlin's compiler failed when it compiled only what changed. Turned that off in `gradle.properties`.
  - Search results would have changed place about a second after they appeared.
- The Mac was restarted in between. Only temporary files outside this folder were lost.
- The user connected the phone again. **Nothing was done on the phone in this step.**
- Not tested yet, because it needs the phone: both maps on a real screen, the keyboard, Xiaomi's settings pages, the start time. That is step 5. The Google map also needs the user's key.
- The Gradle process was stopped.

Step 4 is done. Next is step 5, waiting for the user's yes.

## Step 5: on the Redmi

- The user said yes to the first part: install, look at the screens and the map, measure the start time. The loud test alarm, the simulated trip and restarting the phone need their own yes.
- USB does not work since the Mac was restarted: one USB-C port connects and disconnects about twice a second, probably the cable or an adapter. Now connected over Wi-Fi instead: "Wireless debugging" on the phone, then `adb connect <IP address and port from that page>`. The Mac was already paired.
- First `adb install`: `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`. "Install via USB" is on. Xiaomi asks on the phone for every install, and that question was not answered with yes. Nothing was installed.
- The phone also showed Google's page for allowing apps from unverified developers. It is not needed: Google's FAQ says that installs with ADB need no verification. Leave that protection on.
- Second `adb install` (12:32), same error, nothing installed. The phone's log shows why: Xiaomi's question (`AdbInstallActivity`) opened at 12:32:29, but the notification panel was pulled down over it, and it closed at 12:32:42. So the question stays for about 12 seconds only. For the next try: phone unlocked, notification panel closed, home screen visible, then tap "Install" within those seconds.
- Third `adb install` (12:34:25): the question was visible, but "Remember my choice" was ticked by mistake and then it was cancelled. Fourth (12:34:56): refused at once without asking, because Xiaomi remembers that answer. Nothing was installed.
- To undo it, on the phone: Settings > Apps > Permissions > Install via USB, and allow Station Alarm there ([Xiaomi's help page](https://www.mi.com/my/support/faq/details/KA-503738/) names this place). The user does this. Do not clear the data of Xiaomi's Security app: rule 5.
- That page is titled "Denied installation of the following apps via USB", and Station Alarm's switch was on. Fifth `adb install` (12:37:17) with the switch on: refused at once again. So on means denied: the switch has to be **off**. The other app in that list ("Connector") is not ours and stays as it is.
- The user switched Station Alarm off in that list. Sixth `adb install` (12:37:43): **Success. Station Alarm is on the Redmi.** Opened with `adb shell am start -W -n app.stationalarm/.ui.MainActivity`: it opens and asks for the location. Very first start 1.5 s, together with the permission question. To be measured again without the question.

### The pin can be dragged (asked for by the user on 2026-12-29, after the first install)

- Goal: grab the destination pin on the map and put it somewhere else. The user said yes to the plan and to building it.
- New: hold the pin for 0.2 seconds, it rises above the finger, drag it, let go. The circle follows. "Choose on map" at the top of the search puts the pin in the middle of the visible map. The long press on the map still works.
- One place handles the touches for both maps: `ui/MapFrame.kt`. The maps only translate between places and pixels (`toScreen`, `toMap` in `map/`).
- Decisions: a quick swipe over the pin still moves the map, so that the destination does not change by accident. The map does not zoom after a drop, so that the user can go on adjusting. The pin cannot be dropped behind the cards. During a trip it cannot be moved. A moved destination is called "Your pin" with its coordinates, because it is no longer the station that was searched.
- Tests: 6 new ones, all 105 pass. Lint: 0 errors, the same 8 warnings. Broke 9 rules one at a time in a copy: the tests noticed 6, and after adding checks also the other three.
- Built: `app-arm64-v8a-release.apk`, 13.2 MB, same signing key. **Not installed on the phone yet.** Dragging was only tested with a made-up map. How smoothly it follows the finger on the real map has to be seen on the phone.

### First look on the Redmi (2026-12-29, 12:48)

- The phone had dropped off: "Wireless debugging" gets a new port now and then. `adb mdns services` shows the new one, then `adb connect <address>`.
- `adb install -r` of the version with the draggable pin: Success, over the first version, permissions and settings kept. Location (exact, all the time) and notifications are allowed.
- Pictures with `adb exec-out screencap -p`, stored on the Mac only. START was not pressed, no sound was played.
- Good: map, blue dot, cards, keyboard, credits. "Choose on map" puts the pin in the middle. Dragged with `adb shell input draganddrop`: the pin and the circle followed, and it landed exactly where it was dropped. Search "kanpur": "Kanpur Central" first, 400.4 km. No crash.
- Start time: 0.80 s the first time after the install, then 0.37, 0.36 and 0.43 s cold (after `am force-stop`), 0.14 s when it was still open. Target: under 1 s.
- **Fault found:** after choosing Kanpur Central the map should show the user and the pin. The pin was hidden behind the round location button. Cause: in MapLibre 13 `setPadding` no longer has an effect on where the camera looks, so it uses the middle of the whole screen and not of the part that can be seen. The blue dot is too low for the same reason. Only the free map has this. Also, the round buttons were not taken into account on either map.
- **Fixed in the code (the user said yes), 12:55.** Looking into the library showed the exact cause, which is a little different: MapLibre keeps the padding only until the next move, and the move that shows an area drops it. Also, a map that starts at the known location was never moved into the part that can be seen. Now `OsmMapEngine.kt` gives the covered area with every move, the right side stays free for the round buttons on both maps (`map_margin_at_buttons`), and `MapPane.kt` moves a new map once at the start.
- `./gradlew testDebugUnitTest lintDebug assembleRelease`: all 105 tests pass, lint 0 errors, APK 13.2 MB. The tests cannot see what the real map shows, so this has to be checked on the phone. **Not installed yet.**
- 12:56: installed that version, Success. The location button is right now: the blue dot is in the middle of the visible part. Kanpur Central was still behind the round button. Measured on the picture: the zoom had the margins in it, the middle did not. The library returns the plain middle of the area, and the margins have to be given with the move. Fixed in `OsmMapEngine.kt`, all tests pass, APK built. **This last version is not installed yet.**

### Does it work without internet? (asked by the user on 2026-12-29)

- In the code: only `map/`, `search/` and `ui/` use the internet. `trip/` and `alarm/` have none, so tracking and alarm need only the satellites (GPS).
- On the Redmi (`adb shell dumpsys location`): its GPS found a place within 3.4 m, on average 5.6 s after being asked (13 times, with internet, which helps to find satellites faster).
- Without internet these do not work: the search and map parts that were not loaded before. The last 5 destinations do work, their coordinates are saved.
- Not tested yet: a real run without internet. ADB runs over Wi-Fi here, so the user has to do it with airplane mode on and location on.
- "Where is my Train" uses cell towers and a timetable stored on the phone. That needs a list of tower places, and a tower is less exact than GPS. Proposed to the user instead: a list of India's stations inside the app, so that the search works without internet.

### Map fixed (2026-12-29, 13:00)

- Installed the last version: Success. Kanpur Central chosen again: the user and the pin are both in the visible part, clear of the panel and the round buttons, exactly at the planned margins. Cold start 0.35 s, no crash. Google Maps has the same margins in the code but needs the key to be checked.
- GPS after 15 times: 11.9 s on average to the first place. The last two took about 107 s together, inside a building.
- Kanpur was only an example: far away, and to the south-east, where the round buttons are.
- Next in step 5, each with its own yes: the loud test alarm, then the simulated trip. Open question to the user: the list of stations inside the app, for searching without internet.

### Test alarm on the Redmi (2026-12-29, 13:06)

- The user put the phone on silent, pressed "Test alarm" and locked the phone. The user reports that it rang after 10 seconds, on silent.
- The phone's own log agrees: locked at 13:06:54, `Ringing: TEST` at 13:07:02.5, alarm volume 15 of 15, vibration for 2.8 s, the alarm screen over the lock screen 0.8 s after the sound, stopped by the user at 13:07:05.5.
- Android blocked the service from opening the alarm screen itself (`Background activity launch blocked`). The full-screen notification opened it, as planned. So both ways are needed.
- The Wi-Fi connection of ADB drops when the phone is locked. Tests with a locked phone have to be read afterwards: `adb logcat -d -v time -t '<month-day time>'`.
- Not shown by this test: a phone that has been locked for a long time, and a real arrival.

### Simulated trip, only in the test build (2026-12-29, 13:12)

- The user said yes to writing it and building the test APK. Goal: see the alarm ring on arrival with the phone locked, on silent and in airplane mode.
- `app/src/debug/`: a second icon, "Nakli safar (test)". A made-up train comes to "Nakli station" at 100 km/h. Short trip: reaches the circle (1 km) after 2.5 minutes. Long trip: after 25 minutes, for the tests with a closed app and a restart. Everything except the source of the locations is real. The page shows afterwards how late the alarm rang.
- Locations come as late as the app allows (a full interval each time), so this is the slow case.
- In the normal app only one thing changed: `TripService.createFeed` says where the locations come from. The normal APK has nothing of the simulation in it (checked: no `FakeTrip` in its manifest).
- Two tests of the simulation itself, 107 in all, all pass. Lint: 0 errors.
- They failed at first, because of the tests and not the simulation: the made-up clock did not reach it, the service of one test was still running in the next, and Robolectric does not start a content provider by itself.
- Built: `app/build/outputs/apk/debug/app-arm64-v8a-debug.apk`, 21.6 MB, same package and key as the normal one, so it goes over it and back without deleting anything. Installed on the Redmi at 13:20, Success, settings and permissions kept. **After the tests the normal APK has to go back on.**
- The simulation does not test the GPS itself. The short real trip does.
- The user could not find the second icon on the home screen of the Redmi. Opened its page with `adb shell am start -n app.stationalarm/.FakeTripActivity`.
- **Short simulated trip, about 13:27: the user reports that the alarm rang, also in airplane mode.** So tracking and alarm work without internet and without a SIM. Read from the phone at 13:33: airplane mode on at 13:25:51, trip started 13:26:04, circle reached 13:28:34, **rang in the same second**, 995 m before the station, vibration, stopped by the user at 13:28:37. Locations came every 20 s at first and every 3 s near the station, as planned. The result is kept in `/data/user_de/0/app.stationalarm/shared_prefs/faketrip.xml` (`adb shell run-as app.stationalarm cat ...`).
- After airplane mode "Wireless debugging" stays off and has to be switched on again by hand.
- **Long simulated trip**, started 13:34:33, reaches the circle at 13:59:32. Battery 19%, not charging.
  - Process closed with `kill -9` while the app was open (13:34:57): running again after 1 second.
  - The user swiped the app away from the recent apps (13:35:59). HyperOS closed the process ("OneKeyClean") and Android put off its own restart by 169 seconds. The app's own watchdog brought it back at 13:36:03, 4 seconds later, as a location service in the foreground, and the trip went on. So a location service may be started again from an exact alarm on this phone.
  - **Rang at 13:59:34, 2 seconds after reaching the circle**, 955 m before the station (the user: "baj gaya"). Stopped at 13:59:48. So closing the app in between changed nothing.
- The user wants STOP to work with one tap instead of holding it. Not changed yet.

### STOP with one tap (2026-12-29, 13:38)

- The user said yes: one tap on "Stop" ends the alarm. "End trip" asks "End this trip?" with Yes and No, because a touch by accident would mean that the alarm never rings. If the trip ends meanwhile, the question goes away.
- `HoldButton.kt` and its drawing are gone, both are normal buttons now. Told the user what this gives up: holding was there against touches in the sleep or in a pocket.
- One new test, two changed. All 108 pass, lint 0 errors. Looked at the alarm screen, the trip screen and the question as pictures on the Mac.
- Built, normal and test version. **Not installed yet**, because the long simulated trip was still running on the phone.

### What the long trip did not show (2026-12-29, 14:01)

- `dumpsys power`: the screen was last switched off at 13:32, before the long trip began. So the phone was awake the whole time, and it was charging from about 13:40. Android saves the most battery only when a phone lies locked and without a charger for a long time. **That is still to be tested:** the long trip again, locked, not charging, in airplane mode.

### Version with one-tap STOP installed (2026-12-29, 14:03)

- The user said yes. Test version `app-arm64-v8a-debug.apk` installed over the old one: Success at 14:03:39, first install time and permissions kept, nothing deleted. One-tap STOP itself has not been tried on the phone yet: it is checked at the end of the next simulated trip.
- Next, needs its own yes: the long simulated trip again, phone locked, charger out, airplane mode on. The normal version still has to go back on after the tests.

### Long simulated trip, locked and on battery: passed (2026-12-29, 14:37 to 15:02)

- Phone in airplane mode, charger out since 14:16, battery 42% at the start and 41% at the end. The simulated trip does not use the GPS, so this says nothing about the battery use of a real trip.
- **Started 14:37:13, reached the circle 15:02:13, rang 15:02:13: 0 s later,** 991 m before the station. The alarm screen came up over the lock screen in the same second.
- The phone was really asleep this time: screen off from 14:38:13 by the power button, only woken for 10 s at 14:48 and 2 s at 14:54. Android's light battery saving (`device_idle=light`) was on from 14:40 to 14:50 and from 14:52 to 15:00. The checks still came every 60 s and then more often, none was missed. The deep level (`device_idle=full`) did not come during the trip.
- One-tap STOP: the user pressed once and it stopped at 15:02:16.
- The phone's screen timeout is set to "never" (2147483647). Not by the app and not by us. The screen has to be switched off with the power button.
- Next, needs its own yes: the short simulated trip with a phone restart in the middle, not unlocked until it rings.

### Phone restarted during a trip: passed (2026-12-29, 15:10 to 15:13)

- Short simulated trip, then a restart by hand (`sys.boot.reason` = `reboot,userrequested`). The user did not unlock the phone until the alarm had rung.
- Trip started 15:10:44. The phone began to start at 15:11:10, sent `LOCKED_BOOT_COMPLETED` at 15:11:41, and the app was following the trip again at **15:11:44**. HyperOS let the app start from that broadcast (Autostart is on: appops 10008 = allow).
- Circle reached 15:13:14, **rang 15:13:15, 1 s later,** 966 m before the station, on the lock screen. One tap on STOP ended it at 15:13:19. The first unlock was at 15:13:30, so all of this happened before it.
- The phone's own ringtone played before the first unlock: Android has a copy of it (`ringtone_cache`) for this case. The user's ringtone is a file of their own, and that file cannot be read before the unlock.
- "Wireless debugging" is off after a restart, the user has to switch it on again.
- `openfake.sh` in the scratchpad now uses `--activity-clear-top`, because the map screen came up instead of the test page when the app was already open.
- Next: location switched off during a short simulated trip. It should warn at once, go on with the trip after STOP, and still ring at the circle.

### Location switched off during a trip: passed (2026-12-29, 15:15 to 15:18)

- Short simulated trip, phone in use. Location switched off at 15:15:33.98, **the warning rang at 15:15:34.03**. The user stopped it and switched location on again at 15:15:41.8.
- The trip went on: circle reached 15:17:59, **rang in the same second,** 995 m before the station. Stopped at 15:18:01. Location is on again, no trip is running.
- **User's wish:** during a simulated trip the map should show the made-up train moving and the circle, so that one can see it touch the circle. Why it does not now: only the service gets the simulated locations. The map screen makes its own `LocationFeed` (`MainActivity.kt`, `onCreate`), so the blue dot stays at the real place about 400 km away, and the map zooms out so far that the 1 km circle cannot be seen. Idea: the map screen uses `TripService.createFeed` too, and goes back to the real locations when the simulated trip ends. **Not started, asked the user.**

### The blue dot moves on the map during a simulated trip (2026-12-29, 15:21)

- The user said yes, and wants their own blue location dot and no separate train icon. Best anyway, because a real trip looks the same.
- `MainActivity.kt`: the map screen gets its locations from `TripService.createFeed` too. The normal version still puts the real `LocationFeed` there, so nothing changes in it.
- `FakeTrip.kt` (test version only): new `FakeMapFeed`. While a simulated trip runs, the dot moves every second and the map shows the dot and the whole circle. After the trip it goes back to the real current location. The page behind the second icon says so (the user's wording: "real current location").
- One new test: the real place before the trip, 278 m in 10 s, the circle in view, rings when the dot touches the circle, the real place after the trip. All 109 pass, lint 0 errors and 8 warnings as before. Both versions built, no `FakeTrip` in the normal one.
- 15:21:56: test version installed on the Redmi, Success, permissions kept, nothing deleted. **Not looked at on the phone yet.**

### Moving dot on the phone: passed (2026-12-29, 15:24 to 15:27)

- Short simulated trip with the map open. The user: "dot sahi chala, circle chhoote hi alarm baj gaya". Result kept by the app: started 15:24:20, reached the circle 15:26:50, **rang 15:26:50, 0 s later,** 997 m before the station. Stopped at 15:26:51, no crash.
- No pictures of the trip itself: the script that should take them started a moment after the trip and waited for the next one. One picture from after the trip: the map stays at the made-up station and the plan is empty again, as expected. Whether the dot is back at the real current location was not confirmed yet, asked the user.
- Next, needs its own yes: open every settings page from the app's setup screen and see whether the right page of HyperOS comes up. Only look, change nothing.

### Settings pages opened from the setup screen: passed (2026-12-29, 15:28)

- Opened from the Mac with the app's own "Open" buttons, only looked, changed nothing. All rows are green.
  - Autostart: the right list, Station Alarm is on.
  - Battery saver: HyperOS shows "App info" of Station Alarm instead of the battery page itself. The setting is one step further, so it is usable. The app's text could say so.
  - Lock screen and pop-ups: the right page, the permissions are behind "Other permissions" as the app's text says. Both are allowed (appops 10020 and 10021).
- The other pages have a button only while something is wrong, so they were opened directly with the same requests: notifications, full-screen alarm, Do Not Disturb, Battery Saver. All four opened the right page.
- **Found:** "Pause app activity if unused" is on for Station Alarm. If the app is not used for months, the phone takes its permissions away, also the location. The app does not check this yet. Idea: a row on the setup screen (`PackageManager.isAutoRevokeWhitelisted`, Android 11 and newer).

### New wish: saved journeys (2026-12-29, 15:30). Not started, design proposed to the user

- The user wants to save journeys like "Home → Office" and "Office → Home", with good UI and UX.
- Proposal: buttons for the saved journeys at the top of the lower panel. A tap fills in the destination and the distance, START starts. The journey that begins near the current location comes first. "Save journey" asks for the two names, and saves the way back too (ticked). Long press: edit or delete. Works without internet.
- To keep in mind: Google allows coordinates from its search to be kept for 30 days only, so places of saved journeys have to come from OpenStreetMap or from a pin.

### Saved journeys built and installed (2026-12-29, 15:41)

- The user said yes to the design, added "it should be editable", and then "jb ho jaye toh go ahead" for the install.
- **Main screen:** a row of buttons on top of the lower panel (`JourneyBar.kt`). A tap fills in destination and distance, "Start alarm" starts. The journey that begins nearest is first. The order only changes when the app is opened or the first location comes, so nothing moves under the finger.
- **Editable:** the chosen journey has a pencil (press long works too). It opens the same form as "Save a journey" (`JourneyForm.kt`): both places, both names, distance, unit, Delete with Undo.
- **Way back:** ticked for a new journey. When a journey is changed, the saved way back can be changed with it and keeps its own distance.
- **Places of the form:** real current location (only if it is known to 200 m), search, or a pin on the map with "Use this place". Always from OpenStreetMap, because Google allows its places to be kept for 30 days only. The form also shows what the map calls the place behind "Office".
- The form refuses: missing place or name, same names, a journey that exists already, a circle that covers the start.
- Storage: `Journeys.kt`, own file `journeys` in the app's settings. Works without internet.
- **Setup screen:** new row "Pause app activity if unused" (`UNUSED_APP`). It counts as "to check", but does not show up in the warning before a trip, because it only matters after months.
- 7 new tests, 116 in all, all pass. Lint 0 errors, 9 warnings (one more of the harmless "overdraw" kind). Broke 11 rules on purpose in a copy: 10 were noticed at once, one test was made stricter, then that one was noticed too.
- The tests found a real mistake before the install: two ids of the form were used twice on the main screen, which would have crashed the app when it came back after being closed by the phone.
- Test version installed on the Redmi at 15:41:28, Success, permissions kept, nothing deleted. **Not tried on the phone yet.** The normal version is built too (13.3 MB), not installed.

### One tap puts the pin there (2026-12-29, 15:47)

- Wish of the user: after "Choose on map", one tap on the map makes that place the destination, one finger moves the map as usual, and holding and dragging the pin stays.
- `MapEvents.onTap`, from both maps' own click listeners, which leave out moving and double taps. `MainActivity.onTap` puts the pin there, but only after "Choose on map" (`isChoosingOnMap`) or while a place for a journey is picked. It ends when a destination is chosen in another way or the trip starts, so a touch by accident changes nothing. While the keyboard is open, a tap only closes it.
- The text says now: "Tap the map to put the pin there. Or hold the pin and drag it."
- One new test, 117 in all, all pass, lint 0 errors. Broke 4 rules in a copy, all noticed. The tests use a made-up map: whether the tap works on the real one has to be seen on the phone.
- 15:47:20: test version installed on the Redmi, Success, nothing deleted. **The user tries the tap and the saved journeys.**

### Tap and journeys tried on the phone (2026-12-29, after 15:47)

- The user: "1 click chal gaya, journey bhi save ho gayi". Changing a journey with the pencil was not mentioned.
- Next, needs its own yes: the normal version (`app-arm64-v8a-release.apk`, built 15:46) over the test version. It is made smaller by R8, so the new parts (tap, journeys) have to be looked at once in it too. Saved journeys, settings and permissions stay, the icon "Nakli safar (test)" goes away. After that, step 6: a short real trip near home with a 500 m circle and the real GPS.
- Only tested on the Mac so far: the app's own tone when the ringtone cannot be opened (`AlarmPlayerTest`). Google key tests wait for the key.

### Normal version back on the phone (2026-12-29, 15:50)

- The user said yes. `app-arm64-v8a-release.apk` (13.3 MB, no code newer than it) installed over the test version: Success at 15:50:42. Journeys, settings and permissions kept, nothing deleted. The icon "Nakli safar (test)" is gone.
- Looked at it from the Mac, saved nothing: both journeys are there with the nearest one first, a tap fills in destination and distance and shows the circle, the pencil opens the form with the right places and "Change the way back too", and after "Choose on map" one tap put the pin and the circle exactly there. No crash. Cold start after the install 0.77 s.
- One phone setting is left to check: "Pause app activity if unused" (the user has to switch it off).
- **Step 5 is done, except** what needs the Google key, and the app's own tone when the ringtone cannot be opened (tested on the Mac only).
- **Step 6 begins:** first real trip with the real GPS, with a normal alarm as a backup. The user can use the way home for it. The normal version keeps no result, so the user notes the distance on the alarm screen and the place where it rang.

### On GitHub (2026-12-29)

- The user asked to push the project to their GitHub, repository `station-alarm`, branch `main`. The repository is **public**.
- Checked before: 87 files, 676 KB. `station-alarm.jks` (signing key), `local.properties` (password, Google key) and the APKs are left out by `.gitignore`, and the password is in none of the files. No location, mail address or name of the user in them.
- **Without `station-alarm.jks` and `local.properties` no update can be installed over the app on the phone.** They are only on the Mac, so they still need a backup, but never on GitHub.
- Commit with GitHub's no-reply address, set for this repository only, so that the mail address does not become public.

# 2026-12-30

## Step 6: first real trip, read from the phone

- The phone was connected at the user's home over Wi-Fi, and only read: `dumpsys usagestats` (screens and service), `dumpsys activity exit-info`, crash log. The normal version writes no result, and its own log lines were gone by then. So the distance at the alarm is not known, the user was asked.
- **Trip 1:** followed for 29 min 42 s with the real GPS, then the alarm screen came up. It was stopped after 7 s and the trip ended, so it was the arrival and not a warning (after a warning the trip goes on).
- **Trip 2:** 3.5 minutes, the alarm screen came up as well and the trip ended.
- **Trip 3:** followed for 26 minutes and ended without an alarm, 38 s after the app had been opened. That looks like "End trip" by hand. **To be confirmed by the user,** because otherwise it would be a missed alarm. 30 s after the start the app had been swiped away, and was back 6 s later.
- **Crash found (1x, no trip was running):** `lateinit property request has not been initialized` in `SearchPanel.kt`, new since the saved journeys. The phone had closed the app in the background because of low memory. On the way back Android puts the old text into the search field, and the search panel then uses `request`, which is only set when the search is opened. The app opened again by itself a second later.
- Why the tests missed it: the test that restores the screen waits 100 ms, the search starts 400 ms after a change of the text, and an empty text was not tried.
- Fix, needs a yes: the panel ignores the text while it is closed, and tests for both cases.

### What the user said about the trips

- Trips 1 and 2 rang as they should. The distance was not looked at. Trip 3 was ended by hand with "End trip". **So no alarm was missed.**

## Crash fixed, and no alarm without a location (2026-12-30)

- The user said yes to the fix and the install, and asked for a change: no alarm when the location is off or missing, because that is normal inside a metro station. First "just a notification", then "no notification either, just look whether the location button is on". Built like this:
  - button on, no location: nothing at all, the app keeps trying,
  - button off: one normal notification, no alarm (new channel "Location is turned off"),
  - "Tracking has stopped" (the phone closed the app and it cannot start again) still rings, because then nothing else could ring.
- **Known price, told to the user:** if the phone reaches the destination without a single location (underground station), it does not ring. A bigger distance helps, so that the circle begins before the tunnel.
- Code: `TripLogic.kt` lost the rules about lost locations and top speed, `AlarmReason` lost `LOCATION_LOST` and `LOCATION_OFF`, `TripService.lookAtLocationButton()` and `Notifications.locationOff()` are new. During a trip the panel says "Location is off. Turn it on." while the button is off.
- Crash: `SearchPanel.update()` does nothing while the search is closed. The other forms were checked for the same mistake, they do not have it.
- Tests: 113 in all, all pass (some old ones about the warning alarm are gone, new ones for the quiet behaviour, the notification and the restored screen). Lint 0 errors, the same 9 warnings. In the first run one new test failed because of its own numbers (a jump of 13 km in 95 seconds, which the app rightly doubts), corrected.
- Put 5 mistakes into a copy on purpose, also the old crash: the tests noticed all of them, the crash with the same error as on the phone.
- 05:29:52: normal version (`app-arm64-v8a-release.apk`, 13.3 MB) installed over the old one, Success, permissions kept, nothing deleted. **Not opened or tried on the phone yet.** To try: location button off during a trip gives a notification without an alarm.
- Pushed to GitHub after the user's yes, together with this log. Checked before: no password, address, coordinates or name in the changes, signing key and `local.properties` still left out.
- **Tried on the phone by the user:** location button switched off, only the notification came, no alarm. Passed. The crash fix itself was only tested on the Mac, it needs the phone to close the app for low memory.

## Missed alarm found: the app stood still after "Clear all" (2026-12-30)

- The user: the first trip of the day rang, the second one did not. The phone was connected over Wi-Fi and only read (`dumpsys usagestats`, `dumpsys location`, event log). Nothing changed in the code yet.
- **Trip 1:** 19 minutes, rang, stopped 1 s later. Fine.
- **Trip 2: a real missed alarm, a mistake in the app.** 3 minutes after the start the recent apps were cleared ("OneKeyClean"). The phone closed the app and started its service again 5 s later, but from then until the user opened the app 22 minutes later it did not ask for a single location. The notification stayed as well, so it looked as if all was fine.
- **Trip 3 of the day before was the same.** After the app was swiped away, the service was back 6 s later, but it did not ask for a location any more. So the note above ("no alarm was missed", "back 6 s later") was wrong: the user ended that trip by hand, but it would not have rung.
- **Cause:** when an app is swiped away, Android calls `onTaskRemoved` of the service. If the phone closes the app before that call is finished, Android repeats exactly this call after the restart, and leaves out `onStartCommand` (`ActiveServices.java`: the start is only made up when `pendingStarts` is empty). The app only began to track in `onStartCommand`. So the service was alive, but `logic` was null.
- **Why the safety net did not help:** the 10-minute check and the main screen only look whether the service is alive (`TripService.running`), not whether it follows the trip.
- **Why the test on 2026-12-29 passed:** it depends on a race of less than a second. That time the call was finished before the phone closed the app.
- **Planned fix, needs a yes:** `check()` runs every 5 s and in the 10-minute check. If a trip is saved but this service has not begun to track (`foregroundType == null`), it begins there. The same in `onTaskRemoved`. Tests that start the service with `onTaskRemoved` only. Then on the phone: clear the recent apps during a trip several times and look whether it asks for locations again.

### Fix built and installed (2026-12-30, 11:35)

- The user said yes. `TripService.trackIfForgotten()`: if a trip is saved but this service has not begun to track, it begins now. Called in `onTaskRemoved` and in `check()`, so every 5 s and in the 10-minute check. The first `check()` comes 5 s after the start of the service instead of at once, so that a STOP or a new START is handled first.
- 5 new tests, 118 in all, all pass, lint 0 errors, the same 9 warnings. The helper that "kills" the app in the tests now also takes away its location requests, otherwise the closed app could have rung in place of the new one.
- Put the old mistake back in a copy: 4 of the new tests fail, so they notice it.
- 11:35:38: normal version installed over the old one, Success, permissions kept, nothing deleted.
- **Not proved on the phone yet:** clear the recent apps several times during a trip and look in `dumpsys location` whether the app asks for locations again, and after how many seconds. The phone itself decides when it starts the service again (it had planned 90 s and 169 s before). If that takes long, the time of the safety check has to be made shorter.

### "Clear all" six times during a trip on the phone (2026-12-30, afternoon)

- The user started a trip and cleared the recent apps again and again, about a minute apart. The phone was only read (`dumpsys location`, event log). The phone closed the app each time ("OneKeyClean").
- **The app came back and asked for locations again 6 out of 6 times**, after 8, 3, 3, 52, 11 and 3 seconds. After each of them locations arrived.
- **Not proved by this:** the exact case of the missed alarm. It needs the app in the recent apps when they are cleared, because only then Android calls `onTaskRemoved`. That was so only the first time. The app was not opened in between, as the instruction said, so the instruction was not good enough. For the first two times the app's own log lines were gone already.
- **The 52 seconds were the phone's own waiting time.** It had planned up to 229 s, and only shortened it because memory became free. When the app is not in the recent apps, its 5-second check is not set, and the next one is the 10-minute check. A fast train goes 1 to 5 km in that time.
- **Proposed, needs a yes:** while the app runs, it keeps an exact alarm one minute ahead and moves it on every 30 s. If the phone closes the app, this alarm fires after one minute at most and starts tracking again, whatever the phone has planned. Then the test again, with the app opened before each "Clear all".

### Watchdog one minute ahead (2026-12-30, 15:11)

- The user said yes. While the app follows a trip, the exact alarm of the watchdog is always 30 to 60 seconds ahead: `TripService.check()` moves it on every 30 s (`Watchdog.AHEAD_MS`, `MOVE_WATCHDOG_MS`). It only goes off when the service is gone, and then starts tracking again. Before, it came every 10 minutes.
- Where tracking cannot start at all (no permission, start refused), the next try stays 10 minutes later (`LATER_MS`). Otherwise the warning would ring again every minute, also after STOP.
- One new test and more checks in the old ones: 119 tests, all pass, lint 0 errors, the same 9 warnings. Put 4 mistakes into copies: 3 were noticed at once, one test was made stricter, then that one was noticed too.
- 15:11:55: normal version installed over the old one, Success, permissions kept, nothing deleted. The first try was refused by the install script, because the test trip was still running. An install during a trip would end it without a word, so end the trip first.
- **To prove on the phone:** the same test, but open the app before each "Clear all". Tracking has to be back within about a minute each time.

### The exact case of the missed alarm, proved on the phone (2026-12-30, 15:16 to 15:21)

- The user asked me to do the test over adb, and to touch nothing else. Before each step the script looked whether the phone was unlocked, no call was going on, only this app or the home screen was in front, and no other app was in the recent apps. Saved journey, real location, nothing typed.
- Swiping away only the card of the app does not close it: tracking simply went on. Only "Clear all" does ("OneKeyClean"). The user had guessed that before me.
- **"Clear all" 6 times, the app opened before each one. All 6 were the exact case of the missed alarm** (the log says "Started again without a command"), and tracking was back every time, after 6, 17, 3, 44, 47 and 45 seconds. A location arrived within 10 s after that. The version of the morning would have stood still all 6 times.
- **The watchdog was needed twice:** in rounds 5 and 6 the phone had planned to wait 160 s and 640 s, because it waits longer after each time. The watchdog brought the app back after 47 s and 45 s.
- The trip was ended, the phone is on the home screen, no alarm of the watchdog is left.
- Not tested: ringing after such a restart with the real GPS. The tests on the Mac cover it.
- Pushed to GitHub after the user's yes. Checked before: no password, address, coordinates or name in the changes, signing key and `local.properties` still left out.
