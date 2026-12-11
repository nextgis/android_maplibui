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
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.core.content.ContextCompat;

import android.text.TextUtils;
import android.widget.Toast;

import com.nextgis.maplib.api.IGISApplication;
import com.nextgis.maplib.map.NGWVectorLayer;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplibui.R;
import com.nextgis.maplibui.activity.NGActivity;
import com.nextgis.maplibui.service.LayerFillService;

import java.io.File;
import java.lang.ref.WeakReference;

// http://www.androiddesignpatterns.com/2013/04/retaining-objects-across-config-changes.html
public class LayerFillProgressDialogFragment extends Fragment {
    private static WeakReference<Activity> mActivity;
    private static BroadcastReceiver mLayerFillReceiver;
    private static ProgressDialog mProgressDialog;
    private static boolean mIsShowing;
    // keeps the original fill intent to restart the same task on download retry
    private static Intent sFillIntent;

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
        super.onDetach();

        if (mLayerFillReceiver != null && mActivity.get()!= null)
            mActivity.get().unregisterReceiver(mLayerFillReceiver);

        mProgressDialog = null;
    }

    public static void startFill(Intent intent) {
        sFillIntent = intent;
        LayerFillProgressDialog dialog = new LayerFillProgressDialog();
        dialog.executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR, intent);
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

    private static class LayerFillProgressDialog extends AsyncTask<Object, Intent, Boolean> {
        private boolean mIsFinished;

        @Override
        protected Boolean doInBackground(Object[] params) {
            if (params.length == 1 && params[0] instanceof Intent) {
                Intent intent = (Intent) params[0];
                if (mActivity.get() == null)
                    return false;
                ContextCompat.startForegroundService(mActivity.get(), intent);

                mLayerFillReceiver = new BroadcastReceiver() {
                    public void onReceive(Context context, Intent intent) {
                        publishProgress(intent);
                    }
                };

                IntentFilter intentFilter = new IntentFilter(LayerFillService.ACTION_UPDATE);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    mActivity.get().registerReceiver(mLayerFillReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    mActivity.get().registerReceiver(mLayerFillReceiver, intentFilter);
                }

                while (!mIsFinished)
                    SystemClock.sleep(500);

                return true;
            }
            return false;
        }

        @Override
        protected void onProgressUpdate(Intent... values) {
            super.onProgressUpdate(values);

            final Intent intent = values[0];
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
                    //Log.e("XXX", "progress max+ " + intent.getIntExtra(LayerFillService.KEY_TOTAL, 0));
                    int max = intent.getIntExtra(LayerFillService.KEY_TOTAL, 0);
                    if (max == 0)
                        max = 1;
                    mProgressDialog.setMax(max);
                    //Log.e("XXX", "progress + " + intent.getIntExtra(LayerFillService.KEY_PROGRESS, 0));
                    mProgressDialog.setProgress(intent.getIntExtra(LayerFillService.KEY_PROGRESS, 0));
                    break;
                case LayerFillService.STATUS_STOP:
                    if (intent.getIntExtra(LayerFillService.KEY_TOTAL, 0) == 0) {
                        mProgressDialog.dismiss();
                        mProgressDialog = null;
                        if (mLayerFillReceiver != null && mActivity.get() != null)
                            mActivity.get().unregisterReceiver(mLayerFillReceiver);
                        mLayerFillReceiver = null;
                        mIsFinished = true;
                    }

                    boolean canceled = intent.getBooleanExtra(LayerFillService.KEY_CANCELLED, false);
                    String toast = mActivity.get().getString(R.string.message_layer_created);
                    boolean success = intent.getBooleanExtra(LayerFillService.KEY_RESULT, false);
                    if (!success) {
                        if (canceled)
                            toast = mActivity.get().getString(R.string.canceled);
                        else
                            toast = intent.getStringExtra(LayerFillService.KEY_MESSAGE);
                    }

                    if (intent.hasExtra(LayerFillService.KEY_MESSAGE)) {
                        boolean retryAvailable = intent.getBooleanExtra(LayerFillService.KEY_RETRY, false);
                        if (retryAvailable && !success && !canceled) {
                            // interrupted GeoTiff download: dialog with retry button
                            final AlertDialog builder
                                    = new AlertDialog.Builder(mActivity.get()).setTitle(title)
                                    .setMessage(toast)
                                    .setPositiveButton(R.string.retry, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            dialog.dismiss();
                                            // restart the fill service to resume the download
                                            if (sFillIntent != null && mActivity.get() != null) {
                                                // reuse the same layer dir to continue with the same layer
                                                if (LayerFillService.sGeoTiffResumeReady
                                                        && LayerFillService.sGeoTiffLayerDirPath != null)
                                                    // File implements Serializable, pass it directly
                                                    sFillIntent.putExtra(LayerFillService.KEY_LAYER_PATH,
                                                            new File(LayerFillService.sGeoTiffLayerDirPath));
                                                startFill(sFillIntent);
                                            }
                                        }
                                    })
                                    .setNegativeButton(android.R.string.cancel, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            dialog.dismiss();
                                            LayerFillService.resetGeoTiffResume();

                                        }
                                    })
                                    .create();
                            builder.setCanceledOnTouchOutside(false);
                            builder.show();
                        } else if (!intent.getBooleanExtra(IS_POINTS, false))
                            Toast.makeText(mActivity.get(), toast, Toast.LENGTH_LONG).show();
                        else {
                            final AlertDialog builder
                                    = new AlertDialog.Builder(mActivity.get()).setTitle(title)
                                    .setMessage(toast)
                                    .setPositiveButton(R.string.ok, null)
                                    .create();
                            builder.setCanceledOnTouchOutside(false);
                            builder.show();
                        }
                    }



                    boolean isNgwSync = intent.getBooleanExtra(LayerFillService.KEY_SYNC, false);
                    if (success && !canceled && isNgwSync) {
                        int id = intent.getIntExtra(LayerFillService.KEY_REMOTE_ID, -1);
                        final IGISApplication app = (IGISApplication) mActivity.get().getApplication();
                        final NGWVectorLayer ngwLayer = (NGWVectorLayer) app.getMap().getLayerById(id);
                        final Account account = app.getAccount(ngwLayer.getAccountName());


                        NGWSettingsFragment.setAccountAutoSyncEnabled(ngwLayer.getContext(), account, app.getAuthority(), true);
                        ngwLayer.setSyncType(Constants.SYNC_ALL);
                        ngwLayer.save();

                        if (mActivity.get()!= null ) {
                            ((NGActivity) mActivity.get()).refreshLayersFrarment();
                            ((NGActivity) mActivity.get()).refreshLayersFrarmentNew();
                        }



//                        AlertDialog.Builder builder = new AlertDialog.Builder(mActivity);
//                        builder.setTitle(R.string.sync_dialog_title).setMessage(R.string.sync_dialog_message)
//                                .setPositiveButton(R.string.auto, new DialogInterface.OnClickListener() {
//                                    @Override
//                                    public void onClick(DialogInterface dialogInterface, int i) {
//                                        NGWSettingsFragment.setAccountAutoSyncEnabled(account, app.getAuthority(), true);
//                                        ngwLayer.setSyncType(Constants.SYNC_ALL);
//                                        ngwLayer.save();
//                                    }
//                                })
//                                .setNeutralButton(R.string.skip, null)
//                                .setNegativeButton(R.string.manual, new DialogInterface.OnClickListener() {
//                                    @Override
//                                    public void onClick(DialogInterface dialogInterface, int i) {
//                                        ngwLayer.setSyncType(Constants.SYNC_ALL);
//                                        ngwLayer.save();
//                                    }
//                                });
//
//                        AlertDialog dialog = builder.show();
//                        dialog.setCanceledOnTouchOutside(false);
                    }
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

        private void setDialogInfo(final String title, final String message) {

            final ProgressDialog progressDialogFinal = mProgressDialog;
            if (mActivity.get() != null)
                mActivity.get().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        progressDialogFinal.setTitle(title);
                        progressDialogFinal.setMessage(message);
                    }
                });
        }
    }
}
