# Xperia Gestures

Motorola-style gestures for Sony Xperia phones (and any Android 13+ phone), built to cost as close to nothing as possible.

- **Double shake (chop-chop) → torch on/off**, also with the screen off.

## Install

Every push to `main` is built by GitHub Actions. Download `xperia-gestures.apk` from the latest **Release**, install it and open it once.

Then:
1. Tap **Allow running in background (battery)**, and keep the app out of STAMINA mode.
2. Optional: long-press the "Gestures active" notification → turn it off. The service keeps running.

## Why it's cheap

- No timers, polling or wakelocks; everything is callbacks.
- With the screen off the accelerometer is batched in the sensor hub, so the CPU wakes about once a second for a few milliseconds.
- No UI libraries, minified with R8.
