/*
 * Project:  NextGIS Mobile
 * Purpose:  Mobile GIS for Android.
 * Author:   Dmitry Baryshnikov (aka Bishop), bishop.dev@gmail.com
 * Author:   Stanislav Petriakov, becomeglory@gmail.com
 * *****************************************************************************
 * Copyright (c) 2015-2019, 2021 NextGIS, info@nextgis.com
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

package com.nextgis.maplibui.service;

import static android.app.PendingIntent.FLAG_IMMUTABLE;

import android.accounts.Account;
import android.accounts.AccountsException;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.database.sqlite.SQLiteException;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Parcelable;
import android.os.Process;
import androidx.core.app.NotificationCompat;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.hypertrack.hyperlog.HyperLog;
import com.nextgis.maplib.api.IGISApplication;
import com.nextgis.maplib.api.ILayer;
import com.nextgis.maplib.api.IProgressor;
import com.nextgis.maplib.datasource.Field;
import com.nextgis.maplib.datasource.GeoGeometryFactory;
import com.nextgis.maplib.map.Layer;
import com.nextgis.maplib.map.LayerGroup;
import com.nextgis.maplib.map.MapBase;
import com.nextgis.maplib.map.NGWLookupTable;
import com.nextgis.maplib.map.NGWVectorLayer;
import com.nextgis.maplib.map.TMSLayer;
import com.nextgis.maplib.map.VectorLayer;
import com.nextgis.maplib.util.AccountUtil;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplib.util.FileUtil;
import com.nextgis.maplib.util.GeoConstants;
import com.nextgis.maplib.util.GeoJSONUtil;
import com.nextgis.maplib.util.NGException;
import com.nextgis.maplib.util.NGWUtil;
import com.nextgis.maplib.util.NetworkUtil;
import com.nextgis.maplibui.R;
import com.nextgis.maplibui.mapui.LocalTMSLayerUI;
import com.nextgis.maplibui.mapui.NGWVectorLayerUI;
import com.nextgis.maplibui.mapui.VectorLayerUI;
import com.nextgis.maplibui.util.ConstantsUI;
import com.nextgis.maplibui.util.LayerUtil;
import com.nextgis.maplibui.util.NotificationHelper;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.net.ssl.HttpsURLConnection;

import static com.nextgis.maplib.util.Constants.FILE_GEO_TIFF;
import static com.nextgis.maplib.util.Constants.MESSAGE_ALERT_INTENT;
import static com.nextgis.maplib.util.Constants.MESSAGE_EXTRA;
import static com.nextgis.maplib.util.Constants.MESSAGE_EXTRA_IS_PARENTFILL;
import static com.nextgis.maplib.util.Constants.MESSAGE_TITLE_EXTRA;
import static com.nextgis.maplib.util.Constants.TAG;
import static com.nextgis.maplib.util.GeoConstants.TMSTYPE_GEOTIFF;
import static com.nextgis.maplib.util.GeoConstants.TMSTYPE_MBTILES_RASTER;
import static com.nextgis.maplib.util.NetworkUtil.configureSSLdefault;
import static com.nextgis.maplib.util.NetworkUtil.getUserAgent;
import static com.nextgis.maplibui.util.ConstantsUI.FILE_FORM;
import static com.nextgis.maplibui.util.ConstantsUI.FILE_FORM_SECOND_PREFIX;
import static com.nextgis.maplibui.util.NotificationHelper.createBuilder;

/**
 * Service for filling layers with data
 */
public class LayerFillService extends Service implements IProgressor {
    protected NotificationManager mNotifyManager;
    protected List<LayerFillTask> mQueue;
    protected static final int FILL_NOTIFICATION_ID = 9;
    protected NotificationCompat.Builder mBuilder;
    protected String mNotifyTitle;

    public final static int VECTOR_LAYER           = 1;
    public final static int VECTOR_LAYER_WITH_FORM = 2;
    public final static int TMS_LAYER              = 3;
    public final static int NGW_LAYER              = 4;

    public static final String ACTION_STOP = "com.nextgis.maplibui.FILL_LAYER_STOP";
    public static final String ACTION_ADD_TASK = "com.nextgis.maplibui.ADD_FILL_LAYER_TASK";
    public static final String ACTION_SHOW = "com.nextgis.maplibui.SHOW_PROGRESS_DIALOG";
    public static final String ACTION_UPDATE = "com.nextgis.maplibui.UPDATE_FILL_LAYER_PROGRESS";
    public static final String KEY_STATUS = "status";
    public static final String KEY_PROGRESS = "progress";
    public static final String KEY_TOTAL = "count";
    public static final String KEY_TITLE = "title";
    public static final String KEY_MESSAGE = "message";
    public static final String IS_POINTS = "is_points";
    public static final String KEY_CANCELLED = "cancel";
    public static final String KEY_RESULT = "result";
    public static final String KEY_SYNC = "sync";
    public static final String KEY_URI = "uri";

    public static final String KEY_URI_FORMS_IDS = "uri_forms_ids";
    public static final String KEY_URI_FORMS_NAMES = "uri_forms_names";
    public static final String KEY_URI_FORMS_URIS = "uri_forms_uris";

    public static final String KEY_START_LAYER_FILL = "start_layer_fill";
    public static final String KEY_PATH = "path";
    public static final String KEY_LAYER_PATH = "layer_path";
    public static final String KEY_IS_NGFP_OPEN = "isNgfpOpen";
    public static final String KEY_IS_NEW_JSON_FORM = "isNewJsonForm";
    public static final String KEY_IS_MBTILES_DIRECT_OPEN = "isDirectOpen";
    public static final String KEY_IS_GEOTIFF = "isGeoTiff";
    public static final String KEY_MIN_ZOOM = "min_zoom";
    public static final String KEY_MAX_ZOOM = "max_zoom";
    public static final String KEY_VISIBLE = "visible";
    public static final String KEY_REMOTE_ID = "remote_id";
    public static final String KEY_LOOKUP_ID = "lookup_id";
    public static final String KEY_ACCOUNT = "account";
    public static final String KEY_NAME = "name";
    public static final String KEY_INPUT_TYPE = "input_type";
    public static final String KEY_DELETE_SRC_FILE = "delete_source_file";
    public static final String KEY_LAYER_GROUP_ID = "layer_group_id";
    public static final String KEY_TMS_TYPE   = "tms_type";
    public static final String KEY_TMS_CACHE   = "tms_cache";

    public static final String KEY_USE_JSON_FORM_DIRECT_DOWNLOAD = "json_direct_form_download";
    public static final String KEY_WRITE_PERM = "write_perm";
    public static final String KEY_RETRY = "retry";

    public static final String NGFP_META = "ngfp_meta.json";
    protected final static String NGFP_FILE_META = "meta.json";
    protected final static String NGFP_FILE_DATA = "data.geojson";

    /**
     * GeoTiff download resume state: keeps download progress (bytes already
     * downloaded) and file path, so an interrupted download can be resumed.
     */
    public static long sGeoTiffDownloadedBytes = 0;
    public static String sGeoTiffFilePath = null;
    // layer dir path of the interrupted download, reused on retry to continue with the same layer
    public static String sGeoTiffLayerDirPath = null;
    public static boolean sGeoTiffResumeReady = false;

    public static void resetGeoTiffResume() {
        sGeoTiffDownloadedBytes = 0;
        sGeoTiffFilePath = null;
        sGeoTiffLayerDirPath = null;
        sGeoTiffResumeReady = false;
    }


    public static final short STATUS_START = 0;
    public static final short STATUS_UPDATE = 1;
    public static final short STATUS_STOP = 2;
    public static final short STATUS_SHOW = 3;

    protected int mProgressMax;
    protected int mProgressValue;
    protected LayerGroup mLayerGroup;
    protected long mLastUpdate = 0;
    protected String mProgressMessage;
    protected boolean isPointz = false;
    protected boolean mIndeterminate;
    protected boolean mIsCanceled;
    protected boolean mIsRunning;
    protected Handler mHandler;
    protected Intent mProgressIntent;

    private boolean isForeground = false;

    protected static final String BUNDLE_MSG_KEY = "error_message";

    private void showForegroundNotification() {
        int icon = R.drawable.ic_notification_download;
        Bitmap largeIcon = NotificationHelper.getLargeIcon(icon, getResources());

        NotificationCompat.Builder builder = createBuilder(this, com.nextgis.maplib.R.string.sync_started);
        builder.setSmallIcon(icon)
                .setLargeIcon(largeIcon)
                .setTicker(getString(com.nextgis.maplib.R.string.start_fill_layer ))
                .setWhen(System.currentTimeMillis())
                .setAutoCancel(false)
                .setContentTitle(getString(com.nextgis.maplib.R.string.start_fill_layer))
                .setContentText(getString(R.string.processing))
                .setOngoing(true);

        startForeground(FILL_NOTIFICATION_ID, builder.build());
        isForeground = true;
    }

    @Override
    public void onCreate() {

        showForegroundNotification();

        mNotifyManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        int icon = R.drawable.ic_notification_download;
        Bitmap largeIcon = NotificationHelper.getLargeIcon(icon, getResources());

        mProgressIntent = new Intent(ACTION_UPDATE);
        Intent intent = new Intent(this, LayerFillService.class);
        intent.setAction(ACTION_STOP);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT | FLAG_IMMUTABLE;
        PendingIntent stop = PendingIntent.getService(this, 0, intent, flag);
        intent.setAction(ACTION_SHOW);
        PendingIntent show = PendingIntent.getService(this, 0, intent, flag);
        boolean isSamsung =
                Build.MANUFACTURER != null &&
                        Build.MANUFACTURER.equalsIgnoreCase("samsung");

        mBuilder = createBuilder(this,com.nextgis.maplib.R.string.start_fill_layer);
        mBuilder.setSmallIcon(icon).setLargeIcon(largeIcon)
                .setAutoCancel(false)
                .setOngoing(true)
                .setContentIntent(show)
                .addAction(R.drawable.ic_action_cancel_dark, getString(R.string.tracks_stop), stop);
        if (isSamsung)
            mBuilder.setOnlyAlertOnce(true);
        mIsCanceled = false;

        mQueue = new LinkedList<>();
        mIsRunning = false;
        mHandler = new Handler(Looper.getMainLooper()){
            @Override
            public void handleMessage(Message msg) {
                super.handleMessage(msg);
                Bundle resultData = msg.getData();

                Toast.makeText(LayerFillService.this.getApplicationContext(), resultData.getString(BUNDLE_MSG_KEY), Toast.LENGTH_LONG).show();
            }
        };

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            String title = getString(com.nextgis.maplib.R.string.start_fill_layer);
            mBuilder.setWhen(System.currentTimeMillis()).setContentTitle(title).setTicker(title);
            startForeground(FILL_NOTIFICATION_ID, mBuilder.build());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!isForeground) {
            showForegroundNotification();
        }

        if (Constants.DEBUG_MODE)
            Log.i("LayerFillService", "Received start id " + startId + ": " + intent);
        if (intent != null) {
            String action = intent.getAction();
            if (action != null && !TextUtils.isEmpty(action)) {
                switch (action) {
                    case ACTION_ADD_TASK:
                        int layerGroupId = intent.getIntExtra(KEY_LAYER_GROUP_ID, Constants.NOT_FOUND);
                        mLayerGroup = (LayerGroup) MapBase.getInstance().getLayerById(layerGroupId);

                        int layerType = intent.getIntExtra(KEY_INPUT_TYPE, Constants.NOT_FOUND);

                        switch (layerType) {
                            case VECTOR_LAYER:
                                mQueue.add(new VectorLayerFillTask(intent));
                                break;
                            case VECTOR_LAYER_WITH_FORM:
                                try {
                                    mQueue.add(new UnzipForm(intent));
                                } catch (Exception ex){
                                    ex.printStackTrace();
                                    //notifyError("Error on start fill form");

                                    Intent msg = new Intent(MESSAGE_ALERT_INTENT);
                                    msg.putExtra(MESSAGE_EXTRA, getString(R.string.error_load_parent));
                                    msg.putExtra(MESSAGE_EXTRA_IS_PARENTFILL, true);

                                    msg.putExtra(MESSAGE_TITLE_EXTRA, getResources().getString(R.string.error));
                                    msg.setPackage(getPackageName());
                                    sendBroadcast(msg);

                                    return START_NOT_STICKY;
                                }
                                break;
                            case TMS_LAYER:
                                mQueue.add(new LocalTMSFillTask(intent));
                                break;
                            case NGW_LAYER:
                                mQueue.add(new NGWVectorLayerFillTask(intent));
                                break;
                        }

                        if(!mIsRunning){
                            startNextTask();
                        }

                        return START_STICKY;
                    case ACTION_STOP:
                        mQueue.clear();
                        mIsCanceled = true;
                        startNextTask();
                        break;
                    case ACTION_SHOW:
                        mProgressIntent.putExtra(KEY_STATUS, STATUS_SHOW)
                                .putExtra(KEY_TITLE, mNotifyTitle)
                                .setPackage(getPackageName());
                        sendBroadcast(mProgressIntent);
                        //Log.e("FFRRMM", "startCommand ACTION_SHOW broadcast " + mProgressIntent.toString());

                        break;
                }
            }
        }
        return START_STICKY;
    }

    protected void startNextTask(){
        if (mQueue.isEmpty()){
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                stopForeground(true);
            else
                mNotifyManager.cancel(FILL_NOTIFICATION_ID);

            stopSelf();
            return;
        }

        mIsRunning = true;
        final  IProgressor progressor = this;
        new Thread(new Runnable() {
            @Override
            public void run() {
                if (mIsCanceled)
                    return;

                LayerFillTask task = mQueue.remove(0);
                mNotifyTitle = task.getDescription();
//                Log.e("RML", "run LayerFill: " + task.mLayerName);

                mBuilder.setWhen(System.currentTimeMillis())
                        .setContentTitle(mNotifyTitle)
                        .setTicker(mNotifyTitle);
                mNotifyManager.notify(FILL_NOTIFICATION_ID, mBuilder.build());

                if (mProgressIntent.getExtras() != null)
                    mProgressIntent.getExtras().clear();

                mProgressIntent.putExtra(KEY_STATUS, STATUS_START)
                        .putExtra(KEY_TITLE, mNotifyTitle)
                        .setPackage(getPackageName());
                sendBroadcast(mProgressIntent);
                //Log.e("FFRRMM", "Thread send broadcast 1" + mProgressIntent.toString());


                Process.setThreadPriority(Constants.DEFAULT_DOWNLOAD_THREAD_PRIORITY);
                progressor.setValue(0);
                boolean result = task.execute(progressor);

                if ( (!(task instanceof UnzipForm) ) || task.subTaskWasRunned == false)
                    mProgressIntent.putExtra(KEY_MESSAGE, mProgressMessage);

                // interrupted GeoTiff download: mark intent for retry dialog
                if (!result && sGeoTiffResumeReady)
                    mProgressIntent.putExtra(KEY_RETRY, true);

                mProgressIntent.putExtra(KEY_STATUS, STATUS_STOP);
                mProgressIntent.putExtra(KEY_CANCELLED, mIsCanceled);
                mProgressIntent.putExtra(KEY_RESULT, result && !mIsCanceled);
                mProgressIntent.putExtra(KEY_TOTAL, mQueue.size());

                if (result ) {
                    if (task.getLayer() != null) {
                        mLayerGroup.addLayer(task.getLayer());
                        mLayerGroup.save();
                    }
                } else if (!sGeoTiffResumeReady)
                    // keep partially downloaded file for resume download
                    task.cancel();

                if (task instanceof NGWVectorLayerFillTask) {
                    mProgressIntent.putExtra(KEY_SYNC, ((NGWVectorLayerFillTask) task).showSyncDialog());
                    mProgressIntent.putExtra(KEY_ACCOUNT, ((NGWVectorLayerFillTask) task).getAccountName());
                    mProgressIntent.putExtra(KEY_REMOTE_ID, task.getLayer().getId());
                }
                mProgressIntent.setPackage(getPackageName());

                sendBroadcast(mProgressIntent);
                //Log.e("FFRRMM", "Thread send broadcast 2" + mProgressIntent.toString());
                //mProgressIntent.removeExtra(KEY_STATUS);
                mIsRunning = false;
                startNextTask();
            }
        }).start();
    }


    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }


    @Override
    public void setMax(int maxValue) {
        mProgressMax = maxValue;
    }

    @Override
    public boolean isCanceled() {
        return mIsCanceled;
    }

    @Override
    public void setValue(int value) {
        mProgressValue = value;
        updateNotify();
    }

    @Override
    public void setIndeterminate(boolean indeterminate) {
        mIndeterminate = indeterminate;
        updateNotify();
    }

    @Override
    public void setMessage(String message) {
        mProgressMessage = message;
        updateNotify();
    }

    protected void updateNotify(){
        if (mLastUpdate + ConstantsUI.NOTIFICATION_DELAY < System.currentTimeMillis()) {
            mLastUpdate = System.currentTimeMillis();
            mBuilder.setProgress(mProgressMax, mProgressValue, mIndeterminate)
                    .setContentText(mProgressMessage);
            // Displays the progress bar for the first time.
            mNotifyManager.notify(FILL_NOTIFICATION_ID, mBuilder.build());
        }

        if (mProgressIntent.getExtras() != null)
            mProgressIntent.getExtras().clear();
        if (mProgressMessage != null)
            mProgressIntent.putExtra(KEY_MESSAGE, mProgressMessage);
        else
            mProgressIntent.removeExtra(KEY_MESSAGE);

        mProgressIntent.putExtra(KEY_STATUS, STATUS_UPDATE).putExtra(KEY_TOTAL, mProgressMax)
                .putExtra(KEY_PROGRESS, mProgressValue);

        if (isPointz)
            mProgressIntent.putExtra(IS_POINTS, true);

        mProgressIntent.setPackage(getPackageName());
        sendBroadcast(mProgressIntent);
//        Log.e("FFRRMM", "updateNotify send broadcast with mProgressMessage " + mProgressMessage);
//
//        Log.e("FFRRMM", "updateNotify send broadcast 1 " + mProgressIntent.toString());

    }

    private void notifyError(String error) {
        Bundle bundle = new Bundle();
        bundle.putString(BUNDLE_MSG_KEY, error);

        Message msg = new Message();
        msg.setData(bundle);
        mHandler.sendMessage(msg);
    }

    /**
     * task classes
     */

    private abstract class LayerFillTask{
        String mLayerName;
        File mLayerPath;
        float mMinZoom, mMaxZoom;
        boolean mVisible;
        Uri mUri;
        protected Layer mLayer;
        boolean isDirectMBtilesLoad = false;
        boolean isGeoTiff = false;
        public boolean subTaskWasRunned = true;

        Map<Long, Uri> formsMapUris = new HashMap<>();
        Map<Long, String> formsMap = new HashMap<>();

        public  boolean isWritePerm = true;

        LayerFillTask(Intent intent) {
            mUri = intent.getExtras().getParcelable(KEY_URI);

            if (intent != null) {
                long[] ids = intent.getLongArrayExtra(KEY_URI_FORMS_IDS);
                ArrayList<String> names = intent.getStringArrayListExtra(KEY_URI_FORMS_NAMES);

                ArrayList<Uri> uris = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableArrayListExtra(KEY_URI_FORMS_URIS, Uri.class)
                        : intent.getParcelableArrayListExtra(KEY_URI_FORMS_URIS);

                if (ids != null && names != null && ids.length == names.size()) {
                    for (int i = 0; i < ids.length; i++) {
                        formsMap.put(ids[i], names.get(i));
                        formsMapUris.put(ids[i], uris.get(i));
                    }
                }
            }

            mLayerName = intent.getExtras().getString(KEY_NAME);
            isDirectMBtilesLoad = intent.getExtras().getBoolean(KEY_IS_MBTILES_DIRECT_OPEN, false);
            mLayerPath = intent.getExtras().containsKey(KEY_LAYER_PATH) ?
                    (File) intent.getExtras().getSerializable(KEY_LAYER_PATH) :
                    mLayerGroup.createLayerStorage();
            mMinZoom = intent.getExtras().getFloat(KEY_MIN_ZOOM, GeoConstants.DEFAULT_MIN_ZOOM);
            mMaxZoom = intent.getExtras().getFloat(KEY_MAX_ZOOM, GeoConstants.DEFAULT_MAX_ZOOM);
            mVisible = intent.getExtras().getBoolean(KEY_VISIBLE, true);
            isWritePerm = intent.getExtras().getBoolean(KEY_WRITE_PERM, true);
        }

        void initLayer() {
            mLayer.setName(mLayerName);
            mLayer.setVisible(mVisible);
            mLayer.setMinZoom(mMinZoom);
            mLayer.setMaxZoom(mMaxZoom);
        }

        public abstract boolean execute(IProgressor progressor);

        public String getDescription(){
            if(null == mLayer)
                return "";
            return getString(R.string.processing) + " " + mLayer.getName();
        }

        public ILayer getLayer() {
            return mLayer;
        }

        public void cancel() {
            if (mLayer != null)
                mLayer.delete(true);
            else if (mLayerPath != null)
                FileUtil.deleteRecursive(mLayerPath);
        }

        void setError(String logMsg, IProgressor progressor) {
            if (null != logMsg) {
                if (null != progressor)
                    progressor.setMessage(logMsg);
                setMessage(logMsg);
            }
        }
    }

    private class VectorLayerFillTask extends LayerFillTask{

        VectorLayerFillTask(Intent intent) {
            super(intent);
            mLayer = new VectorLayerUI(mLayerGroup.getContext(), mLayerPath);
            initLayer();
        }

        @Override
        public boolean execute(IProgressor progressor) {
            try {
                VectorLayer vectorLayer = (VectorLayer) mLayer;
                if(null == vectorLayer)
                    return false;

                vectorLayer.createFromGeoJson(mUri, progressor);
            } catch (IOException | JSONException | SQLiteException | NGException | ClassCastException e) {
                e.printStackTrace();
                setError(e.getLocalizedMessage(), progressor);
                notifyError(mProgressMessage);
                return false;
            }
            return true;
        }
    }

    private class UnzipForm extends LayerFillTask {
        boolean mSync;
        long mRemoteId;
        String mAccount;
        boolean startLayerFill; // false if fill second form from layer - no need to create layer
        boolean isNGFPOpen = false;
        boolean isUseDirectJsonFormDownload = false;
        boolean isNewJsonFormOpened = false;

        UnzipForm(Intent intent) {
            super(intent);
            mSync = intent.getExtras().getBoolean(KEY_SYNC, true);
            mRemoteId = intent.getExtras().getLong(KEY_REMOTE_ID, -1);
            mAccount = intent.getExtras().getString(KEY_ACCOUNT, "");
            startLayerFill = intent.getExtras().getBoolean(KEY_START_LAYER_FILL, true);
            isNGFPOpen  = intent.getExtras().getBoolean(KEY_IS_NGFP_OPEN, false);
            isNewJsonFormOpened  = intent.getExtras().getBoolean(KEY_IS_NEW_JSON_FORM, false);
            isUseDirectJsonFormDownload = intent.getExtras().getBoolean(KEY_USE_JSON_FORM_DIRECT_DOWNLOAD, false);
        }

        @Override
        public boolean execute(IProgressor progressor) {
            try {
                    long defaultFormID = -1;
                    String formPrefix = defaultFormID + "_";
                    InputStream inputStream;

                    String url = "";
                    if (mUri != null)
                        url = mUri.toString();

                    if (NetworkUtil.isValidUri(url)) {
                        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();

                        if (connection.getResponseCode() == HttpURLConnection.HTTP_MOVED_PERM && mUri.getScheme().equals("http")) {
                            url = url.replace("http", "https");
                            configureSSLdefault();
                            connection = (HttpsURLConnection) new URL(url).openConnection();
                        } else {
                            connection = (HttpURLConnection) new URL(url).openConnection();
                            ; // we need this due to getResponseCode() makes actual connection and it becomes immutable
                        }
                        connection.setRequestProperty("User-Agent", getUserAgent(Constants.MAPLIB_USER_AGENT_PART));
                        connection.setRequestProperty("connection", "keep-alive");
                        try {
                            AccountUtil.AccountData accountData = AccountUtil.getAccountData(getApplicationContext(), mAccount);
                            String basicAuth = NetworkUtil.getHTTPBaseAuth(accountData.login, accountData.password);
                            if (null != basicAuth)
                                connection.setRequestProperty("Authorization", basicAuth);
                        } catch (IllegalStateException e) {
                            e.printStackTrace();
                            setError(e.getLocalizedMessage(), progressor);
                            notifyError(mProgressMessage);
                            return false;
                        }
                        inputStream = connection.getInputStream();
                    } else
                        inputStream = getContentResolver().openInputStream(mUri);

                    if (inputStream != null) {
                        int nSize = inputStream.available();
                        int nIncrement = 0;
                        byte[] buffer = new byte[Constants.IO_BUFFER_SIZE];
                        progressor.setMax(nSize);
                        progressor.setMessage(getString(com.nextgis.maplib.R.string.message_loading));

                        if (isUseDirectJsonFormDownload || isNewJsonFormOpened) {
                            // download json file
                            if (!mLayerPath.exists() && !mLayerPath.mkdirs()) {
                                throw new IOException("Cannot create directory: " + mLayerPath.getAbsolutePath());
                            }
                            // Имя файла
                            File outputFile = new File(mLayerPath, FILE_FORM_SECOND_PREFIX + formPrefix + FILE_FORM);
                            FileOutputStream output = new FileOutputStream(outputFile);
                            byte[] buffer1 = new byte[8192];
                            int bytesRead;

                            while ((bytesRead = inputStream.read(buffer1)) != -1) {
                                output.write(buffer1, 0, bytesRead);
                            }
                            inputStream.close();
                            if (isNewJsonFormOpened) {

                            }


                        } else {
                            ZipInputStream zis = new ZipInputStream(inputStream);
                            ZipEntry ze;
                            while ((ze = zis.getNextEntry()) != null) {
                                if (isCanceled())
                                    return false;
                                FileUtil.unzipEntry(zis, ze, buffer, mLayerPath);
                                nIncrement += ze.getSize();
                                zis.closeEntry();
                                progressor.setValue(nIncrement > nSize ? 0 : nIncrement);
                            }
                            zis.close();
                            progressor.setMessage(null);
                        }
                        //read meta.json
                        Bundle bundle = new Bundle();
                        bundle.putSerializable(KEY_LAYER_PATH, mLayerPath);
                        bundle.putString(KEY_NAME, mLayerName);
                        bundle.putBoolean(KEY_WRITE_PERM, isWritePerm);

                        File dataFile = null;
                        if (isNewJsonFormOpened){
                            dataFile =  new File(mLayerPath, FILE_FORM_SECOND_PREFIX + formPrefix + FILE_FORM);
                        } else {
                            dataFile =  new File(mLayerPath, NGFP_FILE_DATA);
                        }

                        long resourceId = mRemoteId;
                        String accountName = mAccount;
                        //read if this local or remote source

                        boolean isNgwConnection = false;
                        if (!isUseDirectJsonFormDownload  && !isNewJsonFormOpened) {
                            File formFile = new File(mLayerPath, FILE_FORM); // rename formfile
                            formFile.renameTo(formFile = new File(formFile.getParentFile(), formPrefix + FILE_FORM));
                            File meta = new File(mLayerPath, NGFP_FILE_META);
                            // prevent overwrite meta.json by layer save routine
                            //noinspection ResultOfMethodCallIgnored
                            meta.renameTo(meta = new File(meta.getParentFile(), formPrefix + LayerFillService.NGFP_META));
                            String jsonText = FileUtil.readFromFile(meta);
                            JSONObject metaJson = new JSONObject(jsonText);

                            isNgwConnection = !metaJson.isNull(ConstantsUI.JSON_NGW_CONNECTION_KEY);
                            if (isNgwConnection) {
                                JSONObject connection = metaJson.getJSONObject(ConstantsUI.JSON_NGW_CONNECTION_KEY);
                                //read url
                                url = connection.getString("url");
                                url = NGWUtil.getServerUrl(url);
                                //read login
                                String login = connection.getString("login");
                                //read password
                                String password = connection.getString("password");
                                //read id
                                resourceId = connection.getLong("id");

                                metaJson.remove(ConstantsUI.JSON_NGW_CONNECTION_KEY);
                                FileUtil.writeToFile(meta, metaJson.toString());

                                //check account exist and try to create
                                URI uri = new URI(url);
                                if (uri.getHost() != null && uri.getHost().length() > 0) {
                                    accountName += uri.getHost();
                                }
                                if (uri.getPort() != 80 && uri.getPort() > 0) {
                                    accountName += ":" + uri.getPort();
                                }
                                if (uri.getPath() != null && uri.getPath().length() > 0) {
                                    accountName += uri.getPath();
                                }

                                IGISApplication app = (IGISApplication) getApplicationContext();
                                Account account = app.getAccount(accountName);
                                if (null == account) {
                                    //create account
                                    if (!app.addAccount(accountName, url, login, password, "ngw")) {
                                        throw new AccountsException(getString(R.string.ngw_account_already_exists));
                                    }
                                } else {
                                    //compare login/password and report differences
                                    String savedPassword = app.getAccountPassword(account);
                                    String savedLogin = app.getAccountLogin(account);
                                    boolean same = false;
                                    if (savedPassword != null && savedLogin != null)
                                        same = savedPassword.equals(password) && savedLogin.equals(login);
                                    else {
                                        if (savedLogin == null)
                                            same = login == null;
                                        if (savedPassword == null)
                                            same = password == null;
                                    }
                                    if (!same) {
                                        Intent msg = new Intent(ConstantsUI.MESSAGE_INTENT);
                                        msg.putExtra(ConstantsUI.KEY_MESSAGE, getString(R.string.ngw_different_credentials));
                                        msg.setPackage(getPackageName());
                                        sendBroadcast(msg);
                                    }
                                }
                            }
                        }

                        isNgwConnection = isNgwConnection || mRemoteId > -1;
                        if (isNgwConnection) {
                            FileUtil.deleteRecursive(dataFile);

                            File form = new File(mLayerPath, (isUseDirectJsonFormDownload ? FILE_FORM_SECOND_PREFIX : "") + formPrefix + FILE_FORM);
                            ArrayList<String> lookupTableIds = LayerUtil.fillLookupTableIds(form);

                            bundle.putStringArrayList(KEY_LOOKUP_ID, lookupTableIds);
                            bundle.putLong(KEY_REMOTE_ID, resourceId);
                            bundle.putString(KEY_ACCOUNT, accountName);
                            bundle.putBoolean(KEY_SYNC, mSync);
                            //extra.putLongArray(KEY_DEFAULT_FORM_IDS, defaultFormIDArray);
                            bundle.putBoolean(KEY_WRITE_PERM, isWritePerm);

                            if (!isCanceled() && startLayerFill) {
                                Intent intent = new Intent();
                                intent.putExtras(bundle);
                                mQueue.add(new NGWVectorLayerFillTask(intent));
                            }
                            if (!startLayerFill) {
                                bundle.putString(LayerFillService.KEY_MESSAGE, "form proccesed");
                                subTaskWasRunned = false;
                            }
                        } else {
                            bundle.putBoolean(LayerFillService.KEY_IS_NGFP_OPEN, isNGFPOpen);
                            bundle.putSerializable(LayerFillService.KEY_PATH, dataFile);
                            bundle.putBoolean(LayerFillService.KEY_DELETE_SRC_FILE, isNewJsonFormOpened ? false : true);

                            Intent intent = new Intent();
                            intent.putExtras(bundle);
                            if (!isCanceled() && startLayerFill) {
                                mQueue.add(new VectorLayerFormFillTask(intent));
                            }
                            if (!startLayerFill) {
                                intent.getExtras().putString(LayerFillService.KEY_MESSAGE, "form proccesed");
                                subTaskWasRunned = false;
                            }
                        }
                    }
            } catch (AccountsException | JSONException | IOException | URISyntaxException | RuntimeException e) {
                e.printStackTrace();
                setError(e.getLocalizedMessage(), progressor);
                notifyError(mProgressMessage);
                return false;
            }
            return true;
        }
    }

    private class VectorLayerFormFillTask extends LayerFillTask {
        File mPath;
        boolean mDeletePath;
        boolean isOpenNGFP = false;
        boolean isNewJsonFormOpened = false;

        VectorLayerFormFillTask(Intent intent) {
            super(intent);
            mPath = (File) intent.getExtras().getSerializable(KEY_PATH);
            mDeletePath = intent.getExtras().getBoolean(KEY_DELETE_SRC_FILE, false);
            mLayer = new VectorLayerUI(mLayerGroup.getContext(), mLayerPath);
            isOpenNGFP =  intent.getExtras().getBoolean(KEY_IS_NGFP_OPEN);
            isNewJsonFormOpened =  intent.getExtras().getBoolean(KEY_IS_NEW_JSON_FORM);
            initLayer();
        }

        @Override
        public boolean execute(IProgressor progressor) {
            try {
                VectorLayer vectorLayer = (VectorLayer) mLayer;
                if (null == vectorLayer)
                    return false;
                String formPrefix = (isOpenNGFP ? "-1" :vectorLayer.getId()) + "_";
                File form = new File(vectorLayer.getPath(), FILE_FORM_SECOND_PREFIX + formPrefix+ FILE_FORM);
                JSONObject metaJson = null;
                if (!form.exists()) {
                    File meta = new File(mPath.getParentFile(),formPrefix +  NGFP_META);
                    if (meta.exists()) {
                        String jsonText = FileUtil.readFromFile(meta);
                        metaJson = new JSONObject(jsonText);
                    }
                } else {
                        String jsonText = FileUtil.readFromFile(form);
                        JSONObject allJson = new JSONObject(jsonText);
                        if (allJson.has("formbuilder_form")){
                            JSONObject formbuilder = allJson.getJSONObject("formbuilder_form");
                            if (formbuilder.has("value")){
                                metaJson = formbuilder.getJSONObject("value");
                            }
                        }
                }

                if (metaJson != null) {
                    //read fields
                    List<Field> fields = NGWUtil.getFieldsFromJson(metaJson.getJSONArray(NGWUtil.NGWKEY_FIELDS));
                    //read geometry type
                    String geomTypeString = metaJson.getString("geometry_type");
                    int geomType = GeoGeometryFactory.typeFromString(geomTypeString);
                    vectorLayer.create(geomType, fields);

                    if (GeoJSONUtil.isGeoJsonHasFeatures(mPath)) {
                        //read SRS -- not need as we will be fill layer with 3857
                        JSONObject srs = metaJson.getJSONObject(NGWUtil.NGWKEY_SRS);
                        int nSRS = srs.getInt(NGWUtil.NGWKEY_ID);
                        vectorLayer.fillFromGeoJson(mPath, nSRS, progressor);
                    }
                } else
                    vectorLayer.createFromGeoJson(mPath, progressor); // should never get there
            } catch (IOException | JSONException | SQLiteException | NGException | ClassCastException e) {
                e.printStackTrace();
                setError(e.getLocalizedMessage(), progressor);
                notifyError(mProgressMessage);
                return false;
            }

            if (mDeletePath)
                FileUtil.deleteRecursive(mPath);

            return true;
        }
    }

    private class LocalTMSFillTask extends LayerFillTask{
        boolean mIsNgrc;
        String mAccount ;

        LocalTMSFillTask(Intent intent) {
            super(intent);
            mLayer = new LocalTMSLayerUI(mLayerGroup.getContext(), mLayerPath);
            mIsNgrc = !intent.getExtras().containsKey(KEY_TMS_TYPE);
            isGeoTiff = intent.getExtras().getBoolean(KEY_IS_GEOTIFF);
            isDirectMBtilesLoad = intent.getExtras().getBoolean(KEY_IS_MBTILES_DIRECT_OPEN, false);
            ((LocalTMSLayerUI) mLayer).setCacheSizeMultiply(intent.getExtras().getInt(KEY_TMS_CACHE));
            mAccount = intent.getExtras().getString(KEY_ACCOUNT, "");

            if (isGeoTiff){
                ((LocalTMSLayerUI) mLayer).setTMSType(intent.getExtras().getInt(KEY_TMS_TYPE));
            } else if (!mIsNgrc) { // it's zip
                ((LocalTMSLayerUI) mLayer).setTMSType(intent.getExtras().getInt(KEY_TMS_TYPE));
                initLayer();
            } else
                mLayerName = mUri.getLastPathSegment();
        }

        @Override
        public boolean execute(IProgressor progressor) {
            try {
                TMSLayer tmsLayer = (TMSLayer) mLayer;
                if (null == tmsLayer)
                    return false;


                if (tmsLayer.getTMSType() == TMSTYPE_GEOTIFF){
                    return downloadGeoTiff(mUri, progressor, tmsLayer);

                } else {
                    if (tmsLayer.getTMSType() == TMSTYPE_MBTILES_RASTER) {
                        tmsLayer.fillFromMBTiles(mUri, progressor, isDirectMBtilesLoad);
                        return true;
                    }

                    if (mIsNgrc)
                        tmsLayer.fillFromNgrc(mUri, progressor);
                    else
                        tmsLayer.fillFromZip(mUri, progressor);
                }
            } catch (IOException | NGException | RuntimeException e) {
                e.printStackTrace();
                setError(e.getLocalizedMessage(), progressor);
                notifyError(mProgressMessage);
                return false;
            }

            return true;
        }

        @Override
        public String getDescription() {
            return mIsNgrc ? mLayerName : super.getDescription();
        }

        public boolean downloadGeoTiff(Uri mUri, IProgressor progressor, TMSLayer tmsLayer){

            InputStream inputStream;
            String url = mUri.toString();
            int fileSize = 0;
            long fileSizeReal = 0;
            File outputFile = null;
            long downloadedBytes = 0;
            boolean resumeDownload = false;
            try {
                if (NetworkUtil.isValidUri(url)) {

                    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();

                    outputFile = new File(mLayerPath, FILE_GEO_TIFF);

                    // resume interrupted download:
                    resumeDownload = sGeoTiffResumeReady
                            && sGeoTiffFilePath != null
                            && sGeoTiffFilePath.equals(outputFile.getAbsolutePath())
                            && sGeoTiffDownloadedBytes > 0;
                    if (resumeDownload) {
                        //skip part of downloaded data
                        downloadedBytes = sGeoTiffDownloadedBytes;
                        connection.setRequestProperty("Range", "bytes=" + downloadedBytes + "-");
                    }


                    if (connection.getResponseCode() == HttpURLConnection.HTTP_MOVED_PERM && mUri.getScheme().equals("http")) {
                        url = url.replace("http", "https");
                        configureSSLdefault();
                        connection = (HttpsURLConnection) new URL(url).openConnection();
                    } else {
                        connection = (HttpURLConnection) new URL(url).openConnection();
                    }
                    connection.setRequestProperty("User-Agent", getUserAgent(Constants.MAPLIB_USER_AGENT_PART));
                    connection.setRequestProperty("connection", "keep-alive");
                    try {
                        AccountUtil.AccountData accountData = AccountUtil.getAccountData(getApplicationContext(), mAccount);
                        String basicAuth = NetworkUtil.getHTTPBaseAuth(accountData.login, accountData.password);
                        if (null != basicAuth)
                            connection.setRequestProperty("Authorization", basicAuth);
                    } catch (IllegalStateException e) {
                        e.printStackTrace();
                        setError(e.getLocalizedMessage(), progressor);
                        notifyError(mProgressMessage);
                        return false;
                    }

                    fileSizeReal = connection.getContentLengthLong(); // download control
                    fileSize = (int) fileSizeReal / 1000; // for progress
                    inputStream = connection.getInputStream();
                } else
                    inputStream = getContentResolver().openInputStream(mUri);

                if (inputStream != null) {
                    byte[] buffer = new byte[Constants.IO_BUFFER_SIZE];
                    progressor.setMax(fileSize);
                    progressor.setMessage(getString(com.nextgis.maplib.R.string.message_loading));

                        if (!mLayerPath.exists() && !mLayerPath.mkdirs()) {
                            throw new IOException("Cannot create directory: " + mLayerPath.getAbsolutePath());
                        }

                        // append to partially downloaded file on resume
                        FileOutputStream output = resumeDownload
                                ? new FileOutputStream(outputFile, true)
                                : new FileOutputStream(outputFile);
                        byte[] buffer1 = new byte[Constants.IO_BUFFER_SIZE];
                        int bytesRead;

                        while ((bytesRead = inputStream.read(buffer1)) != -1 && sGeoTiffDownloadedBytes < fileSizeReal) {
                            try {Thread.sleep(100);} catch (Exception ex) {}
                            output.write(buffer1, 0, bytesRead);
                            downloadedBytes += bytesRead;
                            // keep download progress in static variable for resume
                            sGeoTiffDownloadedBytes = downloadedBytes;
                            progressor.setValue((int) (downloadedBytes / 1000));

                            int percentage = (int) (((double)downloadedBytes / fileSizeReal  * 100f));
                            Log.e("TTF", percentage + " %");

//                            if (percentage > 80)
//                                throw new IOException("xxx exx");

                            if (progressor.isCanceled()){
                                inputStream.close();
                                resetGeoTiffResume();
                                tmsLayer.delete(false);
                                return false;
                            }
                        }
                        inputStream.close();
                        Bundle bundle = new Bundle();
                        bundle.putSerializable(KEY_LAYER_PATH, mLayerPath);
                        bundle.putString(KEY_NAME, mLayerName);
                        bundle.putBoolean(KEY_WRITE_PERM, isWritePerm);
//                    File dataFile = null;
//                    dataFile = new File(mLayerPath, FILE_GEO_TIFF);
                }
                // download finished: clear resume state
                resetGeoTiffResume();
                tmsLayer.setName(mLayerName);
                tmsLayer.setVisible(true);
                tmsLayer.save();
                return true;
            } catch (Exception ex) {
                Log.e(TAG, ex.getMessage());
                HyperLog.e(TAG, "download tiff fail with: " + ex.getMessage());
                // download interrupted: save progress, file path and layer dir for resume download
                if (outputFile != null && downloadedBytes > 0) {
                    sGeoTiffFilePath = outputFile.getAbsolutePath();
                    // keep the layer dir path so retry continues with the same layer folder
                    sGeoTiffLayerDirPath = mLayerPath.getAbsolutePath();
                    sGeoTiffResumeReady = true;
                }
                setError(ex.getLocalizedMessage(), progressor);
                return false;
            }
        }
    }


    private class NGWVectorLayerFillTask extends LayerFillTask{
        private ArrayList<String> mLookupIds = new ArrayList<>();
        private boolean mShowSyncDialog;


        NGWVectorLayerFillTask(Intent intent) {
            super(intent);
            isPointz = false;
            mLayer = new NGWVectorLayerUI(mLayerGroup.getContext(), mLayerPath);
            ((NGWVectorLayerUI) mLayer).setRemoteId(intent.getExtras().getLong(KEY_REMOTE_ID));

            boolean isWritePerm = intent.getExtras().getBoolean(KEY_WRITE_PERM, true);

            if  (isWritePerm == false) {
                // no write perm - we should turn off editing and sync to server
                ((NGWVectorLayerUI) mLayer).setIsEditable(isWritePerm);
                ((NGWVectorLayerUI)mLayer).setSyncDirection(2);
                mLayer.save();
            }

            ((NGWVectorLayerUI) mLayer).setAccountName(intent.getExtras().getString(KEY_ACCOUNT));
            initLayer();

            if (intent.getExtras().containsKey(KEY_LOOKUP_ID))
                mLookupIds = intent.getExtras().getStringArrayList(KEY_LOOKUP_ID);

            mShowSyncDialog = intent.getExtras().getBoolean(KEY_SYNC, true);

            for (int i = 0; i < mLayerGroup.getLayerCount(); i++) {
                if (mLayerGroup.getLayer(i) instanceof NGWLookupTable) {
                    NGWLookupTable table = (NGWLookupTable) mLayerGroup.getLayer(i);
                    String id = table.getRemoteId() + "";
                    if (table.getAccountName().equals(intent.getExtras().getString(KEY_ACCOUNT)) && mLookupIds.contains(id))
                        mLookupIds.remove(id);
                }
            }
        }

        @Override
        public boolean execute(IProgressor progressor) {
            try {
                NGWVectorLayer ngwVectorLayer = (NGWVectorLayer) mLayer;
                if (null == ngwVectorLayer)
                    return false;

                for (String id : mLookupIds) {
                    NGWLookupTable table = new NGWLookupTable(mLayer.getContext(), mLayerGroup.createLayerStorage());
                    table.setAccountName(((NGWVectorLayer) mLayer).getAccountName());
                    table.setRemoteId(Long.parseLong(id));
                    table.setSyncType(Constants.SYNC_ALL);
                    table.setName(getText(R.string.layer_lookuptable) + " #" + id);
                    table.fillFromNGW(null);
                    mLayerGroup.addLayer(table);
                }

                ngwVectorLayer.createFromNGW(progressor);
            } catch (JSONException | IOException | SQLiteException | NGException |
                     ClassCastException e) {
                String error = e.getLocalizedMessage();
                if (e instanceof JSONException && e.getMessage().equals("No value for fields")){
                    error = getResources().getString(com.nextgis.maplib.R.string.error_forbidden);
                }
                if ("POINTZ".equals(e.getMessage())){
                    error = getBaseContext().getString(R.string.pointz_alert);
                    isPointz = true;
                }

                setError(error, progressor);
                if ("POINTZ".equals(e.getMessage())){
//                    Intent msg = new Intent(MESSAGE_ALERT_INTENT);
//                    msg.putExtra(MESSAGE_EXTRA,getBaseContext().getString(R.string.pointz_alert));
//                    msg.putExtra(MESSAGE_TITLE_EXTRA,getBaseContext().getString(R.string.pointz_alert_title));
//                    msg.setPackage(getPackageName());
//                    getBaseContext().sendBroadcast(msg);
                } else notifyError(mProgressMessage);
                return false;
            }
            return true;
        }

        boolean showSyncDialog() {
            return mShowSyncDialog;
        }

        String getAccountName() {
            return ((NGWVectorLayerUI) mLayer).getAccountName();
        }
    }
}
