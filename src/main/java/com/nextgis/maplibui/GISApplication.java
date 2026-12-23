/*
 * Project:  NextGIS Mobile
 * Purpose:  Mobile GIS for Android.
 * Author:   Dmitry Baryshnikov (aka Bishop), bishop.dev@gmail.com
 * Author:   Stanislav Petriakov, becomeglory@gmail.com
 * *****************************************************************************
 * Copyright (c) 2012-2017 NextGIS, info@nextgis.com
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

package com.nextgis.maplibui;

import static android.widget.Toast.LENGTH_LONG;

import android.Manifest;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerCallback;
import android.accounts.AccountManagerFuture;
import android.accounts.AuthenticatorException;
import android.accounts.OperationCanceledException;
import android.app.Application;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.PeriodicSync;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.location.Location;
import android.os.Bundle;
import android.os.Handler;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import com.hypertrack.hyperlog.HyperLog;
import com.nextgis.maplib.api.IGISApplication;
import com.nextgis.maplib.location.GpsEventSource;
import com.nextgis.maplib.map.LayerFactory;
import com.nextgis.maplib.map.MLP.AuthInterceptorNG;
import com.nextgis.maplib.map.MapBase;
import com.nextgis.maplib.map.MapDrawable;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplib.util.PermissionUtil;
import com.nextgis.maplib.util.SettingsConstants;
import com.nextgis.maplibui.mapui.LayerFactoryUI;
import com.nextgis.maplibui.mapui.SyncAccountWorker;
import com.nextgis.maplibui.util.ConstantsUI;
import com.nextgis.maplibui.util.ControlHelper;
import com.nextgis.maplibui.util.HyperLogCrashHandler;
import com.nextgis.maplibui.util.NotificationHelper;
import com.nextgis.maplibui.util.SettingsConstantsUI;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

import static com.nextgis.maplib.util.AccountUtil.getSyncPeriodForAccount;
import static com.nextgis.maplib.util.AccountUtil.saveSyncPeriodForAccount;
import static com.nextgis.maplib.util.Constants.DEFAULT_SYNC_PERIOD;
import static com.nextgis.maplib.util.Constants.MAP_EXT;
import static com.nextgis.maplib.util.Constants.MESSAGE_ALERT_INTENT;
import static com.nextgis.maplib.util.Constants.MESSAGE_EXTRA;
import static com.nextgis.maplib.util.Constants.MESSAGE_TITLE_EXTRA;
import static com.nextgis.maplib.util.Constants.TAG;
import static com.nextgis.maplib.util.SettingsConstants.KEY_PREF_DARK;
import static com.nextgis.maplib.util.SettingsConstants.KEY_PREF_LIGHT;
import static com.nextgis.maplib.util.SettingsConstants.KEY_PREF_MAP;
import static com.nextgis.maplib.util.SettingsConstants.KEY_PREF_NEUTRAL;
import static com.nextgis.maplibui.fragment.NGWSettingsFragment.isAccountAutoSyncEnabled;
import static com.nextgis.maplibui.util.NotificationHelper.createBuilder;
import static com.nextgis.maplibui.util.SettingsConstantsUI.KEY_PREF_GPU_TYPE;
import static com.nextgis.maplibui.util.SettingsConstantsUI.KEY_PREF_SYNC_PERIOD;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.work.Configuration;
import androidx.work.WorkManager;

import org.maplibre.android.MapLibre;
import org.maplibre.android.MapStrictMode;
import org.maplibre.android.RenderingEngine;
import org.maplibre.android.WellKnownTileServer;

//import leakcanary.LeakCanary;
//import shark.AndroidReferenceMatchers;
//import shark.ReferenceMatcher;


/**
 * This is a base application class. Each application should inherited their base application from
 * this class.
 *
 * The main application class stored some singleton objects.
 *
 * @author Dmitry Baryshnikov (aka Bishop), bishop.dev@gmail.com
 */
public abstract class GISApplication extends Application
        implements IGISApplication {

    static private IGISApplication instance;

    static public boolean needUpdateBackground = false;

    static public IGISApplication getInstance(){
        return instance;
    }

    private Handler handler = new Handler();

    private Runnable offlineRunnable = null;
    protected MapDrawable mMap;
    protected GpsEventSource mGpsEventSource;
    protected SharedPreferences mSharedPreferences;
    protected AccountManager mAccountManager;
    boolean isTrackInProgress  = false;


    Integer savedLayerId = null;
    Long savedFeatureId = null;


    boolean isStylingInProgress  = false;

    String account = null;
    String errorMessage = null;
    int errorCode = 0;

    List<Integer> layersToRefresh = new ArrayList<>();

    static final AuthInterceptorNG interceptorNG = new AuthInterceptorNG();

    public boolean getIsTrackInProgress(){
        return isTrackInProgress;
    }

    public void setIsTrackInProgress(final boolean isTrackInProgress){
        this.isTrackInProgress = isTrackInProgress;
    }

    @Override
    public void onCreate()
    {
        super.onCreate();
        instance = this;


        HyperLog.initialize(this);

        Thread.setDefaultUncaughtExceptionHandler(
                new HyperLogCrashHandler()
        );

        mGpsEventSource = new GpsEventSource(this);
        mSharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);

        try {
            getMap();
        } catch (Exception ex){
            // check for sd card removed
            SharedPreferences mSharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
            File defaultPath = getExternalFilesDir(SettingsConstants.KEY_PREF_MAP);
            if (defaultPath == null) {
                defaultPath = new File(getFilesDir(), SettingsConstants.KEY_PREF_MAP);
            }
            String mapPath = mSharedPreferences.getString(SettingsConstants.KEY_PREF_MAP_PATH, defaultPath.getPath());

            int warning = R.string.map_load_exception_warning;
            if (! mapPath.contains(defaultPath.getAbsolutePath())) {
                //exeption and not default path - seems sdcard removed or changed  check it

                File[] files = ContextCompat.getExternalFilesDirs(this, null);
                boolean defaultPathExists = false;

                for (File file : files){
                    if (file != null) {
                        String path = file.getAbsolutePath();
                        if (mapPath.contains(path))
                            defaultPathExists = true;
                    }
                }


                if (!defaultPathExists)
                    warning = R.string.map_load_exception_warning;
            }

            final String finalWarning = getResources().getString(warning);
            new Handler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    Intent msg = new Intent(MESSAGE_ALERT_INTENT);
                    msg.putExtra(MESSAGE_EXTRA, finalWarning);
                    msg.putExtra(MESSAGE_TITLE_EXTRA, getResources().getString(R.string.map_load_exception_title));
                    msg.setPackage(getPackageName());
                    sendBroadcast(msg);
                }
            },1000);
        }

        boolean mIsDarkTheme = ControlHelper.isDarkTheme(this);
        setTheme(getThemeId(mIsDarkTheme));

        if (mSharedPreferences.getBoolean(SettingsConstantsUI.KEY_PREF_APP_FIRST_RUN, true)) {
            onFirstRun();
            SharedPreferences.Editor edit = mSharedPreferences.edit();
            edit.putBoolean(SettingsConstantsUI.KEY_PREF_APP_FIRST_RUN, false);
            edit.commit();
        }

        //turn on periodic sync. Can be set for each layer individually, but this is simpler
//        if (mSharedPreferences.getBoolean(KEY_PREF_SYNC_PERIODICALLY, true)) {
//            String value = mSharedPreferences.getString(KEY_PREF_SYNC_PERIOD, DEFAULT_SYNC_PERIOD + ""); //1 hour
//            long period = Long.parseLong(value);
//
//            Bundle params = new Bundle();
//            params.putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, false);
//            params.putBoolean(ContentResolver.SYNC_EXTRAS_DO_NOT_RETRY, false);
//            params.putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, false);
//
//            SyncAdapter.setSyncPeriod(this, params, period);
//        }
        new Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                resetSyncTime(null);
            }
        }, 2000);

        try {
            WorkManager.getInstance(this);
        } catch (IllegalStateException e) {
            Configuration config = new Configuration.Builder()
                    .setMinimumLoggingLevel(android.util.Log.INFO)
                    .build();
            WorkManager.initialize(this, config);
        }

        initializeMapbox();
    }

    private void initializeMapbox() {

        RenderingEngine.Type rType = RenderingEngine.Type.VULKAN;
        try{
            mSharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
            String renderType = mSharedPreferences.getString(KEY_PREF_GPU_TYPE, "0");
            rType = renderType.equals("1") ? RenderingEngine.Type.OPENGL : RenderingEngine.Type.VULKAN ;
        } catch (Exception ex){
            Toast.makeText(this, ex.getMessage(), LENGTH_LONG).show();
        }

        MapLibre.getInstance(this, "sjdkfhjkdshfkjhsdkjf",
                WellKnownTileServer.MapTiler,
                rType);

        //TileLoadingMeasurementUtils.setUpTileLoadingMeasurement();
        MapStrictMode.setStrictModeEnabled(true);

        RenderingEngine.Type type =
                RenderingEngine.getCurrentType();
//        Log.e("MAPLIBRE", type.toString());

    }

    protected int getThemeId(boolean isDark){
        if(isDark)
            return R.style.Theme_NextGIS_AppCompat_Dark;
        else
            return R.style.Theme_NextGIS_AppCompat_Light;
    }

    public void resetMap(){
        if (null != mMap) {
            mMap = null;
            getMap();
        }
    }

//    public void closeMapObj(){
//        mMap = null;
//    }

    @Override
    public MapBase getMap()
    {
        Log.d("MMAAPP", "getMap" );
        if (null != mMap) {
            Log.d("MMAAPP", "getMap null != mMap" );
            return mMap;
        }

        mSharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        File defaultPath = getExternalFilesDir(KEY_PREF_MAP);
        if (defaultPath == null) {
            defaultPath = new File(getFilesDir(), KEY_PREF_MAP);
        }

        String mapPath = mSharedPreferences.getString(SettingsConstants.KEY_PREF_MAP_PATH, defaultPath.getPath());
        String mapName = mSharedPreferences.getString(SettingsConstantsUI.KEY_PREF_MAP_NAME, "default");

        File mapFullPath = new File(mapPath, mapName + MAP_EXT);

        final Bitmap bkBitmap = getMapBackground();
        mMap = new MapDrawable(bkBitmap, this, mapFullPath, getLayerFactory());
        Log.d("WWALK", "getMap mMap created");
        mMap.setName(mapName);
        mMap.load();

        checkTracksLayerExist();

        return mMap;
    }

    public Bitmap getMapBackground() {
        int backgroundResId;
        switch (mSharedPreferences.getString(SettingsConstantsUI.KEY_PREF_MAP_BG, KEY_PREF_NEUTRAL)) {
            case KEY_PREF_LIGHT:
                backgroundResId = com.nextgis.maplibui.R.drawable.bk_tile_light;
                break;
            case KEY_PREF_DARK:
                backgroundResId = com.nextgis.maplibui.R.drawable.bk_tile_dark;
                break;
            default:
                backgroundResId = com.nextgis.maplibui.R.drawable.bk_tile;
                break;
        }

        return BitmapFactory.decodeResource(getResources(), backgroundResId);
    }

    @Override
    public Account getAccount(String accountName)
    {
        if(!PermissionUtil.hasPermission(this, Manifest.permission.GET_ACCOUNTS)){
            return null;
        }

        if (!isAccountManagerValid()) {
            return null;
        }
        try {
            for (Account account : mAccountManager.getAccountsByType(getAccountsType())) {
                if (account == null) {
                    continue;
                }
                Log.d(Constants.TAG, "getAccount check account: " + account.toString());
                if (account.name.equals(accountName)) {
                    return account;
                }
            }
        }
        catch (SecurityException e){
            HyperLog.v(Constants.TAG, "getAccount exception: " + e.getMessage());
            e.printStackTrace();
        }
        return null;
    }

    @Override
    public AccountManagerFuture<Boolean> removeAccount(Account account) {
        AccountManagerFuture<Boolean> bool = new AccountManagerFuture<Boolean>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return false;
            }

            @Override
            public Boolean getResult() throws OperationCanceledException, IOException, AuthenticatorException {
                return null;
            }

            @Override
            public Boolean getResult(long timeout, TimeUnit unit) throws OperationCanceledException, IOException, AuthenticatorException {
                return null;
            }
        };

        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_MANAGE_ACCOUNTS)){
            return bool;
        }

        if (!isAccountManagerValid())
            return bool;

        try {
            return mAccountManager.removeAccount(account, null, new Handler());
        } catch (SecurityException e) {
            e.printStackTrace();
        }
        return bool;
    }

    @Override
    public AccountManagerFuture<Boolean> removeAccount(Account account, AccountManagerCallback<Boolean> callback) {
        AccountManagerFuture<Boolean> bool = new AccountManagerFuture<Boolean>() {
            @Override
            public boolean cancel(boolean mayInterruptIfRunning) {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return false;
            }

            @Override
            public Boolean getResult() throws OperationCanceledException, IOException, AuthenticatorException {
                return null;
            }

            @Override
            public Boolean getResult(long timeout, TimeUnit unit) throws OperationCanceledException, IOException, AuthenticatorException {
                return null;
            }
        };

        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_MANAGE_ACCOUNTS)){
            return bool;
        }

        if (!isAccountManagerValid())
            return bool;

        try {
            return mAccountManager.removeAccount(account, callback, new Handler());
        } catch (SecurityException e) {
            e.printStackTrace();
        }
        return bool;
    }

    @Override
    public String getAccountUrl(Account account) {
        return getAccountUserData(account, "url").toLowerCase();
    }


    @Override
    public String getAccountLogin(Account account) {
        return getAccountUserData(account, "login");
    }

    @Override
    public String getAccountPassword(Account account)
    {
        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_AUTHENTICATE_ACCOUNTS)){
            return "";
        }

        if (!isAccountManagerValid())
            return "";

        try {
            return mAccountManager.getPassword(account);
        } catch (SecurityException e) {
            e.printStackTrace();
            return "";
        }
    }


    @Override
    public GpsEventSource getGpsEventSource()
    {
        return mGpsEventSource;
    }

    /**
     * Executed then application first run. One can create some data here (some layers, etc.).
     */
    protected void onFirstRun()
    {
    }

    @Override
    public boolean addAccount(String name, String url, String login, String password, String token) {
        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_AUTHENTICATE_ACCOUNTS)){
            return false;
        }

        if (!isAccountManagerValid() || TextUtils.isEmpty(url))
            return false;

        final Account account = new Account(name, getAccountsType());

        Bundle userData = new Bundle();
        userData.putString("url", url.trim());
        userData.putString("login", login);

        try {
            boolean accountAdded = mAccountManager.addAccountExplicitly(account, password, userData);
            if (accountAdded)
                mAccountManager.setAuthToken(account, account.type, token);

            return accountAdded;
        }
        catch (SecurityException e){
            e.printStackTrace();
            return false;
        }
    }

    @Override
    public void setPassword(String name, String value) {
        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_AUTHENTICATE_ACCOUNTS)){
            return;
        }

        Account account = getAccount(name);
        if (null != account) {
            mAccountManager.setPassword(account, value);
        }
    }

    @Override
    public void setUserData(String name, String key, String value) {
        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_AUTHENTICATE_ACCOUNTS)){
            return;
        }

        Account account = getAccount(name);
        if (null != account) {
            mAccountManager.setUserData(account, key, value);
        }
    }

    @Override
    public String getAccountUserData(Account account, String key) {
        if(!PermissionUtil.hasPermission(this, ConstantsUI.PERMISSION_AUTHENTICATE_ACCOUNTS)){
            return "";
        }

        if (!isAccountManagerValid())
            return "";

        String result =  null;
        if (account != null)
            result = mAccountManager.getUserData(account, key);
        return result == null ? "" : result;
    }

    protected boolean isAccountManagerValid(){
        if(null == mAccountManager){
            mAccountManager = AccountManager.get(getApplicationContext());
        }
        return null != mAccountManager;
    }

    @Override
    public LayerFactory getLayerFactory()
    {
        return new LayerFactoryUI();
    }

    public Handler getHandler(){
        return handler;
    }
    @Override
    public void stopHandler(){
        if (offlineRunnable != null)
            getHandler().removeCallbacks(offlineRunnable);
    }

    @Override
    public void startRunnable (final Runnable externalRunnable){
        offlineRunnable = externalRunnable;
        getHandler().postDelayed(offlineRunnable, 2000);
    }

    @Override
    public void setError (String account, String errorMessage, int errorCode){
        this.account = account;
        this.errorMessage = errorMessage;
        this.errorCode = errorCode;
    }

    public String getAccountError(){
        return account;
    }

    public String getErrorMessage(){
        return errorMessage;
    }

    public int getErrorCode(){
        return errorCode;
    }

    @Override
    public void reloadLayerByID(int id){
        if (mMap != null)
            mMap.reloadLayerByID(id, null);
    }

    @Override
    public void deleteLayerByID(int id){
        if (mMap != null)
            mMap.deleteLayerByID(id);
    }


    @Override
    public void addLayerByID(int id){
        if (mMap != null)
            mMap.addLayerByID(id);
    }

    @Override
    public AuthInterceptorNG getAuthInterceptor(){
        return interceptorNG;
    };

    @Override
    public void updateAuthPair(String[] authPart){
        interceptorNG.addAuth(authPart);
    };


    @Override
    public boolean getGetingStyleInProgress() {
        return isStylingInProgress;
    }

    @Override
    public void setGetingStyleInProgress(boolean value) {
        isStylingInProgress = value;

    }

    public void deleteFeature(Long selectedFeatureId, int layerdID){
        if (mMap!= null){
            mMap.deleteFeature(selectedFeatureId, layerdID);
        }
    }


    @Override
    public void setLayerToRefresh(int id) {
        synchronized (layersToRefresh){
            layersToRefresh.add(id);
        }
    }

    @Override
    public void removeLayerToRefresh(int id) {
        try {
            synchronized (layersToRefresh) {
                layersToRefresh.removeIf(integer -> id == integer);
            }
        } catch (Exception ex){
            Log.e(TAG, Objects.requireNonNull(ex.getMessage()));
        }
    }

    @Override
    public List<Integer> getlayersToRefresh() {
        try {
            synchronized (layersToRefresh) {
                return new ArrayList<>(layersToRefresh);
            }
        } catch (Exception ex){
            Log.e(TAG, Objects.requireNonNull(ex.getMessage()));
            return new ArrayList<>();
        }
    }


//    public  void setSyncPeriod(final Account account,
//                               long interval,
//                               Bundle bundle, boolean deleteExisting, long ddd){
//        List<PeriodicSync> periodicSyncsList = ContentResolver.getPeriodicSyncs(account, getAuthority());
//        if (deleteExisting)
//            for (PeriodicSync p : periodicSyncsList) {
//                Log.d("SSYNC", "FORDEL Период: " + p.period + " сек, Extras: " + p.extras);
//                Bundle bundleDelete = new Bundle();
//                bundleDelete.putString(KEY_PREF_SYNC_PERIOD, String.valueOf(p.period));
//                ContentResolver.removePeriodicSync(account, getAuthority(), bundleDelete);
//
//                if (p.extras.containsKey("sync_period")){
//                    Bundle bundleDelete2 = new Bundle();
//                    bundleDelete2.putString(KEY_PREF_SYNC_PERIOD, p.extras.getString("sync_period"));
//                    ContentResolver.removePeriodicSync(account, getAuthority(), bundleDelete2);
//                }
//            }
//        ContentResolver.addPeriodicSync(account, getAuthority(), bundle, interval);
//    }

    public static long getAccountSyncTime(Account account, GISApplication application){
        long period = DEFAULT_SYNC_PERIOD;;
        period = getSyncPeriodForAccount(application, account.name, 0);

        if (period == 0) {
            // search sync settings // def if NO
            String prefValue = null;
            List<PeriodicSync> syncs =
                    ContentResolver.getPeriodicSyncs(account, application.getAuthority());
            if (null != syncs && !syncs.isEmpty()) {
                for (PeriodicSync sync : syncs) {
                    Bundle bundle = sync.extras;
                    String value = bundle.getString(KEY_PREF_SYNC_PERIOD);
                    if (value != null) {
                        prefValue = value;
                        break;
                    }
                }
            } else {
                Log.d("SSYNC", "Reset for : " + account.name + " account = NO ITEMS");
            }

            if (prefValue != null){
                try {
                    period = Long.valueOf(prefValue);
                    saveSyncPeriodForAccount(application, account.name, period);
                } catch (Exception Ex){
                }
            }
        }

        if (period == 0){
            period = DEFAULT_SYNC_PERIOD;
        }
        return period;
    }


    public void resetSyncTime(Boolean newValue){

        AccountManager mAccountManager = AccountManager.get(this);
        for (Account account : mAccountManager.getAccountsByType(getAccountsType())) {
            Log.d("SSYNC", "Reset for : " + account.name + " account");

            boolean syncEnabled = isAccountAutoSyncEnabled(this, account, this.getAuthority());
            ContentResolver.setSyncAutomatically(account, getAuthority(), false);


            if (!syncEnabled)
                continue;


            long period = 0;
            period = getSyncPeriodForAccount(this, account.name, 0);

            if (period == 0) {
                // search sync settings // def if NO
                String prefValue = null;
                List<PeriodicSync> syncs = ContentResolver.getPeriodicSyncs(account, getAuthority());
                if (null != syncs && !syncs.isEmpty()) {
                    for (PeriodicSync sync : syncs) {
                        Bundle bundle = sync.extras;
                        String value = bundle.getString(KEY_PREF_SYNC_PERIOD);
                        if (value != null) {
                            Log.d("SSYNC", " prefValue=  : " + prefValue);
                            prefValue = value;
                            break;
                        }
                    }
                } else {
                    Log.d("SSYNC", "Reset for : " + account.name + " account = NO ITEMS");
                }


                for (PeriodicSync sync : syncs) {
                    Log.d("SSYNC", "delete " + sync.toString());
                    ContentResolver.removePeriodicSync(
                            account,
                            getAuthority(),
                            sync.extras );
                }

                if (prefValue != null){
                    try {
                        period = Long.valueOf(prefValue);
                        saveSyncPeriodForAccount(this, account.name, period);
                    } catch (Exception Ex){
                    }
                }
            }

            if (period == 0){
                period = DEFAULT_SYNC_PERIOD;
                saveSyncPeriodForAccount(this, account.name, period);
            }

            SyncAccountWorker.schedulePeriodic(this, account.name, period, newValue);

//            Log.d("SSYNC", "add again " + prefValue);
//            Bundle bundle = new Bundle();
//            bundle.putString(KEY_PREF_SYNC_PERIOD, prefValue);
//            long interval = Long.parseLong(prefValue);
//            setSyncPeriod(account, interval, bundle, false);




        }
    }

    @Override
    public void updateLocation(Location location) {
        if (mGpsEventSource != null)
            mGpsEventSource.setLastLocationFromTracker(location);
    }

    @Override
    public void saveSelectionObj(int layerId, long featureId){
        savedLayerId = layerId;
        savedFeatureId = featureId;
    }

    @Override
    public long[] loadSelection(){
        int size = (savedLayerId != null && savedFeatureId != null) ? 2 : 0;
        long result[] = new long[size];
        if (size == 2){
            result[0] = savedLayerId;
            result[1] = savedFeatureId;
        }
        return result;
    }

    @Override
    public void clearSavedSelection(){
        savedFeatureId = null;
        savedLayerId = null;
    }
}
