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

import org.bouncycastle.shaded.crypto.engines.AESEngine;
import org.bouncycastle.shaded.crypto.modes.CCMBlockCipher;
import org.bouncycastle.shaded.crypto.params.AEADParameters;
import org.bouncycastle.shaded.crypto.params.KeyParameter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Decrypts the MiBeacon (service data 0xFE95) advertisements of the Xiaomi Body Composition Scale S400
 * and S400 Pro, which carry object 0x6E16. Based on the original S400 decryptor by Viktor Karpov.
 * <p>
 * One weigh-in is a series of frames; a frame is one of:
 * <ul>
 *     <li>weight and heart rate with the low-frequency (50 kHz) impedance,</li>
 *     <li>weight only (the user wears socks, so there is no impedance),</li>
 *     <li>no weight, no heart rate, and the high-frequency (250 kHz) impedance, which ends the weigh-in,</li>
 *     <li>all zero: the user stepped off.</li>
 * </ul>
 */
public class MiScaleS400Decryptor {
    private static final int EXPECTED_DATA_LENGTH = 24;
    private static final int EXPECTED_DATA_LENGTH_WITH_HEADER = 26;
    private static final int BIND_KEY_HEX_LENGTH = 32;
    private static final int MAC_TAG_BITS = 32;
    private static final byte[] ASSOCIATED_DATA = new byte[]{0x11};
    private static final int OBJECT_BODY_COMPOSITION = 0x6e16;
    private static final int MASS_NONE = 0x7ff; // the S400 Pro sets all mass bits when it has no weight

    public static class Measurement {
        public final int profileId;
        /** 0 when the frame has no weight. */
        public final float weightKg;
        /** Null when the frame has no heart rate. */
        public final Integer heartRate;
        /** 0 when the frame has no impedance. */
        public final float impedanceOhm;
        /** Unix seconds, from the scale's clock; 0 when the frame has none. */
        public final long timestampSec;

        public Measurement(final int profileId, final float weightKg, final Integer heartRate,
                           final float impedanceOhm, final long timestampSec) {
            this.profileId = profileId;
            this.weightKg = weightKg;
            this.heartRate = heartRate;
            this.impedanceOhm = impedanceOhm;
            this.timestampSec = timestampSec;
        }

        public boolean hasWeight() {
            return weightKg > 0;
        }

        public boolean hasImpedance() {
            return impedanceOhm > 0;
        }

        /** Weight with the low-frequency (50 kHz) impedance. */
        public boolean isWeightWithImpedance() {
            return hasWeight() && hasImpedance();
        }

        /** The closing frame: high-frequency (250 kHz) impedance only. */
        public boolean isHighImpedanceFrame() {
            return !hasWeight() && heartRate == null && hasImpedance();
        }

        /** The user stepped off the scale. */
        public boolean isEmpty() {
            return !hasWeight() && heartRate == null && !hasImpedance();
        }
    }

    public static Measurement decrypt(final byte[] advertisementData,
                                      final String macAddress,
                                      final String bindKey) {
        if (!isValidBindKey(bindKey) || advertisementData == null || macAddress == null) {
            return null;
        }

        final byte[] data;
        switch (advertisementData.length) {
            case EXPECTED_DATA_LENGTH:
                data = advertisementData;
                break;
            case EXPECTED_DATA_LENGTH_WITH_HEADER:
                data = new byte[EXPECTED_DATA_LENGTH];
                System.arraycopy(advertisementData, 2, data, 0, EXPECTED_DATA_LENGTH);
                break;
            default:
                return null;
        }

        try {
            final byte[] macBytes = GB.hexStringToByteArray(macAddress.replace(":", ""));
            final byte[] keyBytes = GB.hexStringToByteArray(bindKey);
            if (macBytes.length != 6 || keyBytes.length != 16) {
                return null;
            }

            final byte[] nonce = new byte[12];
            for (int i = 0; i < 6; i++) {
                nonce[i] = macBytes[5 - i];
            }
            // Xiaomi encrypted advertisements use the reversed MAC, the product id with frame counter and the extension counter as CCM nonce.
            System.arraycopy(data, 2, nonce, 6, 3);
            System.arraycopy(data, data.length - 7, nonce, 9, 3);

            final byte[] cipherText = new byte[data.length - 12 + 4];
            System.arraycopy(data, 5, cipherText, 0, data.length - 12);
            System.arraycopy(data, data.length - 4, cipherText, data.length - 12, 4); // the 4-byte MIC follows the payload

            final AESEngine aesEngine = new AESEngine();
            aesEngine.init(false, new KeyParameter(keyBytes));
            final CCMBlockCipher blockCipher = new CCMBlockCipher(aesEngine);
            blockCipher.init(false, new AEADParameters(new KeyParameter(keyBytes), MAC_TAG_BITS, nonce, ASSOCIATED_DATA));

            final byte[] decrypted = new byte[blockCipher.getOutputSize(cipherText.length)];
            final int outLength = blockCipher.processBytes(cipherText, 0, cipherText.length, decrypted, 0);
            blockCipher.doFinal(decrypted, outLength);

            return parseDecrypted(decrypted);
        } catch (final Exception ignored) {
            return null;
        }
    }

    /** object id (2, little endian), length (1), then profile id (1), mass/heart rate/impedance (4), timestamp (4). */
    static Measurement parseDecrypted(final byte[] decrypted) {
        if (decrypted.length < 3) {
            return null;
        }
        final ByteBuffer buf = ByteBuffer.wrap(decrypted).order(ByteOrder.LITTLE_ENDIAN);
        final int objectId = buf.getShort(0) & 0xffff;
        final int length = decrypted[2] & 0xff;
        if (objectId != OBJECT_BODY_COMPOSITION || length < 5 || decrypted.length < 3 + length) {
            return null;
        }

        final int profileId = decrypted[3] & 0xff;
        final int value = buf.getInt(4);
        final long timestamp = length >= 9 ? buf.getInt(8) & 0xffffffffL : 0;

        int massRaw = value & 0x7ff;
        final int heartRateRaw = (value >> 11) & 0x7f;
        final int impedanceRaw = value >>> 18;
        if (massRaw == MASS_NONE) {
            massRaw = 0;
        }

        final Integer heartRate = heartRateRaw >= 1 && heartRateRaw <= 126 ? heartRateRaw + 50 : null;
        return new Measurement(profileId, massRaw / 10.0f, heartRate, impedanceRaw / 10.0f, timestamp);
    }

    /** Strips the spaces and line breaks a pasted key often carries. */
    public static String cleanBindKey(final String bindKey) {
        return bindKey == null ? null : bindKey.replaceAll("\\s", "");
    }

    public static boolean isValidBindKey(final String bindKey) {
        if (bindKey == null || bindKey.length() != BIND_KEY_HEX_LENGTH) {
            return false;
        }
        for (int i = 0; i < bindKey.length(); i++) {
            if (Character.digit(bindKey.charAt(i), 16) < 0) {
                return false;
            }
        }
        return true;
    }
}
