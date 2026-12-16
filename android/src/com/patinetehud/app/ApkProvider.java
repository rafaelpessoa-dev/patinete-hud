package com.patinetehud.app;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Serve arquivos do app (APK de atualização e JPEG compartilhado) via content://. */
public class ApkProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    private File arquivo(Uri uri) {
        String nome = uri.getLastPathSegment();
        if (nome == null) nome = "";
        nome = nome.replaceAll("[^A-Za-z0-9._-]", "_");
        File dir = new File(getContext().getExternalFilesDir(null), "arquivos");
        return new File(dir, nome);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(arquivo(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String nome = String.valueOf(uri.getLastPathSegment());
        if (nome.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (nome.endsWith(".jpg") || nome.endsWith(".jpeg")) return "image/jpeg";
        return "application/octet-stream";
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
