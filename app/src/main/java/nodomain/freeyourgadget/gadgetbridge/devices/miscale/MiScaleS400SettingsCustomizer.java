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
package nodomain.freeyourgadget.gadgetbridge.devices.miscale;

import android.content.Context;
import android.os.Parcel;
import android.text.InputType;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.preference.EditTextPreference;
import androidx.preference.Preference;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import de.greenrobot.dao.query.QueryBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Set;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsCustomizer;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.entities.Device;
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSample;
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSampleDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.MiScaleS400DeviceSupport;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class MiScaleS400SettingsCustomizer implements DeviceSpecificSettingsCustomizer {
    private static final Logger LOG = LoggerFactory.getLogger(MiScaleS400SettingsCustomizer.class);
    private static final String PREF_DELETE_WEIGHINS = "pref_miscale_s400_delete_weighins";

    public static final Creator<MiScaleS400SettingsCustomizer> CREATOR = new Creator<>() {
        @Override
        public MiScaleS400SettingsCustomizer createFromParcel(final Parcel in) {
            return new MiScaleS400SettingsCustomizer();
        }

        @Override
        public MiScaleS400SettingsCustomizer[] newArray(final int size) {
            return new MiScaleS400SettingsCustomizer[size];
        }
    };

    @Override
    public void onPreferenceChange(final Preference preference, final DeviceSpecificSettingsHandler handler) {
    }

    @Override
    public void customizeSettings(final DeviceSpecificSettingsHandler handler, final Prefs prefs, final String rootKey) {
        final EditTextPreference pref = handler.findPreference(MiScaleS400DeviceSupport.PREF_MISCALE_S400_BIND_KEY);
        if (pref != null) {
            pref.setOnBindEditTextListener(editText -> {
                editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                editText.setSelection(editText.getText().length());
            });
        }

        final EditTextPreference profile = handler.findPreference(MiScaleS400DeviceSupport.PREF_MISCALE_S400_PROFILE);
        if (profile != null) {
            profile.setOnBindEditTextListener(editText -> {
                editText.setInputType(InputType.TYPE_CLASS_NUMBER);
                editText.setSelection(editText.getText().length());
            });
        }

        final Preference delete = handler.findPreference(PREF_DELETE_WEIGHINS);
        if (delete != null) {
            delete.setOnPreferenceClickListener(dummy -> {
                confirmDelete(handler);
                return true;
            });
        }
    }

    private void confirmDelete(final DeviceSpecificSettingsHandler handler) {
        final Context context = handler.getContext();
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.miscale_s400_delete_confirm_title)
                .setMessage(R.string.miscale_s400_delete_confirm)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    final int deleted = deleteStoredWeighIns(handler.getDevice());
                    if (deleted < 0) {
                        GB.toast(context, context.getString(R.string.miscale_s400_delete_failed), Toast.LENGTH_LONG, GB.ERROR);
                    } else {
                        GB.toast(context, context.getResources().getQuantityString(R.plurals.miscale_s400_delete_done, deleted, deleted), Toast.LENGTH_LONG, GB.INFO);
                        GB.signalActivityDataFinish(handler.getDevice());
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Deletes this scale's weigh-ins from the database; returns how many there were, or -1 on an error. */
    static int deleteStoredWeighIns(final GBDevice device) {
        try (DBHandler db = GBApplication.acquireDB()) {
            final DaoSession session = db.getDaoSession();
            final Device dbDevice = DBHelper.findDevice(device, session);
            if (dbDevice == null) {
                return 0;   // nothing was ever stored for it
            }
            final MiScaleWeightSampleDao dao = session.getMiScaleWeightSampleDao();
            final QueryBuilder<MiScaleWeightSample> qb = dao.queryBuilder()
                    .where(MiScaleWeightSampleDao.Properties.DeviceId.eq(dbDevice.getId()));
            final int count = (int) qb.count();
            qb.buildDelete().executeDeleteWithoutDetachingEntities();
            session.clear();
            return count;
        } catch (final Exception e) {
            LOG.error("Could not delete the S400 weigh-ins", e);
            return -1;
        }
    }

    @Override
    public Set<String> getPreferenceKeysWithSummary() {
        return Collections.emptySet();
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull final Parcel dest, final int flags) {
    }
}
