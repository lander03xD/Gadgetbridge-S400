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

## Using it
1. Add the scale in Xiaomi Home with your Xiaomi account and weigh in once.
2. Get the 32-character BLE key with a key extractor such as
   [Xiaomi-cloud-tokens-extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor). Do not share the key.
3. Build the `mainline` + `nopebble` flavour (`./gradlew :app:assembleMainlineNopebble`, JDK 21, Android SDK).
   Its package id is `nodomain.freeyourgadget.gadgetbridge.nightly_nopebble`, so it installs next to the F-Droid app.
4. Add the scale as a device, then paste the key in the device settings.

## Licence
AGPL-3.0-or-later, like Gadgetbridge. See `LICENSE`.
