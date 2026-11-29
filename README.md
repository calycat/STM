# STM — Sounds That Matter

*(alternate title: Shit That Matters — tap the title in the app)*

An Android app that makes noise only for the people who matter, even when the phone is on vibrate or silent.

## What it does

- **People list** — each person can be switched on for texts, calls, or both, and can have other names (apps often show the same person under different names).
- **Texts** — a real-text message from someone on the list (Signal, Google Messages, Messenger) plays a tone. Messages that are only a link, a reel, a photo or another attachment stay silent. Text with a link in it still sounds.
- **Calls** — an incoming call from someone on the list (phone, Signal, Messenger) rings out loud until it is answered, declined or ends.
- **Missed calls** — a tone repeats every few minutes until the missed-call notification is opened or dismissed.
- **Per-person tones** — text, ring and missed-call tones per person, with defaults in Settings.
- **Burst limit** — a person's text tone plays at most once every 10 seconds (adjustable), so a run of messages is one ping.
- **Own volume** — STM plays at its own level regardless of the phone's volume settings.
- **Activity tab** — shows every text and call STM saw and what it did, with a button to add the sender to the list.

Sounds play on the alarm channel, so vibrate and silent don't mute them. STM stays silent while Do Not Disturb (or another silencing mode) is on; a setting turns that off.

## How it works

`StmListener` is a `NotificationListenerService`. It reads the sender and text from message notifications, and spots incoming and missed calls from call notifications. `Rules` holds the decision logic (pure Kotlin, unit-tested). `Sounder` plays tones, `Nagger` schedules the missed-call reminder.

Permissions:

- **Notification access** — to see who is texting or calling.
- **Phone state** — to know when the phone is really ringing. The Phone app removes its incoming-call notification almost immediately when the phone is locked, so the notification alone can't say how long to ring.
- **Exact alarms** — for the reminder interval.

Nothing leaves the phone: there is no network permission.

## Build and run

Needs JDK 17 and the Android SDK (`local.properties` with `sdk.dir=...`).

```bash
scripts/run.sh
```

That builds the debug APK, installs it on the connected phone and launches it. Run the rule tests with:

```bash
./gradlew testDebugUnitTest
```

## Testing without real messages

Debug builds also react to notifications posted from adb:

```bash
adb shell "cmd notification post -S messaging --conversation 'Name' --message 'Name:hello' t1 x"
```

```bash
adb shell "cmd notification post -t 'Missed call' m1 'Name'"
```

`Name` must be on the People list. Call-handling events (no names) are kept in the app's preferences under `diag`:

```bash
adb shell run-as com.soundsthatmatter.stm cat shared_prefs/stm.xml
```
