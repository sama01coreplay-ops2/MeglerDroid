package org.megler.droid;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.Toast;

import java.io.File;

import java.util.ArrayList;
import java.util.List;

/**
 * Megler's apps on this phone: add one (an APK or a bundle of split APKs), start one, set how one runs (its profile), run
 * the core's self-test. The Android root Java apps run on comes in Megler's APK and is unpacked here at the first start
 * and after an update that brings another one.
 */
public class LibraryActivity extends Activity {
    private static final int PICK_APK = 1;
    private static final int MENU_ADD = 1, MENU_PROFILE = 3, MENU_SELFTEST = 4, MENU_ABOUT = 5, MENU_VIRTUAL = 6;

    /*
     * What Megler's APK brings put in place -- the root unpacked, Google's apps and Android's Settings installed -- one job a
     * process: it outlives an activity turned with the phone, whose next one shows it again. (Its state is read by the UI
     * thread's polls; unpackWhat is the APK being installed, null while the root is unpacked.)
     */
    private static Thread unpacking;
    private static volatile int unpackDone, unpackTotal;
    private static volatile String unpackError, unpackWhat;
    private static boolean unpackChecked;

    private ProgressDialog unpackDialog;
    private final android.os.Handler ui = new android.os.Handler();

    private Library library;
    private final List<Library.App> apps = new ArrayList<Library.App>();
    private Adapter adapter;
    private TextView empty;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = new Library(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        empty = new TextView(this);
        empty.setPadding(dp(16), dp(16), dp(16), dp(16));
        root.addView(empty);
        // The home screen (fork): the library as a grid of apps -- tap runs one, long-press is
        // the actions menu it always was -- over the same list data as before.
        GridView list = new GridView(this);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setNumColumns(GridView.AUTO_FIT);
        list.setColumnWidth(dp(98));
        list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        list.setHorizontalSpacing(dp(6));
        list.setVerticalSpacing(dp(6));
        list.setSelector(new android.graphics.drawable.ColorDrawable(0));
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) { start(apps.get(pos)); }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                actions(apps.get(pos));
                return true;
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        Button add = new Button(this);
        add.setText("+ " + getString(R.string.add_app));
        add.setTextColor(getResources().getColor(R.color.megler_on_accent));
        add.setBackgroundResource(R.drawable.button_accent);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pick(PICK_APK); }
        });
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addParams.setMargins(dp(16), dp(8), dp(16), dp(16));
        root.addView(add, addParams);
        setContentView(root);
        // An APK or a bundle handed to Megler by another app (a file manager's "open with", or shared to it).
        Intent i = getIntent();
        if (state == null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) install(i.getData());
        else if (state == null && Intent.ACTION_SEND.equals(i.getAction())) installShared(i, false);
        else if (state == null && Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) installShared(i, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        unpackRootIfNeeded();
        refresh();
    }

    @Override
    protected void onDestroy() {
        if (unpackDialog != null) unpackDialog.dismiss();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /**
     * What Megler's APK brings, where it is not in place (the first start, an update that brings another): the Android root
     * unpacked where files/root is not it, then Google's apps and Android's Settings (Library.installBundled).
     */
    private void unpackRootIfNeeded() {
        synchronized (LibraryActivity.class) {
            if (unpacking == null) {
                if (unpackChecked) return;
                unpackChecked = true; // (Once a process: what the APK brings is read from it.)
                final boolean root = library.bundledRootStamp() != null && !library.rootCurrent();
                final boolean bundled = library.bundledWanted();
                if (!root && !bundled) return;
                unpackDone = 0;
                unpackTotal = 0;
                unpackError = null;
                unpackWhat = null;
                final Library lib = new Library(getApplicationContext());
                unpacking = new Thread(new Runnable() {
                    @Override public void run() {
                        Library.Progress progress = new Library.Progress() {
                            @Override public void at(String what, int done, int total) {
                                unpackWhat = what;
                                unpackDone = done;
                                unpackTotal = total;
                            }
                        };
                        try {
                            if (root) lib.unpackRoot(progress);
                            if (bundled) {
                                List<String> failed = lib.installBundled(progress);
                                if (!failed.isEmpty()) unpackError = android.text.TextUtils.join("\n", failed);
                            }
                        } catch (Throwable t) {
                            unpackError = t.getMessage() != null ? t.getMessage() : t.toString();
                        }
                        synchronized (LibraryActivity.class) {
                            unpacking = null;
                        }
                    }
                }, "megler-root");
                unpacking.start();
            }
        }
        showUnpacking();
    }

    @SuppressWarnings("deprecation")
    private void showUnpacking() {
        if (unpackDialog == null) {
            unpackDialog = new ProgressDialog(this);
            unpackDialog.setTitle(R.string.root_unpacking);
            unpackDialog.setMessage(getString(R.string.root_unpacking_text));
            unpackDialog.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
            unpackDialog.setIndeterminate(false);
            unpackDialog.setCancelable(false);
            unpackDialog.show();
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                boolean running;
                synchronized (LibraryActivity.class) {
                    running = unpacking != null;
                }
                if (unpackTotal > 0) {
                    String what = unpackWhat;
                    unpackDialog.setTitle(what == null ? R.string.root_unpacking : R.string.bundled_installing);
                    unpackDialog.setMessage(what == null ? getString(R.string.root_unpacking_text) : getString(R.string.bundled_installing_text, what));
                    unpackDialog.setMax(unpackTotal);
                    unpackDialog.setProgress(unpackDone);
                }
                if (running) {
                    ui.postDelayed(this, 200);
                    return;
                }
                unpackDialog.dismiss();
                unpackDialog = null;
                refresh();
                String error = unpackError;
                if (error != null) {
                    unpackChecked = false; // (Tried again at the next return here.)
                    new AlertDialog.Builder(LibraryActivity.this).setTitle(R.string.root_unpacking)
                        .setMessage(getString(R.string.failed, error)).setPositiveButton(android.R.string.ok, null).show();
                }
            }
        }, 200);
    }

    private void refresh() {
        apps.clear();
        apps.addAll(library.apps());
        adapter.notifyDataSetChanged();
        StringBuilder b = new StringBuilder();
        boolean unpackingNow;
        synchronized (LibraryActivity.class) {
            unpackingNow = unpacking != null;
        }
        // (Not while the root is being unpacked, under its dialog.)
        if (!unpackingNow && !library.hasRoot()) b.append(getString(R.string.no_root)).append("\n\n");
        if (apps.isEmpty()) b.append(getString(R.string.no_apps));
        empty.setText(b.toString().trim());
        empty.setVisibility(b.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // ------------------------------------------------------------ menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_ADD, 0, R.string.add_app).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        menu.add(0, MENU_PROFILE, 0, R.string.global_profile);
        menu.add(0, MENU_SELFTEST, 0, R.string.selftest);
        menu.add(0, MENU_ABOUT, 0, R.string.about);
        menu.add(0, MENU_VIRTUAL, 0, R.string.virtual_settings);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case MENU_ADD: pick(PICK_APK); return true;
            case MENU_PROFILE: startActivity(new Intent(this, ProfileActivity.class)); return true;
            case MENU_SELFTEST: {
                Intent i = new Intent(this, Library.slotActivity(library.slotFor("-selftest")));
                i.putExtra(PlayerActivity.EXTRA_SELFTEST, true);
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            }
            case MENU_ABOUT: about(); return true;
            case MENU_VIRTUAL: virtualSettings(); return true;
            default: return super.onOptionsItemSelected(item);
        }
    }

    /**
     * Picking a file, with SAF and without it (fork): the Storage Access Framework picker first
     * (ACTION_OPEN_DOCUMENT -- a DocumentsUI phone, scoped storage included), then the older
     * ACTION_GET_CONTENT chooser any file manager answers, then Megler's own little browser over
     * the external storage (a ROM with no picker at all; READ_EXTERNAL_STORAGE, in the manifest,
     * is what it browses with). All three come back through the one onActivityResult below.
     */
    private void pick(int what) {
        if (pickWith(new Intent(Intent.ACTION_OPEN_DOCUMENT), what)) return;
        if (pickWith(new Intent(Intent.ACTION_GET_CONTENT), what)) return;
        startActivityForResult(new Intent(this, FileBrowserActivity.class), what);
    }

    private boolean pickWith(Intent i, int what) {
        i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        if (getPackageManager().queryIntentActivities(i, 0).isEmpty()) return false;
        try {
            startActivityForResult(Intent.createChooser(i, getString(R.string.add_app)), what);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (request == PICK_APK) install(data.getData());
    }

    private String nameOf(Uri uri) {
        String name = uri.getLastPathSegment();
        try {
            Cursor c = getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
                } finally {
                    c.close();
                }
            }
        } catch (Exception ignored) {
        }
        return name;
    }

    private interface Job {
        String run() throws Exception;
    }

    /** Something long, off the UI thread, with a dialog meanwhile and its result said after. */
    @SuppressWarnings("deprecation")
    private void busy(int title, final Job job) {
        final ProgressDialog d = ProgressDialog.show(this, getString(title), getString(R.string.wait), true, false);
        new Thread(new Runnable() {
            @Override public void run() {
                String msg;
                try {
                    msg = job.run();
                } catch (Throwable t) {
                    msg = getString(R.string.failed, t.getMessage() != null ? t.getMessage() : t.toString());
                }
                final String m = msg;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        d.dismiss();
                        refresh();
                        Toast.makeText(LibraryActivity.this, m, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "megler-job").start();
    }

    private void install(final Uri uri) {
        final String name = nameOf(uri);
        busy(R.string.add_app, new Job() {
            @Override public String run() throws Exception {
                String pkg = library.install(uri, name);
                Library.App a = library.app(pkg);
                if (a != null && !a.runnable) return getString(R.string.installed_not_runnable, a.label, a.reason);
                return getString(R.string.installed, a != null ? a.label : pkg);
            }
        });
    }

    /** APKs shared to Megler (ACTION_SEND / SEND_MULTIPLE's EXTRA_STREAM uris): installed in one job. */
    private void installShared(Intent i, boolean multiple) {
        final ArrayList<Uri> uris = new ArrayList<Uri>();
        if (multiple) {
            ArrayList<?> raw = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (raw != null) for (Object o : raw) if (o instanceof Uri) uris.add((Uri) o);
        } else {
            Object stream = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) uris.add((Uri) stream);
        }
        if (uris.isEmpty()) return;
        busy(R.string.add_app, new Job() {
            @Override public String run() throws Exception {
                String last = null;
                for (Uri uri : uris) {
                    String pkg = library.install(uri, nameOf(uri));
                    Library.App a = library.app(pkg);
                    last = a != null ? a.label : pkg;
                }
                return getString(R.string.installed, last);
            }
        });
    }

    // ------------------------------------------------------------- apps

    private void start(final Library.App a) {
        if (!a.runnable) {
            new AlertDialog.Builder(this).setTitle(a.label).setMessage(getString(R.string.not_runnable, a.reason))
                .setPositiveButton(R.string.run_anyway, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { library.launch(LibraryActivity.this, a.pkg, null); }
                })
                .setNegativeButton(android.R.string.cancel, null).show();
            return;
        }
        library.launch(this, a.pkg, null);
    }

    private void actions(final Library.App a) {
        String[] items = { getString(R.string.run), getString(R.string.profile), getString(R.string.show_log), getString(R.string.clear_data),
                           getString(R.string.remove) };
        new AlertDialog.Builder(this).setTitle(a.label).setItems(items, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                switch (which) {
                    case 0: library.launch(LibraryActivity.this, a.pkg, null); break;
                    case 1: startActivity(new Intent(LibraryActivity.this, ProfileActivity.class).putExtra(PlayerActivity.EXTRA_PACKAGE, a.pkg)); break;
                    case 2: showLog(a); break;
                    case 3: confirm(getString(R.string.clear_data_ask, a.label), new Runnable() {
                        @Override public void run() { library.clearData(a.pkg); }
                    }); break;
                    case 4: confirm(getString(R.string.remove_ask, a.label), new Runnable() {
                        @Override public void run() { library.remove(a.pkg); refresh(); }
                    }); break;
                    default: break;
                }
            }
        }).show();
    }

    // ------------------------------------------------------------- virtual (tweaked)

    /**
     * The tweaked extras (fork), all off by default: virtual ADB today (the core's own adbd,
     * switched by defaults.ini in the launcher folder, which every app process's daemon polls);
     * a virtual root shell and Shizuku join this dialog as they land.
     */
    private void virtualSettings() {
        final SharedPreferences prefs = getSharedPreferences("virtual", MODE_PRIVATE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);

        final Switch adb = new Switch(this);
        adb.setText(R.string.adb_virtual);
        adb.setChecked(prefs.getInt("adb_mode", 0) != 0);
        box.addView(adb);

        final Switch wifi = new Switch(this);
        wifi.setText(R.string.adb_wifi);
        wifi.setChecked(prefs.getInt("adb_mode", 0) == 2);
        wifi.setEnabled(adb.isChecked());
        box.addView(wifi);

        final Switch su = new Switch(this);
        su.setText(R.string.su_virtual);
        su.setChecked(prefs.getBoolean("su_enabled", false));
        box.addView(su);
        su.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                prefs.edit().putBoolean("su_enabled", on).apply();
            }
        });

        TextView suHint = new TextView(this);
        suHint.setText(R.string.su_hint);
        suHint.setTextSize(12);
        box.addView(suHint);

        TextView hint = new TextView(this);
        hint.setText(R.string.adb_hint);
        hint.setTextSize(12);
        box.addView(hint);

        final Button revoke = new Button(this);
        revoke.setText(R.string.adb_revoke_keys);
        revoke.setEnabled(adb.isChecked());
        box.addView(revoke);

        adb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                wifi.setEnabled(on);
                revoke.setEnabled(on);
                applyAdb(prefs, on ? (wifi.isChecked() ? 2 : 1) : 0);
            }
        });
        wifi.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                if (adb.isChecked()) applyAdb(prefs, on ? 2 : 1);
            }
        });
        revoke.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { revokeAdbKeys(prefs); }
        });

        new AlertDialog.Builder(this).setTitle(R.string.virtual_settings).setView(box)
            .setPositiveButton(android.R.string.ok, null).show();
    }

    /** adb_mode: 0 off, 1 this phone alone (adb's USB), 2 every interface (Wi-Fi). */
    private void applyAdb(final SharedPreferences prefs, final int mode) {
        int prev = prefs.getInt("adb_mode", 0);
        prefs.edit().putInt("adb_mode", mode).apply();
        if (prev != 0 && prev != mode) {
            // Cycle through off so a listener bound on the other mode rebinds (it polls the file).
            writeAdbIni(0);
            new android.os.Handler().postDelayed(new Runnable() {
                @Override public void run() { writeAdbIni(mode); }
            }, 800);
        } else {
            writeAdbIni(mode);
        }
    }

    private void revokeAdbKeys(final SharedPreferences prefs) {
        File keys = new File(library.storageDir(), "adb/adb_keys");
        if (keys.isFile()) keys.delete();
        Toast.makeText(this, R.string.adb_keys_revoked, Toast.LENGTH_LONG).show();
        final int mode = prefs.getInt("adb_mode", 0);
        if (mode != 0) {
            // End the authorized connections too: off, then back on in the same mode.
            writeAdbIni(0);
            new android.os.Handler().postDelayed(new Runnable() {
                @Override public void run() { writeAdbIni(mode); }
            }, 800);
        }
    }

    /** defaults.ini (the launcher folder): every other line in it is not Megler shell's to lose. */
    private void writeAdbIni(int mode) {
        File ini = new File(library.launcherDir(), "defaults.ini");
        StringBuilder b = new StringBuilder();
        if (ini.isFile()) {
            for (String line : Files.readText(ini).split("\n")) {
                if (!line.startsWith("adb_enabled=") && !line.startsWith("adb_loopback=")) b.append(line).append("\n");
            }
        }
        b.append("adb_enabled=").append(mode != 0 ? "1" : "0").append("\n");
        if (mode == 1) b.append("adb_loopback=1\n");
        File tmp = new File(ini.getParentFile(), "defaults.ini.tmp");
        try {
            Files.writeText(tmp, b.toString());
            if (!tmp.renameTo(ini)) {
                ini.delete();
                tmp.renameTo(ini);
            }
        } catch (java.io.IOException ignored) {
        }
    }

    private void confirm(String question, final Runnable then) {
        new AlertDialog.Builder(this).setMessage(question).setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int w) { then.run(); }
        }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void showLog(Library.App a) {
        String log = Files.readText(a.log());
        if (log.length() > 200000) log = log.substring(log.length() - 200000);
        TextView t = new TextView(this);
        t.setText(log.length() > 0 ? log : getString(R.string.no_log));
        t.setTextIsSelectable(true);
        t.setTextSize(11);
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.addView(t);
        new AlertDialog.Builder(this).setTitle(a.label).setView(s).setPositiveButton(android.R.string.ok, null).show();
    }

    private void about() {
        String core = library.core() ? Native.version() : Native.loadError();
        new AlertDialog.Builder(this).setTitle(R.string.app_name)
            .setMessage(getString(R.string.about_text, core, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, abis()))
            .setPositiveButton(android.R.string.ok, null).show();
    }

    @SuppressWarnings("deprecation")
    private static String abis() {
        if (Build.VERSION.SDK_INT >= 21) return android.text.TextUtils.join(", ", Build.SUPPORTED_ABIS);
        return Build.CPU_ABI + (Build.CPU_ABI2 != null && Build.CPU_ABI2.length() > 0 ? ", " + Build.CPU_ABI2 : "");
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return apps.size(); }
        @Override public Object getItem(int i) { return apps.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            // One grid cell (fork): the app's icon over its name; an app that may not run is
            // dimmed instead of carrying a second line of text.
            LinearLayout cell = (LinearLayout) convert;
            if (cell == null) {
                cell = new LinearLayout(LibraryActivity.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(8), dp(12), dp(8), dp(10));
                cell.setBackgroundResource(R.drawable.tile_selector);
                ImageView icon = new ImageView(LibraryActivity.this);
                icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
                LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(56), dp(56));
                ip.gravity = Gravity.CENTER_HORIZONTAL;
                cell.addView(icon, ip);
                TextView title = new TextView(LibraryActivity.this);
                title.setTextSize(12);
                title.setTextColor(getResources().getColor(R.color.megler_text));
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tp.gravity = Gravity.CENTER_HORIZONTAL;
                tp.topMargin = dp(6);
                cell.addView(title, tp);
            }
            Library.App a = apps.get(pos);
            ImageView icon = (ImageView) cell.getChildAt(0);
            Bitmap b = library.icon(a);
            if (b != null) icon.setImageBitmap(b);
            else icon.setImageResource(R.drawable.ic_launcher);
            icon.setAlpha(a.runnable ? 1.0f : 0.45f);
            ((TextView) cell.getChildAt(1)).setText(a.label);
            return cell;
        }
    }
}
