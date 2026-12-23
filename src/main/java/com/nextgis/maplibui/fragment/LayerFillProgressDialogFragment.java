/*
 * Project:  NextGIS Mobile
 * Purpose:  Mobile GIS for Android.
 * Author:   Dmitry Baryshnikov (aka Bishop), bishop.dev@gmail.com
 * Author:   NikitaFeodonit, nfeodonit@yandex.com
 * Author:   Stanislav Petriakov, becomeglory@gmail.com
 * *****************************************************************************
 * Copyright (c) 2012-2017, 2019 NextGIS, info@nextgis.com
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser Public License for more details.
 *
 * You should have received a copy of the GNU Lesser Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.nextgis.maplibui.fragment;

import static com.nextgis.maplibui.service.LayerFillService.IS_POINTS;

import android.accounts.Account;
import android.app.Activity;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.nextgis.maplib.api.IGISApplication;
import com.nextgis.maplib.map.NGWVectorLayer;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplib.util.FileUtil;
import com.nextgis.maplibui.R;
import com.nextgis.maplibui.activity.NGActivity;
import com.nextgis.maplibui.service.LayerFillService;

import java.io.File;
import java.lang.ref.WeakReference;

// http://www.androiddesignpatterns.com/2013/04/retaining-objects-across-config-changes.html
public class LayerFillProgressDialogFragment extends Fragment {
    private static WeakReference<Activity> mActivity;
    private static ProgressDialog mProgressDialog;
    private static boolean mIsShowing;

    private final BroadcastReceiver mLayerFillReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handleUpdate(intent);
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRetainInstance(true);
    }

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        mActivity = new WeakReference<>(getActivity());

        if (mActivity.get() == null)
            return;
        IntentFilter intentFilter = new IntentFilter(LayerFillService.ACTION_UPDATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            mActivity.get().registerReceiver(mLayerFillReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            mActivity.get().registerReceiver(mLayerFillReceiver, intentFilter);
        }
    }

    @Override
    public void onDetach() {
        Activity activity = getActivity();
        if (activity != null)
            activity.unregisterReceiver(mLayerFillReceiver);

        if (mProgressDialog != null) {
            mProgressDialog.dismiss();
            mProgressDialog = null;
        }
        super.onDetach();
    }

    public static void startFill(final Intent intent) {
        Activity activity = mActivity == null ? null : mActivity.get();
        if (activity != null)
            ContextCompat.startForegroundService(activity, intent);
    }

    private static void createProgressDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            mProgressDialog = new ProgressDialog(mActivity.get(), android.R.style.Theme_Material_Light_Dialog_Alert);
        else
            mProgressDialog = new ProgressDialog(mActivity.get());

        mProgressDialog.setProgressNumberFormat(null);
        mProgressDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        mProgressDialog.setCanceledOnTouchOutside(false);
        mProgressDialog.setButton(DialogInterface.BUTTON_POSITIVE,
                mActivity.get().getString(R.string.menu_visibility_off), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mIsShowing = false;
                    }
                });
        mProgressDialog.setButton(DialogInterface.BUTTON_NEGATIVE,
                mActivity.get().getString(android.R.string.cancel), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        Intent intentStop = new Intent(mActivity.get(), LayerFillService.class);
                        intentStop.setAction(LayerFillService.ACTION_STOP);
                        mActivity.get().startService(intentStop);
                    }
                });
    }

    private static void setDialogInfo(final String title, final String message) {
        mProgressDialog.setTitle(title);
        mProgressDialog.setMessage(message);
    }

    private static void handleUpdate(final Intent intent) {
        if (mActivity == null || mActivity.get() == null)
            return;

        short serviceStatus = intent.getShortExtra(LayerFillService.KEY_STATUS, (short) 0);
        String title = intent.getStringExtra(LayerFillService.KEY_TITLE);

        if (mProgressDialog == null) {
            createProgressDialog();
            setDialogInfo(title, title);

            if (mIsShowing)
                mProgressDialog.show();
        }

        switch (serviceStatus) {
            case LayerFillService.STATUS_START:
                mProgressDialog.setIndeterminate(true);
                mProgressDialog.show();
                mIsShowing = true;
                break;

            case LayerFillService.STATUS_UPDATE:
                final String message = intent.getStringExtra(LayerFillService.KEY_MESSAGE);
                if (TextUtils.isEmpty(message))
                    return;

                mProgressDialog.setIndeterminate(false);
                setDialogInfo(title, message);
                int max = intent.getIntExtra(LayerFillService.KEY_TOTAL, 0);
                if (max == 0)
                    max = 1;
                mProgressDialog.setMax(max);
                mProgressDialog.setProgress(intent.getIntExtra(LayerFillService.KEY_PROGRESS, 0));
                break;

            case LayerFillService.STATUS_STOP:
                if (intent.getIntExtra(LayerFillService.KEY_TOTAL, 0) == 0) {
                    mProgressDialog.dismiss();
                    mProgressDialog = null;
                }

                boolean canceled = intent.getBooleanExtra(LayerFillService.KEY_CANCELLED, false);
                boolean success = intent.getBooleanExtra(LayerFillService.KEY_RESULT, false);
                String toast = mActivity.get().getString(R.string.message_layer_created);
                if (!success) {
                    if (canceled)
                        toast = mActivity.get().getString(R.string.canceled);
                    else
                        toast = intent.getStringExtra(LayerFillService.KEY_MESSAGE);
                }

                if (intent.hasExtra(LayerFillService.KEY_MESSAGE))
                    showResult(intent, title, toast, success, canceled);

                boolean isNgwSync = intent.getBooleanExtra(LayerFillService.KEY_SYNC, false);
                if (success && !canceled && isNgwSync)
                    enableSync(intent.getIntExtra(LayerFillService.KEY_REMOTE_ID, -1));
                break;

            case LayerFillService.STATUS_SHOW:
                if (!mProgressDialog.isShowing()) {
                    createProgressDialog();
                    setDialogInfo(title, title);
                    mProgressDialog.show();
                    mIsShowing = true;
                }
                break;
        }
    }

    private static void showResult(Intent intent, String title, String text,
                                   boolean success, boolean canceled) {
        boolean retryAvailable = intent.getBooleanExtra(LayerFillService.KEY_RETRY, false);
        if (retryAvailable && !success && !canceled) {
            // intent of failed task
            final Intent retryIntent = intent.getParcelableExtra(LayerFillService.KEY_RETRY_INTENT);

            AlertDialog dialog = new AlertDialog.Builder(mActivity.get())
                    .setTitle(title)
                    .setMessage(text)
                    .setPositiveButton(R.string.retry, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            if (retryIntent != null)
                                startFill(retryIntent);
                        }
                    })
                    .setNegativeButton(android.R.string.cancel, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {

                            if (retryIntent == null)
                                return;
                            File dir = (File) retryIntent.getSerializableExtra(LayerFillService.KEY_LAYER_PATH);
                            if (dir != null)
                                FileUtil.deleteRecursive(dir);

                            // LayerFillService.resetGeoTiffResume();
                        }
                    })
                    .create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.show();
        } else if (!intent.getBooleanExtra(IS_POINTS, false)) {
            Toast.makeText(mActivity.get(), text, Toast.LENGTH_LONG).show();
        } else {
            AlertDialog dialog = new AlertDialog.Builder(mActivity.get())
                    .setTitle(title)
                    .setMessage(text)
                    .setPositiveButton(R.string.ok, null)
                    .create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.show();
        }
    }

    private static void enableSync(int remoteId) {
        IGISApplication app = (IGISApplication) mActivity.get().getApplication();
        NGWVectorLayer ngwLayer = (NGWVectorLayer) app.getMap().getLayerById(remoteId);
        if (ngwLayer == null)
            return;
        Account account = app.getAccount(ngwLayer.getAccountName());

        NGWSettingsFragment.setAccountAutoSyncEnabled(ngwLayer.getContext(), account, app.getAuthority(), true);
        ngwLayer.setSyncType(Constants.SYNC_ALL);
        ngwLayer.save();

        ((NGActivity) mActivity.get()).refreshLayersFrarment();
        ((NGActivity) mActivity.get()).refreshLayersFrarmentNew();
    }
}