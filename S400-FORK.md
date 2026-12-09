# Gadgetbridge with Xiaomi Body Composition Scale S400 support (unofficial fork, written by an AI)

**The code in this fork was written by Claude, an AI from Anthropic. It was not written by a human.**

An unofficial fork of [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) (master of 2026-12-04) that adds the
Xiaomi Body Composition Scale S400 (and probably the S400 Pro). The work is on the branch `s400-support`: upstream master of 2026-12-04 plus a few commits, all authored by Claude.

**This is not submitted upstream.** The Gadgetbridge project is already working on the S400 in
[#6911](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6911), which builds on
[#6036](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6036) and [#6698](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6698).
If you want S400 support in your regular Gadgetbridge, follow those. This fork exists so that people can try or compare a working build.

## How it was made (AI disclosure)
- The code was **written by Claude (Anthropic)**. It started from the decoder and device setup of #6036 by Viktor Karpov (who also wrote that
  with AI) and was reworked. [lander03xD](https://github.com/lander03xD) gave the instructions, tested the result on their own scale and
  published it; they did not write the code. Viktor Karpov's copyright is kept in the files derived from #6036.
- What changed from #6036: each weigh-in is stored once with its impedance, the scale's clock is checked against the phone, a pasted
  bind key is trimmed, the scan is "balanced" instead of low latency, and the device reports itself as connected while listening
  (without that the add-device screen never finishes).
- Not clean-room reverse engineering by us: the frame format comes from #6036 and public MiBeacon documentation.
- The code was tested on one real S400 (Redmi Note 10 Pro, LineageOS, December 2026). It has not been reviewed line by line by a human
  yet, so treat it accordingly.

## What was tested
- Unit tests for the decryptor and the weigh-in session (public test frames and made-up frames).
- One real S400: key extraction, adding the device, one weigh-in (weight and impedance), database export.

Not tested: several people on one scale, the S400 Pro, a long run in the background with the screen off, a phone reboot.
The settings added later were tried on the real S400 on 2026-12-09: the settings screen, the number-only profile field, the weigh-in toast (the scale reports profile 1),
the profile filter (profile 2 ignores the weigh-in with a toast, profile 1 records it). The small-object filter is covered by unit tests only.
**The delete button has not been run**: its dialog and database code are untested on a phone.

## Using it
1. Add the scale in Xiaomi Home with your Xiaomi account and weigh in once.
2. Get the 32-character BLE key with a key extractor such as
   [Xiaomi-cloud-tokens-extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor). Do not share the key.
3. Build the `mainline` + `nopebble` flavour (`./gradlew :app:assembleMainlineNopebble`, JDK 21, Android SDK).
   Its package id is `nodomain.freeyourgadget.gadgetbridge.nightly_nopebble`, so it installs next to the F-Droid app.
4. Add the scale as a device, then paste the key in the device settings.

## Settings (device settings of the scale)
- **BLE bind key**: required, decrypts the broadcasts.
- **Small objects**: off by default, so anything under 10 kg (a bag, a pet) is not recorded (earlier builds of this fork recorded everything); same switch as the Mi Smart Scale 2.
- **Only record profile**: the scale reports a profile number (user slot) with each weigh-in, shown in the toast after it. Enter it to ignore
  everyone else on the scale; empty records all. A weigh-in of another profile shows a short "ignored" toast instead of being stored.
- **Delete stored weigh-ins**: deletes this scale's weigh-ins from Gadgetbridge (not from the scale, which only broadcasts). Exports made afterwards no longer contain them either.
- The weight unit shown in the charts follows Gadgetbridge's own weight unit setting (Settings, units).

## How it compares with the scales on gadgetbridge.org
The [Xiaomi scales page](https://gadgetbridge.org/gadgets/scales/xiaomi/) rates the Smart Scale 2 "highly supported" (live weight, stored
history, unit on the scale, small objects, clear history) and the Body Composition Scale 2 "poorly supported" (live weight only).
This fork has live weight with impedance, the small-object filter, a profile filter and deleting the app's data. It has **no** stored
history and **no** unit setting on the scale itself, because the passive broadcasts used here cannot carry them.

## What is known about connecting to the scale (research, not implemented)
The scale can also be used over a GATT connection with the Mi Home v2 login, which needs the 12-byte login token (24 hex characters, different from the
32-character bind key): [nokistin/xiaomi-s400-live](https://github.com/nokistin/xiaomi-s400-live) (reverse engineered, Apache-2.0).
- It streams live weight every ~0.3 s and a final frame (profile, weight, timestamp, both impedances) to a client that is **already logged in**
  when someone steps on the scale; connecting afterwards is too late.
- Nobody has documented a command to read stored weigh-ins, or to set the unit. Home Assistant integrations built on it state that weigh-ins
  made while nothing is connected are not replayed, which suggests the scale does not keep a history that apps can fetch.
- Holding a connection during a weigh-in can make the scale skip the body composition ("----"), as noted in upstream PR #6911.
To find out whether history or a unit command exists, the Bluetooth traffic of the Xiaomi Home app has to be recorded (Android "Bluetooth HCI snoop log"):
change the unit in the app, weigh in with the phone away, then open the app so it syncs.

## Licence
AGPL-3.0-or-later, like Gadgetbridge. See `LICENSE`.
