/*  Copyright (C) 2026 AI-written (Claude, Anthropic), directed by lander03xD

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale;

/**
 * Turns the frames of one S400 weigh-in (see {@link MiScaleS400Decryptor}) into a single result.
 * <p>
 * The scale repeats its frames, so the same weigh-in is reported only once. A weight with impedance is
 * reported at once. A weight without impedance (socks) is held until the scale sends no impedance frame
 * for a while ({@link #flushPending()}) or the user steps off, because an impedance frame may still follow.
 */
public class MiScaleS400Session {
    public interface Listener {
        void onWeighIn(Result result);
    }

    /** Told (at most once per {@link #DUPLICATE_WINDOW_SEC}) that a weigh-in of another profile was ignored. */
    public interface SkipListener {
        void onProfileSkipped(int profileId);
    }

    public static class Result {
        public final int profileId;
        public final float weightKg;
        /** Low-frequency (50 kHz) impedance in ohm; null when there was none. */
        public final Integer impedanceOhm;
        public final Integer heartRate;
        public final long timestampSec;

        Result(final int profileId, final float weightKg, final Integer impedanceOhm, final Integer heartRate, final long timestampSec) {
            this.profileId = profileId;
            this.weightKg = weightKg;
            this.impedanceOhm = impedanceOhm;
            this.heartRate = heartRate;
            this.timestampSec = timestampSec;
        }
    }

    private static final long SCALE_RELEASE_SEC = 1521072000L;   // 2018-03-15, as in the Mi Body Composition Scale 2 support
    /** A scale clock ahead of the phone by more than this is wrong (or runs on local time): use the phone's time. */
    private static final long MAX_CLOCK_AHEAD_SEC = 300;
    /** The same weight and impedance within this time is the same weigh-in, whatever clock stamped it. */
    private static final long DUPLICATE_WINDOW_SEC = 120;

    /** Objects lighter than this are not people; like the Mi Smart Scale 2, they are ignored unless "small objects" is on. */
    public static final float SMALL_OBJECT_MAX_WEIGHT_KG = 10f;

    private final Listener listener;
    private float minWeightKg = 0f;
    private Integer onlyProfileId;
    private SkipListener skipListener;
    private long lastSkipNotifySec = -1;
    private Result pending;
    private long lastTimestampSec = -1;
    private float lastWeightKg = -1;
    private Integer lastImpedance;

    public MiScaleS400Session(final Listener listener) {
        this.listener = listener;
    }

    /** Ignore weights below this (kg); 0 accepts everything. */
    public void setMinWeightKg(final float minWeightKg) {
        this.minWeightKg = minWeightKg;
    }

    /** Only report weigh-ins of this scale profile (the user slot of the Xiaomi account); null reports all of them. */
    public void setOnlyProfileId(final Integer profileId) {
        this.onlyProfileId = profileId;
    }

    /** The profile number typed in the settings; null (every profile) when empty or not a number. */
    public static Integer parseProfile(final String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(text.trim());
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    public void setSkipListener(final SkipListener skipListener) {
        this.skipListener = skipListener;
    }

    public boolean hasPending() {
        return pending != null;
    }

    /** @param nowSec the time to use when the frame carries no timestamp of its own. */
    public void onMeasurement(final MiScaleS400Decryptor.Measurement m, final long nowSec) {
        if (m == null) {
            return;
        }
        if (m.hasWeight() && m.weightKg < minWeightKg) {
            return;   // a bag, a pet or a box, not a weigh-in
        }
        // Frames without a weight (stepping off, the closing impedance frame) are not tied to a profile we could trust: let them through.
        if (onlyProfileId != null && m.hasWeight() && m.profileId != onlyProfileId) {
            notifySkipped(m.profileId, nowSec);   // someone else on the scale
            return;
        }
        // A scale whose clock was reset (new batteries) would write samples at 1970: use the phone's time then.
        final boolean plausible = m.timestampSec >= SCALE_RELEASE_SEC && m.timestampSec <= nowSec + MAX_CLOCK_AHEAD_SEC;
        final long ts = plausible ? m.timestampSec : nowSec;
        if (m.isWeightWithImpedance()) {
            pending = null;
            emit(new Result(m.profileId, m.weightKg, Math.round(m.impedanceOhm), m.heartRate, ts));
        } else if (m.hasWeight()) {
            if (!(lastImpedance != null && isSameWeighIn(ts, m.weightKg))) {   // not an impedance frame's weight again
                pending = new Result(m.profileId, m.weightKg, null, m.heartRate, ts);
            }
        } else if (m.isEmpty()) {
            flushPending();
        }
        // The closing high-frequency frame carries no weight; the scale's 50 kHz impedance is what the body composition estimates use.
    }

    /** Reports a held weight-only measurement. */
    public void flushPending() {
        if (pending != null) {
            final Result r = pending;
            pending = null;
            emit(r);
        }
    }

    private void notifySkipped(final int profileId, final long nowSec) {
        if (skipListener != null && (lastSkipNotifySec < 0 || nowSec - lastSkipNotifySec > DUPLICATE_WINDOW_SEC)) {
            lastSkipNotifySec = nowSec;
            skipListener.onProfileSkipped(profileId);
        }
    }

    private boolean isSameWeighIn(final long ts, final float weightKg) {
        return weightKg == lastWeightKg && Math.abs(ts - lastTimestampSec) <= DUPLICATE_WINDOW_SEC;
    }

    private void emit(final Result r) {
        if (isSameWeighIn(r.timestampSec, r.weightKg) && java.util.Objects.equals(r.impedanceOhm, lastImpedance)) {
            return;
        }
        lastTimestampSec = r.timestampSec;
        lastWeightKg = r.weightKg;
        lastImpedance = r.impedanceOhm;
        listener.onWeighIn(r);
    }
}
