package org.megler.droid;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Megler's own file browser, for a phone with no file picker at all (fork): a ROM without
 * DocumentsUI and without any file manager answering ACTION_GET_CONTENT / ACTION_OPEN_DOCUMENT
 * (LibraryActivity.pick falls back to this). Lists folders first, then the APKs and bundles a
 * folder holds; tapping a file hands its file:// Uri back to the library's one install path.
 *
 * Browsing the shared storage by path is the pre-SAF way: READ_EXTERNAL_STORAGE is granted on
 * install on API 19-22 (our oldest phones), asked for at runtime from API 23 (targetSdk 23),
 * and past API 28 scoped storage closes the path -- there the SAF picker is the way in, which
 * is why the manifest caps the permission at 28.
 */
public class FileBrowserActivity extends Activity {
    private static final int PERMISSION = 128;

    private File dir;
    private final ArrayList<File> shown = new ArrayList<File>();
    private ArrayAdapter<String> adapter;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(R.string.pick_a_file);
        dir = startDir();
        ListView list = new ListView(this);
        adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                File f = shown.get(pos);
                if (f.isDirectory()) {
                    dir = f;
                    refresh();
                } else {
                    Intent r = new Intent();
                    r.setData(Uri.fromFile(f));
                    setResult(RESULT_OK, r);
                    finish();
                }
            }
        });
        setContentView(list);
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { android.Manifest.permission.READ_EXTERNAL_STORAGE }, PERMISSION);
        }
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == PERMISSION) refresh();
    }

    private static File startDir() {
        @SuppressWarnings("deprecation")
        File ext = Environment.getExternalStorageDirectory();
        return ext != null && ext.isDirectory() ? ext : new File("/");
    }

    private void refresh() {
        shown.clear();
        ArrayList<String> labels = new ArrayList<String>();
        File parent = dir.getParentFile();
        if (parent != null) {
            shown.add(parent);
            labels.add("..");
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            // Denied (or unreadable): say so once per listing instead of an empty, silent page.
            Toast.makeText(this, R.string.no_storage_permission, Toast.LENGTH_LONG).show();
        } else {
            List<File> here = new ArrayList<File>();
            for (File f : kids) if (f.isDirectory() || isApk(f)) here.add(f);
            Collections.sort(here, new Comparator<File>() {
                @Override public int compare(File a, File b) {
                    if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : here) {
                shown.add(f);
                labels.add(f.isDirectory() ? f.getName() + "/" : f.getName());
            }
        }
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
    }

    private static boolean isApk(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return n.endsWith(".apk") || n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".apkm");
    }
}
