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

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.widget.Toast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.devices.MiScaleWeightSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSample;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.AbstractDeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

/**
 * Listens for the S400's encrypted advertisements while the device is "connected" (there is no GATT
 * connection). Each weigh-in is stored once, with the 50 kHz impedance, so the app's body
 * composition estimates work like for the Mi Body Composition Scale 2.
 */
public class MiScaleS400DeviceSupport extends AbstractDeviceSupport {
    public static final String PREF_MISCALE_S400_BIND_KEY = "pref_miscale_s400_bind_key";
    /** Empty: record every profile of the scale. */
    public static final String PREF_MISCALE_S400_PROFILE = "pref_miscale_s400_profile";

    private static final Logger LOG = LoggerFactory.getLogger(MiScaleS400DeviceSupport.class);
    private static final ParcelUuid XIAOMI_SERVICE_DATA_UUID = new ParcelUuid(UUID.fromString("0000fe95-0000-1000-8000-00805f9b34fb"));
    /** A weight without impedance is stored when no impedance frame follows within this time. */
    private static final long WEIGHT_ONLY_DELAY_MS = 10_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MiScaleS400Session session = new MiScaleS400Session(this::store);
    private final Runnable flushRunnable = session::flushPending;

    {
        session.setSkipListener(profileId ->
                GB.toast(getContext().getString(R.string.miscale_s400_profile_skipped, profileId), Toast.LENGTH_SHORT, GB.INFO));
    }

    private BluetoothLeScanner scanner;
    private boolean scanning = false;
    private byte[] lastServiceData;
    private boolean warnedMissingBindKey = false;

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(final int callbackType, final ScanResult result) {
            handleScanResult(result);
        }

        @Override
        public void onScanFailed(final int errorCode) {
            LOG.error("S400 scan failed: {}", errorCode);
            stopScan(GBDevice.State.NOT_CONNECTED);
        }
    };

    @SuppressLint("MissingPermission")
    @Override
    public boolean connect() {
        if (scanning) {
            return true;
        }

        final String bindKey = MiScaleS400Decryptor.cleanBindKey(getDevicePrefs().getString(PREF_MISCALE_S400_BIND_KEY, null));
        if (!MiScaleS400Decryptor.isValidBindKey(bindKey)) {
            if (!warnedMissingBindKey) {
                warnedMissingBindKey = true;
                GB.toast(getContext().getString(R.string.miscale_s400_bind_key_missing), Toast.LENGTH_LONG, GB.WARN);
            }
            return false;
        }

        final BluetoothManager bluetoothManager = (BluetoothManager) getContext().getSystemService(Context.BLUETOOTH_SERVICE);
        final BluetoothAdapter adapter = bluetoothManager != null ? bluetoothManager.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            return false;
        }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            LOG.warn("No BluetoothLeScanner for S400");
            return false;
        }

        final ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_BALANCED)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .build();
        try {
            scanner.startScan(Collections.singletonList(new ScanFilter.Builder().setDeviceAddress(getDevice().getAddress()).build()),
                    settings, scanCallback);
        } catch (final SecurityException e) {
            LOG.error("Missing permission to scan for the S400", e);
            return false;
        }
        scanning = true;
        // No GATT connection exists: the scale counts as connected while we listen (the pairing screen waits for this).
        getDevice().setUpdateState(GBDevice.State.INITIALIZED, getContext());
        return true;
    }

    @Override
    public void dispose() {
        stopScan(GBDevice.State.NOT_CONNECTED);
    }

    @Override
    public boolean useAutoConnect() {
        return false;
    }

    @SuppressLint("MissingPermission")
    private void stopScan(final GBDevice.State finalState) {
        handler.removeCallbacks(flushRunnable);
        if (scanner != null && scanning) {
            try {
                scanner.stopScan(scanCallback);
            } catch (final Exception e) {
                LOG.debug("Ignoring stopScan exception", e);
            }
        }
        scanning = false;
        getDevice().setUpdateState(finalState, getContext());
    }

    private void handleScanResult(final ScanResult result) {
        final ScanRecord scanRecord = result.getScanRecord();
        final byte[] data = scanRecord != null ? scanRecord.getServiceData(XIAOMI_SERVICE_DATA_UUID) : null;
        if (data == null || data.length < 24 || Arrays.equals(data, lastServiceData)) {
            return;   // not a measurement, or the scale repeating the frame we already read
        }
        lastServiceData = data.clone();

        final String bindKey = MiScaleS400Decryptor.cleanBindKey(getDevicePrefs().getString(PREF_MISCALE_S400_BIND_KEY, null));
        // The decryptor takes the service data with or without the 0x95 0xfe header.
        final MiScaleS400Decryptor.Measurement measurement = MiScaleS400Decryptor.decrypt(data, getDevice().getAddress(), bindKey);
        if (measurement == null) {
            LOG.debug("S400 frame not decrypted (wrong bind key, or not a body composition frame)");
            return;
        }
        LOG.debug("S400 frame: weight={} kg, impedance={} ohm, heartRate={}", measurement.weightKg, measurement.impedanceOhm, measurement.heartRate);

        handler.removeCallbacks(flushRunnable);
        applyFilters();
        session.onMeasurement(measurement, System.currentTimeMillis() / 1000);
        if (session.hasPending()) {
            handler.postDelayed(flushRunnable, WEIGHT_ONLY_DELAY_MS);
        }
    }

    /** The "small objects" and profile settings, read for every frame so a change applies at once. */
    private void applyFilters() {
        final boolean smallObjects = getDevicePrefs().getBoolean(DeviceSettingsPreferenceConst.PREF_MISCALE_SMALL_OBJECTS, false);
        session.setMinWeightKg(smallObjects ? 0f : MiScaleS400Session.SMALL_OBJECT_MAX_WEIGHT_KG);
        session.setOnlyProfileId(MiScaleS400Session.parseProfile(getDevicePrefs().getString(PREF_MISCALE_S400_PROFILE, "")));
    }

    private void store(final MiScaleS400Session.Result r) {
        LOG.debug("S400 weigh-in: {} kg, impedance {}, profile {}", r.weightKg, r.impedanceOhm, r.profileId);
        GB.toast(getContext().getString(R.string.miscale_s400_weighin, r.weightKg, r.profileId), Toast.LENGTH_LONG, GB.INFO);
        try (DBHandler db = GBApplication.acquireDB()) {
            final MiScaleWeightSampleProvider provider = new MiScaleWeightSampleProvider(getDevice(), db.getDaoSession());
            final MiScaleWeightSample sample = new MiScaleWeightSample();
            sample.setTimestamp(r.timestampSec * 1000);
            sample.setWeightKg(r.weightKg);
            sample.setImpedanceOhm(r.impedanceOhm);
            provider.persistSamples(sample, getContext());
            GB.signalActivityDataFinish(getDevice());
        } catch (final Exception e) {
            LOG.error("Error saving the S400 weigh-in", e);
        }
    }
}
