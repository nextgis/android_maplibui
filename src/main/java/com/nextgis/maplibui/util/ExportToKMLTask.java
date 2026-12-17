/*
 * Project:  NextGIS Mobile
 * Purpose:  Mobile GIS for Android.
 * Author:   Alexey Kovalenko, alexey.kovalenko.v@gmail.com
 * *****************************************************************************
 * Copyright (c) 2018-2026 NextGIS, info@nextgis.com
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

package com.nextgis.maplibui.util;

import android.Manifest;
import android.app.Activity;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;

import android.database.Cursor;
import android.os.AsyncTask;
import android.os.Build;
import android.text.TextUtils;
import android.util.Pair;
import android.util.Xml;
import android.widget.Toast;

import com.hypertrack.hyperlog.HyperLog;
import com.nextgis.maplib.datasource.Feature;
import com.nextgis.maplib.datasource.Field;
import com.nextgis.maplib.datasource.GeoGeometry;
import com.nextgis.maplib.datasource.GeoGeometryCollection;
import com.nextgis.maplib.datasource.GeoLineString;
import com.nextgis.maplib.datasource.GeoPoint;
import com.nextgis.maplib.datasource.GeoPolygon;
import com.nextgis.maplib.map.VectorLayer;
import com.nextgis.maplib.util.AttachItem;
import com.nextgis.maplib.util.Constants;
import com.nextgis.maplib.util.GeoConstants;
import com.nextgis.maplib.util.GeoJSONUtil;
import com.nextgis.maplib.util.MapUtil;
import com.nextgis.maplib.util.PermissionUtil;
import com.nextgis.maplibui.R;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.nextgis.maplib.util.GeoConstants.FTDate;
import static com.nextgis.maplib.util.GeoConstants.FTDateTime;
import static com.nextgis.maplib.util.GeoConstants.FTTime;
import static com.nextgis.maplib.util.LayerUtil.normalizeLayerName;
import static com.nextgis.maplibui.activity.SelectNGWResourceActivity.getUniqueName;

import org.xmlpull.v1.XmlSerializer;

/**
 * Exports a VectorLayer to a KML file.
 * Structurally mirrors ExportGeoJSONTask: the KML writing logic
 * goes into doInBackground() - fill it in by analogy with the geojson task.
 */
public class ExportToKMLTask extends AsyncTask<Void, Integer, Object> {
    public static String KML_EXT = ".kml";
    Activity mActivity;
    private VectorLayer mLayer;
    private ProgressDialog mProgress;
    boolean mIsCanceled;
    boolean mProceedAttaches;
    private boolean mResultOnly;
    private boolean isSaveOperation;
    private Intent outputData;
    boolean useAliases = false;

    public ExportToKMLTask(Activity activity, VectorLayer layer, boolean proceedAttaches, boolean resultOnly
            , boolean isSave, Intent outputIntent, boolean useAliases) {
        mActivity = activity;
        mLayer = layer;
        mProceedAttaches = proceedAttaches;
        mResultOnly = resultOnly;
        isSaveOperation = isSave;
        outputData = outputIntent;
        this.useAliases = useAliases;
    }

    @Override
    protected void onPreExecute() {
        super.onPreExecute();
        if (mResultOnly)
            return;

        mProgress = new ProgressDialog(mActivity);
        mProgress.setTitle(R.string.export);
        mProgress.setMessage(mActivity.getString(R.string.preparing));
        mProgress.setCanceledOnTouchOutside(false);
        mProgress.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialogInterface) {
                mIsCanceled = true;
            }
        });
        mProgress.show();
        ControlHelper.lockScreenOrientation(mActivity);
    }

    @Override
    protected Object doInBackground(Void... voids) {
        HyperLog.v(Constants.TAG, "ExportKMLTask: start doInBackground");
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                    && !PermissionUtil.hasPermission(mLayer.getContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                return R.string.no_permission;
            }

            File temp = MapUtil.prepareTempDir(mLayer.getContext(), "shared_layers", mResultOnly);
            if (temp == null)
                return R.string.error_file_create;

            String fileName = normalizeLayerName(mLayer.getName()) + ".kmz";
            temp = new File(temp, fileName);
            temp.createNewFile();

            FileOutputStream fos = new FileOutputStream(temp, false);
            ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(fos));

            if (mIsCanceled) {
                zos.close();
                return R.string.canceled;
            }

            // --- write doc.kml directly into the zip entry ---
            zos.putNextEntry(new ZipEntry("doc.kml"));
            XmlSerializer xml = Xml.newSerializer();
            xml.setOutput(zos, "UTF-8");   // endDocument() only flushes, does not close the zos
            xml.startDocument("UTF-8", true);
            xml.setFeature("http://xmlpull.org/v1/doc/features.html#indent-output", true);

            xml.startTag(null, "kml");
            xml.attribute(null, "xmlns", "http://www.opengis.net/kml/2.2");
            xml.startTag(null, "Document");
            xml.startTag(null, "name");
            xml.text(mLayer.getName());
            xml.endTag(null, "name");

            // field schema is not required, we use ExtendedData/Data

            List<Pair<String, File>> attachFilesToZip = new ArrayList<>(); // (path in the zip, file)

            Cursor featuresCursor = mLayer.query(null, null, null, null, null);
            try {
                if (featuresCursor != null && featuresCursor.moveToFirst()) {
                    do {
                        if (mIsCanceled)
                            break;

                        Feature feature = mLayer.cursorToFeature(featuresCursor);
                        GeoGeometry geom = feature.getGeometry();
                        if (geom == null)
                            continue;

                        // copy + reproject 3857 -> 4326
                        GeoGeometry g = geom.copy();
                        g.setCRS(GeoConstants.CRS_WEB_MERCATOR);
                        g.project(GeoConstants.CRS_WGS84);

                        xml.startTag(null, "Placemark");

                        // name = id (or any field, see the question below)
                        xml.startTag(null, "name");
                        xml.text(String.valueOf(feature.getId()));
                        xml.endTag(null, "name");

                        // --- attachments ---
                        StringBuilder description = new StringBuilder();
                        if (mProceedAttaches) {
                            File featureDir = new File(mLayer.getPath(), feature.getId() + "");
                            ArrayList<String> existingFiles = new ArrayList<>();
                            for (Map.Entry<String, AttachItem> attach : feature.getAttachments().entrySet()) {
                                File attachFile = new File(featureDir, attach.getKey());
                                if (!attachFile.exists())
                                    continue;

                                String displayName = attach.getValue().getDisplayName();
                                if (TextUtils.isEmpty(displayName))
                                    displayName = attach.getKey();
                                String[] parts = displayName.split("\\.");
                                displayName = getUniqueName(displayName, existingFiles, "." + parts[parts.length - 1]);
                                existingFiles.add(displayName);

                                String zipPath = "files/" + feature.getId() + "/" + displayName;
                                attachFilesToZip.add(new Pair<>(zipPath, attachFile));

                                String lower = displayName.toLowerCase(Locale.ROOT);
                                boolean isImage = lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                                        || lower.endsWith(".png") || lower.endsWith(".gif");
                                if (isImage)
                                    description.append("<img src=\"").append(zipPath).append("\" width=\"400\"/><br/>");
                                else
                                    description.append("<a href=\"").append(zipPath).append("\">")
                                            .append(TextUtils.htmlEncode(displayName)).append("</a><br/>");
                            }
                        }
                        if (description.length() > 0) {
                            xml.startTag(null, "description");
                            xml.cdsect(description.toString());
                            xml.endTag(null, "description");
                        }

                        // --- attributes ---
                        xml.startTag(null, "ExtendedData");
                        writeData(xml, Constants.FIELD_ID, String.valueOf(feature.getId()));
                        for (Field field : feature.getFields()) {
                            Object value = feature.getFieldValue(field.getName());
                            if (value == null || (value instanceof Double && ((Double) value).isNaN()))
                                continue;
                            if (field.getType() == FTDateTime || field.getType() == FTDate || field.getType() == FTTime)
                                value = GeoJSONUtil.formatDateTime((Long) value, field.getType());
                            writeData(xml, useAliases ? field.getAlias() : field.getName(), String.valueOf(value));
                        }
                        xml.endTag(null, "ExtendedData");

                        // --- geometry ---
                        writeGeometry(xml, g);

                        xml.endTag(null, "Placemark");
                    } while (featuresCursor.moveToNext());
                } else {
                    publishProgress(R.string.no_features);
                }
            } finally {
                if (featuresCursor != null)
                    featuresCursor.close();
            }

            xml.endTag(null, "Document");
            xml.endTag(null, "kml");
            xml.endDocument();
            xml.flush();
            zos.closeEntry();

            // --- attachments in the archive ---
            byte[] buffer = new byte[4096];
            for (Pair<String, File> p : attachFilesToZip) {
                if (mIsCanceled)
                    break;
                zos.putNextEntry(new ZipEntry(p.first));
                try (FileInputStream fis = new FileInputStream(p.second)) {
                    int length;
                    while ((length = fis.read(buffer)) > 0)
                        zos.write(buffer, 0, length);
                }
                zos.closeEntry();
            }

            zos.close();
            fos.close();

            if (mIsCanceled)
                return R.string.canceled;

            return temp;
        } catch (IOException | IllegalStateException e) {
            e.printStackTrace();
            HyperLog.v(Constants.TAG, "ExportKMLTask: error: " + e.getMessage());
            return R.string.error_file_create;
        }
    }

// ---------- helpers ----------

    protected String getUniqueName(String name, ArrayList<String> names, String ext) {
        int i = 0;
        String result = name;
        while (names.contains(result)) {
            i++;
            result = name.replace(ext, "") + "-" + i + ext;
        }
        return result;
    }

    private void writeData(XmlSerializer xml, String name, String value) throws IOException {
        xml.startTag(null, "Data");
        xml.attribute(null, "name", name);
        xml.startTag(null, "value");
        xml.text(value);
        xml.endTag(null, "value");
        xml.endTag(null, "Data");
    }

    private String coord(GeoPoint p) {
        return String.format(Locale.US, "%.8f,%.8f,0", p.getX(), p.getY()); // lon,lat,alt
    }

    private String coords(List<GeoPoint> points) {
        StringBuilder sb = new StringBuilder();
        for (GeoPoint p : points) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(coord(p));
        }
        return sb.toString();
    }

    private void writeSimple(XmlSerializer xml, String tag, String coordinates) throws IOException {
        xml.startTag(null, tag);
        xml.startTag(null, "coordinates");
        xml.text(coordinates);
        xml.endTag(null, "coordinates");
        xml.endTag(null, tag);
    }

    private void writeGeometry(XmlSerializer xml, GeoGeometry g) throws IOException {
        switch (g.getType()) {
            case GeoConstants.GTPoint:
                writeSimple(xml, "Point", coord((GeoPoint) g));
                break;

            case GeoConstants.GTLineString:
                writeSimple(xml, "LineString", coords(((GeoLineString) g).getPoints()));
                break;

            case GeoConstants.GTPolygon: {
                GeoPolygon poly = (GeoPolygon) g;
                xml.startTag(null, "Polygon");
                xml.startTag(null, "outerBoundaryIs");
                writeSimple(xml, "LinearRing", coords(poly.getOuterRing().getPoints()));
                xml.endTag(null, "outerBoundaryIs");
                for (int i = 0; i < poly.getInnerRingCount(); i++) {
                    xml.startTag(null, "innerBoundaryIs");
                    writeSimple(xml, "LinearRing", coords(poly.getInnerRing(i).getPoints()));
                    xml.endTag(null, "innerBoundaryIs");
                }
                xml.endTag(null, "Polygon");
                break;
            }

            case GeoConstants.GTMultiPoint:
            case GeoConstants.GTMultiLineString:
            case GeoConstants.GTMultiPolygon:
            case GeoConstants.GTGeometryCollection: {
                GeoGeometryCollection col = (GeoGeometryCollection) g;
                xml.startTag(null, "MultiGeometry");
                for (int i = 0; i < col.size(); i++)
                    writeGeometry(xml, col.get(i));
                xml.endTag(null, "MultiGeometry");
                break;
            }
        }
    }

    @Override
    protected void onProgressUpdate(Integer... values) {
        super.onProgressUpdate(values);
        HyperLog.v(Constants.TAG, "ExportToKMLTask: onProgressUpdate");
        if (values.length > 0) {
            String error = mActivity.getString(values[0]);
            Toast.makeText(mActivity, error, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onPostExecute(Object result) {
        super.onPostExecute(result);
        HyperLog.v(Constants.TAG, "ExportToKMLTask: result is: " + result);
        if (mResultOnly)
            return;

        HyperLog.v(Constants.TAG, "ExportToKMLTask: unlock orientation and close dialog");
        ControlHelper.unlockScreenOrientation(mActivity);
        if (mProgress != null)
            mProgress.dismiss();

        if (mIsCanceled) {
            Toast.makeText(mActivity, R.string.canceled, Toast.LENGTH_SHORT).show();
            return;
        }

        if (result instanceof File) {
            HyperLog.v(Constants.TAG, "ExportToKMLTask: show share dialog");
            share((File) result, isSaveOperation);
        } else {
            HyperLog.v(Constants.TAG, "ExportToKMLTask: error: result is not a file");
            if (result == null)
                result = R.string.error_file_create;
            Toast.makeText(mActivity, (int) result, Toast.LENGTH_SHORT).show();
        }
    }

    private void share(File path, boolean isSaveOperation) {
        if (path == null || !path.exists()) {
            Toast.makeText(mActivity, R.string.error_create_feature, Toast.LENGTH_SHORT).show();
            return;
        }

        // TODO: refine KML mimeType if needed (there is no official registered mime type for KML)
        String type = "*/*";
        if (!isSaveOperation)
            UiUtil.share(path, type, mActivity, true);
        else
            UiUtil.save(path, type, mActivity, true, outputData);
    }
}