/*
 * Project:  NextGIS Mobile
 * Purpose:  Mobile GIS for Android.
 * Author:   Stanislav Petriakov, becomeglory@gmail.com
 * *****************************************************************************
 * Copyright (c) 2016-2019, 2021 NextGIS, info@nextgis.com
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

package com.nextgis.maplibui.activity;

import android.accounts.AccountManager;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Bundle;
import androidx.appcompat.widget.Toolbar;
import android.text.Editable;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Toast;

import com.hypertrack.hyperlog.HyperLog;
import com.nextgis.maplib.api.IGISApplication;
import com.nextgis.maplib.api.ILayer;
import com.nextgis.maplib.api.INGWLayer;
import com.nextgis.maplib.datasource.ngw.Connection;
import com.nextgis.maplib.datasource.ngw.Connections;
import com.nextgis.maplib.datasource.ngw.INGWResource;
import com.nextgis.maplib.datasource.ngw.LayerWithStyles;
import com.nextgis.maplib.datasource.ngw.Resource;
import com.nextgis.maplib.datasource.ngw.ResourceGroup;
import com.nextgis.maplib.datasource.ngw.WebMap;
import com.nextgis.maplib.map.LayerGroup;
import com.nextgis.maplib.map.MapBase;
import com.nextgis.maplib.map.MapContentProviderHelper;
import com.nextgis.maplib.map.MapDrawable;
import com.nextgis.maplib.map.NGWRasterLayer;
import com.nextgis.maplib.map.VectorLayer;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplib.util.GeoConstants;
import com.nextgis.maplib.util.NGWUtil;
import com.nextgis.maplibui.GISApplication;
import com.nextgis.maplibui.R;
import com.nextgis.maplibui.dialog.NGWResourcesListAdapter;
import com.nextgis.maplibui.fragment.LayerFillProgressDialogFragment;
import com.nextgis.maplibui.mapui.NGWRasterLayerUI;
import com.nextgis.maplibui.mapui.NGWWebMapLayerUI;
import com.nextgis.maplibui.service.LayerFillService;
import com.nextgis.maplibui.util.CheckState;
import com.nextgis.maplibui.util.NGWCreateNewResourceTask;

import java.lang.ref.WeakReference;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.nextgis.maplib.datasource.ngw.Connection.NGWResourceTypeVectorLayer;
import static com.nextgis.maplib.util.Constants.NOT_FOUND;
import static com.nextgis.maplib.util.Constants.TAG;
import static com.nextgis.maplib.util.GeoConstants.TMSTYPE_GEOTIFF;
import static com.nextgis.maplib.util.GeoConstants.TMSTYPE_MBTILES_RASTER;
import static com.nextgis.maplib.util.GeoConstants.TMSTYPE_OSM;
import static com.nextgis.maplib.util.NGWUtil.hasWritePerm;
import static com.nextgis.maplibui.service.LayerFillService.TMS_LAYER;

public class SelectNGWResourceActivity extends NGActivity implements View.OnClickListener {
    public final static int TYPE_ADD = 10;
    public final static int TYPE_SELECT = 11;

    public final static String KEY_CONNECTIONS = "connections";
    public final static String KEY_RESOURCE_ID = "resource_id";
    public final static String KEY_MASK        = "mask";
    public final static String KEY_TASK        = "type";
    public final static String KEY_GROUP_ID    = "group_id";
    public final static String KEY_PUSH_ID     = "local_id";
    protected final static String KEY_STATES   = "states";
    public final static String KEY_SKIPSUBLOAD = "skipsubload";

    protected VectorLayer mLayer;
    protected LayerGroup mGroupLayer;
    protected NGWResourcesListAdapter mListAdapter;
//    protected AccountManager mAccountManager;
//    protected WeakReference<IGISApplication> mApp;

    protected Toolbar mToolbar;
    protected Button mButton;

    protected int mTypeMask, mTask, mPushId;
    boolean skipSubLoad = false;

    private AlertDialog mNewGroupDialog;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_resources);
        setToolbar(R.id.main_toolbar);

//        mApp = new WeakReference<>((IGISApplication) getApplication());
//        mAccountManager = AccountManager.get(this);
        Log.d(TAG, "SelectNGWActivity: AccountManager.get(" + this + ")");

        mToolbar = findViewById(R.id.main_toolbar);
        mButton = findViewById(R.id.button1);

        mButton.setOnClickListener(this);
        mButton.setEnabled(false);


        mListAdapter = new NGWResourcesListAdapter(this);
        mListAdapter.setShowAccounts(false);
        ListView dialogListView = findViewById(R.id.listView);
        dialogListView.setAdapter(mListAdapter);
        dialogListView.setOnItemClickListener(mListAdapter);
        LinearLayout pathView = findViewById(R.id.path);
        mListAdapter.setPathLayout(pathView);

        if (mTask == TYPE_ADD) {
            mTypeMask = Connection.NGWResourceTypePostgisLayer |
                    NGWResourceTypeVectorLayer | Connection.NGWResourceTypeRasterLayer |
                    Connection.NGWResourceTypeWMSClient | Connection.NGWResourceTypeWebMap
                    //| Connection.NGWResourceTypeCollector
            ;
        } else {
            mTypeMask = Connection.NGWResourceTypeResourceGroup | Connection.NGWResourceTypePostgisLayer |
                    NGWResourceTypeVectorLayer | Connection.NGWResourceTypeRasterLayer |
                    Connection.NGWResourceTypeWMSClient | Connection.NGWResourceTypeWebMap
                    //| Connection.NGWResourceTypeCollector
            ;
        }

        int id = mPushId = NOT_FOUND;
        Bundle bundle = savedInstanceState;
        if (null == savedInstanceState)
            if (getIntent() != null)
                bundle = getIntent().getExtras();

        if (bundle != null) {
            skipSubLoad =   bundle.getBoolean(KEY_SKIPSUBLOAD, false);
            mTask = bundle.getInt(KEY_TASK);
            id = bundle.getInt(KEY_GROUP_ID, id);
            mPushId = bundle.getInt(KEY_PUSH_ID, mPushId);
            mTypeMask = bundle.getInt(KEY_MASK, mTypeMask);
            mListAdapter.setConnections((Connections) bundle.getParcelable(KEY_CONNECTIONS), skipSubLoad);
            mListAdapter.setCurrentResourceId(bundle.getInt(KEY_RESOURCE_ID));

            ArrayList<CheckState> states = bundle.getParcelableArrayList(KEY_STATES);
            if (states == null)
                states = new ArrayList<>();
            mListAdapter.setCheckState(states);
        }

        MapBase map = MapBase.getInstance();
        if (null != map) {
            ILayer layer = map.getLayerById(id);
            if (layer instanceof LayerGroup)
                mGroupLayer = (LayerGroup) layer;

            layer = map.getLayerById(mPushId);
            if (layer instanceof VectorLayer && mPushId != NOT_FOUND)
                mLayer = (VectorLayer) layer;
        }

        mListAdapter.setShowCheckboxes(mTask == TYPE_ADD);
        mListAdapter.setTypeMask(mTypeMask);
        String instance = getConnection().getName();
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(mTask == TYPE_ADD ? R.string.import_ : R.string.export);
            getSupportActionBar().setSubtitle(instance);
        }
    }

    @Override
    public void onBackPressed() {
        if (!mListAdapter.isAccountsDisabled())
            mListAdapter.goUp();
        else
            super.onBackPressed();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.ngw_resource, menu);
        return true;
    }

    public void enableButton(){
        if (mButton != null) {
            mButton.setEnabled(true);
            mButton.setBackground(getDrawable(R.drawable.dark_button));
        }
    }

    public void disableButton(){
        if (mButton != null) {
            mButton.setEnabled(false);
            mButton.setBackground(getDrawable(R.drawable.grey_button));
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int i = item.getItemId();
        if (i == R.id.menu_new_group) {
            View view = View.inflate(this, R.layout.dialog_edittext, null);
            final EditText editText = view.findViewById(R.id.edit1);
            final AlertDialog.Builder builder = new AlertDialog.Builder(this);
            builder.setTitle(R.string.new_group_name).setView(view)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.ok, null);

            mNewGroupDialog = builder.show();
            mNewGroupDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final Editable text = editText.getText();
                    if (text.length() < 1) {
                        Toast.makeText(v.getContext(), R.string.field_not_filled, Toast.LENGTH_SHORT).show();
                        return;
                    }

                    long id = getRemoteResourceId();
                    final Connection connection = getConnection();
                    if (connection != null && id != NOT_FOUND) {
                        new NGWCreateNewResourceTask(getApplicationContext(), connection, id, skipSubLoad).setName(text.toString()).
                                executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
                        mListAdapter.refresh();
                    }

                    mNewGroupDialog.dismiss();
                }
            });
            return true;
        } else {
            return super.onOptionsItemSelected(item);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);

        outState.putInt(KEY_TASK, mTask);
        outState.putInt(KEY_MASK, mTypeMask);

        if (null != mGroupLayer)
            outState.putInt(KEY_GROUP_ID, mGroupLayer.getId());

        if(null != mListAdapter) {
            outState.putInt(KEY_RESOURCE_ID, mListAdapter.getCurrentResourceId());
            outState.putParcelable(KEY_CONNECTIONS, mListAdapter.getConnections());
            outState.putParcelableArrayList(KEY_STATES, (ArrayList<? extends android.os.Parcelable>) mListAdapter.getCheckState());
        }
    }

    public boolean createLayers() {
        if (mGroupLayer == null)
            return false;

        List<CheckState> checkStates = mListAdapter.getCheckState();
        if (checkStates.size() == 0) {
            Toast.makeText(this, R.string.nothing_selected, Toast.LENGTH_SHORT).show();
            return false;
        }

        final Connections connections = mListAdapter.getConnections();
        for (CheckState checkState : checkStates) {

            INGWResource resource = connections.getResourceById(checkState.getId());
            // check simple raster

            if (resource.getType() == Connection.NGWResourceTypeRasterLayer  &&
                    checkState.isCheckState2()){

                LayerWithStyles layer = (LayerWithStyles) resource;
                // get first style
                Connection connection = layer.getConnection();
                    // geoTiff offline
//                if (layer.getStyles().isEmpty() && layer.getRemoteId() >-1)
//                    layer.addValueToStyle(layer.getRemoteId(), layer.getName(), false);


                // geoTIFF
                // create tiles url
                String layerURL = ((LayerWithStyles) resource).getResourceUrl() + "/download";

                if (layerURL == null) {
                    Toast.makeText(this, getString(com.nextgis.maplib.R.string.error_layer_create), Toast.LENGTH_SHORT).show();
                    return false;
                }

                try {
                    // startCreate GEOTIFF layer
                    Intent intent = new Intent(this, LayerFillService.class);
                    intent.setAction(LayerFillService.ACTION_ADD_TASK);
                    intent.putExtra(LayerFillService.KEY_URI, Uri.parse(layerURL) );
                    intent.putExtra(LayerFillService.KEY_NAME, layer.getName() + "_offline");
                    intent.putExtra(LayerFillService.KEY_INPUT_TYPE, TMS_LAYER);
                    intent.putExtra(LayerFillService.KEY_IS_GEOTIFF, true);
                    intent.putExtra(LayerFillService.KEY_LAYER_GROUP_ID,
                            ((MapDrawable) ((GISApplication) getApplicationContext()).getMap()).getId());
                    intent.putExtra(LayerFillService.KEY_TMS_TYPE, TMSTYPE_GEOTIFF);
                    intent.putExtra(LayerFillService.KEY_ACCOUNT, connection.getName());
                    LayerFillProgressDialogFragment.startFill(intent);
                }catch (Exception ex) {
                    Log.e(TAG, ex.toString());
                    HyperLog.v(Constants.TAG, ex.toString());
                }
            }

            //RASTER OTHER
            if (checkState.isCheckState1()) {

                if (resource instanceof LayerWithStyles) {
                    LayerWithStyles layer = (LayerWithStyles) resource;
                    // get first style
                    Connection connection = layer.getConnection();

                    //get selected raster for checkState
                    List<NGWResourcesListAdapter.Option> selectedRaterList = mListAdapter.choosedOptionsRaster.get(checkState.getId());

                    if (selectedRaterList == null){
                        // case when simple RASTER - no vector
                        if (layer.getStyles().isEmpty() && layer.getRemoteId() >-1)
                            layer.addValueToStyle(layer.getRemoteId(), layer.getName(), false);


                        if (!layer.getStyles().isEmpty()) {
                            long styleId = layer.getStyleId();
                            String layerURL = layer.getTMSUrlByRemoteId(styleId);

                            if (layerURL == null) {
                                Toast.makeText(this, getString(com.nextgis.maplib.R.string.error_layer_create), Toast.LENGTH_SHORT).show();
                                return false;
                            }

                            //create layer
                            final NGWRasterLayer newLayer;
                            if (resource instanceof WebMap) {
                                final NGWWebMapLayerUI webmap = new NGWWebMapLayerUI(mGroupLayer.getContext(), mGroupLayer.createLayerStorage());
                                webmap.setChildren(((WebMap) resource).getChildren());
                                newLayer = webmap;
                            } else {
                                newLayer = new NGWRasterLayerUI(mGroupLayer.getContext(), mGroupLayer.createLayerStorage());
                                newLayer.getExtents().set(layer.getExtent());
                            }

                            newLayer.setName(layer.getName());
                            newLayer.setRemoteId(layer.getRemoteId());
                            newLayer.setURL(layerURL);
                            newLayer.setTMSType(TMSTYPE_OSM);
                            newLayer.setVisible(true);
                            newLayer.setAccountName(connection.getName());
                            newLayer.setMinZoom(GeoConstants.DEFAULT_MIN_ZOOM);
                            newLayer.setMaxZoom(GeoConstants.DEFAULT_MAX_ZOOM);
                            mGroupLayer.addLayer(newLayer);
                        }

                    } else
                        for (NGWResourcesListAdapter.Option option : selectedRaterList) {
                            if (option.element.isGeoTiffSource) {
                                // geoTIFF
                                // create tiles url
                                String layerURL = ((LayerWithStyles) resource).getResourceUrl() + "/download";

                                if (layerURL == null) {
                                    Toast.makeText(this, getString(com.nextgis.maplib.R.string.error_layer_create), Toast.LENGTH_SHORT).show();
                                    return false;
                                }

                                try {
                                    // startCreate GEOTIFF layer
                                    Intent intent = new Intent(this, LayerFillService.class);
                                    intent.setAction(LayerFillService.ACTION_ADD_TASK);
                                    intent.putExtra(LayerFillService.KEY_URI, Uri.parse(layerURL) );
                                    intent.putExtra(LayerFillService.KEY_NAME, option.element.resName);
                                    intent.putExtra(LayerFillService.KEY_INPUT_TYPE, TMS_LAYER);
                                    intent.putExtra(LayerFillService.KEY_IS_GEOTIFF, true);
                                    intent.putExtra(LayerFillService.KEY_LAYER_GROUP_ID,
                                            ((MapDrawable) ((GISApplication) getApplicationContext()).getMap()).getId());
                                    intent.putExtra(LayerFillService.KEY_TMS_TYPE, TMSTYPE_GEOTIFF);
                                    intent.putExtra(LayerFillService.KEY_ACCOUNT, connection.getName());
                                    LayerFillProgressDialogFragment.startFill(intent);

                                }catch (Exception ex) {
                                    Log.e(TAG, ex.toString());
                                    HyperLog.v(Constants.TAG, ex.toString());
                                }
                            } else {

                                // create tiles url
                                String layerURL = layer.getTMSUrlByRemoteId(option.resId);

                                if (layerURL == null) {
                                    Toast.makeText(this, getString(com.nextgis.maplib.R.string.error_layer_create), Toast.LENGTH_SHORT).show();
                                    return false;
                                }

                                //create layer
                                final NGWRasterLayer newLayer;
                                if (resource instanceof WebMap) {
                                    final NGWWebMapLayerUI webmap = new NGWWebMapLayerUI(mGroupLayer.getContext(), mGroupLayer.createLayerStorage());
                                    webmap.setChildren(((WebMap) resource).getChildren());
                                    newLayer = webmap;
                                } else {
                                    newLayer = new NGWRasterLayerUI(mGroupLayer.getContext(), mGroupLayer.createLayerStorage());
                                    newLayer.getExtents().set(layer.getExtent());
                                }

                                newLayer.setName(option.element.resName);
                                newLayer.setRemoteId(layer.getRemoteId());
                                newLayer.setURL(layerURL);
                                newLayer.setTMSType(TMSTYPE_OSM);
                                newLayer.setVisible(true);
                                newLayer.setAccountName(connection.getName());
                                newLayer.setMinZoom(GeoConstants.DEFAULT_MIN_ZOOM);
                                newLayer.setMaxZoom(GeoConstants.DEFAULT_MAX_ZOOM);
                                mGroupLayer.addLayer(newLayer);
                            }
                        }
                    mGroupLayer.save();
                }
            }

            //VECTOR
            if (checkState.isCheckState2() && resource.getType() != Connection.NGWResourceTypeRasterLayer
            ) { //create vector
                resource = connections.getResourceById(checkState.getId());
                if (resource instanceof LayerWithStyles) {
                    boolean writePerm = hasWritePerm((Resource) resource);
                    final LayerWithStyles layer = (LayerWithStyles) resource;
                    // get connection for url
                    final Connection connection = layer.getConnection();

                    // create or connect to fill layer with features
                    Intent intent = new Intent(this, LayerFillService.class);
                    intent.setAction(LayerFillService.ACTION_ADD_TASK);
                    intent.putExtra(LayerFillService.KEY_NAME, layer.getName());
                    intent.putExtra(LayerFillService.KEY_ACCOUNT, connection.getName());
                    intent.putExtra(LayerFillService.KEY_REMOTE_ID, layer.getRemoteId());
                    intent.putExtra(LayerFillService.KEY_LAYER_GROUP_ID, mGroupLayer.getId());
                    intent.putExtra(LayerFillService.KEY_INPUT_TYPE, LayerFillService.NGW_LAYER);
                    intent.putExtra(LayerFillService.KEY_WRITE_PERM, writePerm);

                    boolean downloadNewJsonForm = true;

                    //get selected raster for checkState
                    List<NGWResourcesListAdapter.Option> selectedFormsList = mListAdapter.choosedOptionsForms.get(checkState.getId());

                    long id = -1;
                    if (selectedFormsList != null && !selectedFormsList.isEmpty())
                        id = selectedFormsList.get(0).resId;
                    else if (layer.getFormCount() > 0 )
                        id = layer.getFormId(0);
                    if (id > -1) {
                        String path = NGWUtil.getFormUrlJSONType(connection.getURL(), id);
                        intent.putExtra(LayerFillService.KEY_URI, Uri.parse(path));
                        intent.putExtra(LayerFillService.KEY_INPUT_TYPE, LayerFillService.VECTOR_LAYER_WITH_FORM);
                        intent.putExtra(LayerFillService.KEY_USE_JSON_FORM_DIRECT_DOWNLOAD, downloadNewJsonForm);
                    }
                    LayerFillProgressDialogFragment.startFill(intent);
                }
            }
        }

        mGroupLayer.save();
        return true;
    }

    public List<LayerWithStyles> hasExistingLayers() {
        if (mGroupLayer == null)
            return null;

        List<CheckState> checkStates = mListAdapter.getCheckState();
        if (checkStates.size() == 0) {
            return null;
        }

        final Connections connections = mListAdapter.getConnections();
        Connection connection = getConnection();

        MapContentProviderHelper mapContentProviderHelper =(MapContentProviderHelper) MapBase.getInstance();

        List<ILayer> layersToCheck = new ArrayList<>();
        for (int i = 0; i < mapContentProviderHelper.getLayerCount(); i++) {
            ILayer layer = mapContentProviderHelper.getLayer(i);
            if (layer instanceof INGWLayer && connection.getName().equals(((INGWLayer)layer).getAccountName())) {
                layersToCheck.add(layer);
            }
        }

        List<LayerWithStyles> layersAlreadyExist = new ArrayList<>();
        for (CheckState checkState : checkStates) {
            if (checkState.isCheckState1()) { //create raster
            }

            if (checkState.isCheckState2()) { //create vector
                final INGWResource resource = connections.getResourceById(checkState.getId());
                if (resource instanceof LayerWithStyles) {
                    final LayerWithStyles layer = (LayerWithStyles) resource;
                    for (ILayer layerToCheck: layersToCheck){
                        if (layerToCheck.getName().equals(layer.getName())) {
                            layersAlreadyExist.add(layer);
                        }
                    }
                }
            }

        }
        return layersAlreadyExist;
    }

    @Override
    public void onClick(View view) {
        int i = view.getId();
        if (i == R.id.button1) {
            switch (mTask) {
                case TYPE_ADD:
                    List<LayerWithStyles> existingLayers =  hasExistingLayers();
                    if (existingLayers == null || existingLayers.isEmpty()){
                        if (createLayers()) {
                            finish();
                        }
                    } else {
                        String msg = new String();
                        for (LayerWithStyles layerWithStyles : existingLayers){
                            msg = msg + layerWithStyles.getName() + ", ";
                        }
                        if (msg.endsWith(", "))
                            msg = msg.substring(0, msg.length() - 2);
                        int resID = existingLayers.size() > 1 ? R.string.layers_exists : R.string.layer_exists;

                        androidx.appcompat.app.AlertDialog.Builder dialog = new androidx.appcompat.app.AlertDialog.Builder(this);
                        dialog.setTitle(R.string.layer_adding)
                                .setMessage( getString(resID) + msg.trim() + "\n" + getString(R.string.layer_add_anyway))
                                .setPositiveButton(R.string.add, new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialogInterface, int i) {
                                        if (createLayers()) {
                                            finish();
                                        }
                                    }
                                })
                                .setNegativeButton(R.string.cancel, null)
                                .show();
                    }
                    break;
                case TYPE_SELECT:
                    long id = getRemoteResourceId();
                    final Connection connection = getConnection();
                    if (connection != null && mLayer != null && id != NOT_FOUND) {

                        List<String> names = new ArrayList<>();
//                        for (i = 0; i < connection.getChildrenCount(); i++ ){
//                            if (connection.getChild(i).getType()== NGWResourceTypeVectorLayer)
//                                names.add(connection.getChild(i).getName());
//                        }


                        if (mListAdapter.getCurrentResource()!= null)
                            for (i = 0; i < mListAdapter.getCurrentResource().getChildrenCount(); i++ ){
                                if (mListAdapter.getCurrentResource().getChild(i).getType()== NGWResourceTypeVectorLayer)
                                    names.add(mListAdapter.getCurrentResource().getChild(i).getName());
                            }

                        String nameToSend = getUniqueName(mLayer.getName(), names);

                        if (!nameToSend.equals(mLayer.getName())){
                            mLayer.setName(nameToSend);
                            mLayer.save();
                        }
//
                        new NGWCreateNewResourceTask(getApplicationContext(), connection, id, true).setLayer(mLayer)
                                .executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
                        finish();
                    }
                    break;
            }
        }
    }

    private static final Pattern PATTERN = Pattern.compile("^(.*) \\((\\d+)\\)$");

    public static String getUniqueName(String originalName, List<String> existingNames) {
        Set<String> existing = new HashSet<>(existingNames);

        String baseName = originalName;
        int counter = 0;

        // check ' (number)' at end of original name
        Matcher matcher = PATTERN.matcher(originalName);
        if (matcher.matches()) {
            baseName = matcher.group(1);
            counter = Integer.parseInt(matcher.group(2));
        }

        String newName = originalName;

        // if not contains - return original
        if (!existing.contains(newName)) {
            return newName;
        }

        // increment counter while new name exists
        while (existing.contains(newName)) {
            counter++;
            newName = baseName + " (" + counter + ")";
        }

        return newName;
    }

    public Connection getConnection() {
        return (Connection) mListAdapter.getConnections().getChild(0);
    }

    public long getRemoteResourceId() {
        long id = NOT_FOUND;
        final INGWResource resource = mListAdapter.getCurrentResource();

        if (resource instanceof ResourceGroup)
            id = ((ResourceGroup) resource).getRemoteId();
        else if (resource instanceof Connection)
            id = ((Connection) resource).getRootResource().getRemoteId();

        return id;
    }

    @Override
    protected void onDestroy() {

        ListView listView = findViewById(R.id.listView);
        if (listView != null) {
            listView.setAdapter(null);
            listView.setOnItemClickListener(null);
        }

        if (mListAdapter != null) {
            mListAdapter.setPathLayout(null);
        }


        if (mNewGroupDialog != null) {
            mNewGroupDialog.dismiss();
            mNewGroupDialog = null;
        }

//        View decor = getWindow().getDecorView();
//        if (decor != null) {
//            decor.callback(null);
//        }

        super.onDestroy();
    }
}
