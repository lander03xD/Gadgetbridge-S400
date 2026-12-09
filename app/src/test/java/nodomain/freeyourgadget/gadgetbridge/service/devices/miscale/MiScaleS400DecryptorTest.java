/*  Copyright (C) 2026 Viktor Karpov
                2026 AI-written rework (Claude, Anthropic), directed by lander03xD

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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The frames were encrypted with an independent implementation (Python, cryptography's AESCCM) and a made-up
 * key and MAC. The decryptor was also checked against the real frames of the original S400 pull request.
 */
public class MiScaleS400DecryptorTest {
    private static final long NOW = 1800000100L;   // the phone clock for the frames
    private static final String MAC = "AA:BB:CC:11:22:33";
    private static final String KEY = "00112233445566778899aabbccddeeff";

    private static final String WEIGHT_WITH_IMPEDANCE = "4859d53b1074c169bb0fa3a00e9de91408010000fac4484b";   // 80.5 kg, heart rate 70, 430.0 ohm
    private static final String WEIGHT_ONLY = "4859d53b115c94137ee9c751d71313247702000054b08d1a";              // 80.5 kg, profile 2
    private static final String HIGH_IMPEDANCE = "4859d53b1281d839032dc419e319a10dfc0300003ce827c1";           // 452.1 ohm, no weight
    private static final String EMPTY = "4859d53b13474e3a42ba9493a04176487d04000043964be9";
    private static final String PRO_NO_WEIGHT = "4859d53b14c5229a00b206473e42086f0e0500003bf94f3f";           // mass bits all set

    @Test
    public void weightWithImpedanceFrame() {
        final MiScaleS400Decryptor.Measurement m = MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY);
        assertEquals(80.5f, m.weightKg, 0.01f);
        assertEquals(430.0f, m.impedanceOhm, 0.01f);
        assertEquals(Integer.valueOf(70), m.heartRate);
        assertEquals(1800000000L, m.timestampSec);
    }

    @Test
    public void weightOnlyFrame() {
        final MiScaleS400Decryptor.Measurement m = MiScaleS400Decryptor.decrypt(hex(WEIGHT_ONLY), MAC, KEY);
        assertTrue(m.hasWeight());
        assertFalse(m.hasImpedance());
        assertNull(m.heartRate);
        assertEquals(2, m.profileId);
    }

    @Test
    public void highImpedanceFrameAndEmptyFrame() {
        final MiScaleS400Decryptor.Measurement high = MiScaleS400Decryptor.decrypt(hex(HIGH_IMPEDANCE), MAC, KEY);
        assertTrue(high.isHighImpedanceFrame());
        assertEquals(452.1f, high.impedanceOhm, 0.01f);
        assertTrue(MiScaleS400Decryptor.decrypt(hex(EMPTY), MAC, KEY).isEmpty());
    }

    @Test
    public void proMarksNoWeightWithAllMassBits() {
        final MiScaleS400Decryptor.Measurement m = MiScaleS400Decryptor.decrypt(hex(PRO_NO_WEIGHT), MAC, KEY);
        assertFalse(m.hasWeight());
        assertTrue(m.isHighImpedanceFrame());
    }

    @Test
    public void wrongKeyOrMacIsRejected() {
        assertNull(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, "ffeeddccbbaa99887766554433221100"));
        assertNull(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), "AA:BB:CC:11:22:34", KEY));
    }

    @Test
    public void invalidInputIsRejected() {
        assertNull(MiScaleS400Decryptor.decrypt(null, MAC, KEY));
        assertNull(MiScaleS400Decryptor.decrypt(hex("4859d53b"), MAC, KEY));
        assertNull(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), "invalid", KEY));
        assertNull(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, "invalid"));
        assertTrue(MiScaleS400Decryptor.isValidBindKey(KEY.toUpperCase()));
        assertFalse(MiScaleS400Decryptor.isValidBindKey("58305740b64e4b425e518aa1f4e5133z"));
    }

    @Test
    public void weighInWithImpedanceIsReportedOnce() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        for (int i = 0; i < 3; i++) {   // the scale repeats its frames
            s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY), NOW);
        }
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(HIGH_IMPEDANCE), MAC, KEY), NOW);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(EMPTY), MAC, KEY), NOW);
        assertEquals(1, out.size());
        assertEquals(80.5f, out.get(0).weightKg, 0.01f);
        assertEquals(Integer.valueOf(430), out.get(0).impedanceOhm);
        assertEquals(1800000000L, out.get(0).timestampSec);
    }

    @Test
    public void weightOnlyWaitsForImpedanceThenIsReportedWithSteppingOff() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_ONLY), MAC, KEY), NOW);
        assertTrue(s.hasPending());
        assertEquals(0, out.size());
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(EMPTY), MAC, KEY), NOW);   // stepped off
        assertEquals(1, out.size());
        assertNull(out.get(0).impedanceOhm);
        assertFalse(s.hasPending());
    }

    @Test
    public void weightOnlyIsReportedAfterTheDelay() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_ONLY), MAC, KEY), NOW);
        s.flushPending();
        s.flushPending();
        assertEquals(1, out.size());
    }

    @Test
    public void impedanceFrameReplacesAPendingWeight() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_ONLY), MAC, KEY), NOW);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY), NOW);
        s.flushPending();
        assertEquals(1, out.size());
        assertEquals(Integer.valueOf(430), out.get(0).impedanceOhm);
    }

    @Test
    public void implausibleScaleClockUsesThePhoneTime() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        // The frame says 2027-01-15; the phone says it is 2026: ahead of the phone.
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY), 1780000000L);
        assertEquals(1780000000L, out.get(0).timestampSec);
    }

    @Test
    public void repeatedFramesWithAResetClockAreStillOneWeighIn() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        // The frame's clock is ahead of the phone, so every frame gets the phone's time, which moves on.
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY), 1780000000L);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(HIGH_IMPEDANCE), MAC, KEY), 1780000003L);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_WITH_IMPEDANCE), MAC, KEY), 1780000006L);
        assertEquals(1, out.size());
    }

    @Test
    public void bindKeyWhitespaceIsStripped() {
        assertEquals(KEY, MiScaleS400Decryptor.cleanBindKey(" " + KEY + "\n"));
    }

    private static byte[] hex(final String s) {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    private static MiScaleS400Decryptor.Measurement frame(final int profile, final float kg, final float ohm) {
        return new MiScaleS400Decryptor.Measurement(profile, kg, null, ohm, NOW);
    }

    @Test
    public void objectsBelowTheMinimumWeightAreIgnored() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.setMinWeightKg(MiScaleS400Session.SMALL_OBJECT_MAX_WEIGHT_KG);
        s.onMeasurement(frame(1, 2.4f, 0f), NOW);               // a bag, no impedance
        s.onMeasurement(frame(1, 6.1f, 520f), NOW + 60);        // a pet with an impedance
        assertFalse(s.hasPending());
        s.onMeasurement(frame(1, 80.5f, 430f), NOW + 120);
        assertEquals(1, out.size());
        assertEquals(80.5f, out.get(0).weightKg, 0.01f);
    }

    @Test
    public void smallObjectsAreKeptWhenAllowed() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.setMinWeightKg(0f);
        s.onMeasurement(frame(1, 6.1f, 520f), NOW);
        assertEquals(1, out.size());
    }

    @Test
    public void onlyTheChosenProfileIsReported() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.setOnlyProfileId(2);
        s.onMeasurement(frame(1, 70.2f, 480f), NOW);
        assertEquals(0, out.size());
        s.onMeasurement(frame(2, 85.7f, 478f), NOW + 200);
        assertEquals(1, out.size());
        assertEquals(2, out.get(0).profileId);
        s.setOnlyProfileId(null);                               // every profile again
        s.onMeasurement(frame(1, 70.2f, 480f), NOW + 400);
        assertEquals(2, out.size());
    }

    @Test
    public void stepOffFrameStillEndsAWeighInWhenAProfileIsChosen() {
        final List<MiScaleS400Session.Result> out = new ArrayList<>();
        final MiScaleS400Session s = new MiScaleS400Session(out::add);
        s.setOnlyProfileId(2);
        s.onMeasurement(MiScaleS400Decryptor.decrypt(hex(WEIGHT_ONLY), MAC, KEY), NOW);   // 80.5 kg, profile 2, socks
        assertTrue(s.hasPending());
        s.onMeasurement(frame(0, 0f, 0f), NOW + 5);                                       // stepped off, carrying profile 0
        assertEquals(1, out.size());
        assertEquals(80.5f, out.get(0).weightKg, 0.01f);
    }

    @Test
    public void smallObjectsOfAnotherProfileAreNotAnnouncedAsSkipped() {
        final MiScaleS400Session s = new MiScaleS400Session(r -> { });
        final List<Integer> skipped = new ArrayList<>();
        s.setSkipListener(skipped::add);
        s.setMinWeightKg(MiScaleS400Session.SMALL_OBJECT_MAX_WEIGHT_KG);
        s.setOnlyProfileId(2);
        s.onMeasurement(frame(0, 2.4f, 0f), NOW);               // a bag the scale gave a guest profile
        assertEquals(0, skipped.size());
        s.onMeasurement(frame(0, 70.2f, 480f), NOW + 30);       // a person of another profile
        assertEquals(1, skipped.size());
    }

    @Test
    public void skippedProfilesAreAnnouncedOncePerWeighIn() {
        final MiScaleS400Session s = new MiScaleS400Session(r -> { });
        final List<Integer> skipped = new ArrayList<>();
        s.setSkipListener(skipped::add);
        s.setOnlyProfileId(2);
        s.onMeasurement(frame(1, 70.2f, 0f), NOW);              // live frames of someone else, one after the other
        s.onMeasurement(frame(1, 70.4f, 0f), NOW + 1);
        s.onMeasurement(frame(1, 70.3f, 480f), NOW + 2);
        assertEquals(1, skipped.size());
        assertEquals(Integer.valueOf(1), skipped.get(0));
        s.onMeasurement(frame(1, 70.3f, 480f), NOW + 400);      // a later weigh-in
        assertEquals(2, skipped.size());
        s.onMeasurement(frame(2, 85.7f, 478f), NOW + 800);      // the chosen profile is never announced as skipped
        assertEquals(2, skipped.size());
    }

    @Test
    public void profileSettingIsParsedLeniently() {
        assertNull(MiScaleS400Session.parseProfile(null));
        assertNull(MiScaleS400Session.parseProfile("  "));
        assertNull(MiScaleS400Session.parseProfile("abc"));
        assertEquals(Integer.valueOf(3), MiScaleS400Session.parseProfile(" 3 "));
    }
}
