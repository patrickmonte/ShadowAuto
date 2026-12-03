package com.stradaos.launcher;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Selector de carpetas y pistas MP3/audio (memoria interna y USB) con el mismo estilo de {@link VideoPicker}.
 * Incluye botones rápidos de Aleatorio, Repetir y Reproducir toda la carpeta actual.
 */
class MusicPicker extends LinearLayout {

    interface Cb { void chosen(File folder, List<File> tracks, int index); }

    static final class TrackMeta {
        final String title;
        final String artist;
        final long durationMs;
        TrackMeta(String t, String a, long d) { title = t; artist = a; durationMs = d; }
    }

    static final class Node {
        final File dir;
        final String label;
        /** 0 carpeta, 1 memoria de la pantalla, 2 USB o tarjeta. */
        final int kind;
        final Node parent;
        final TreeMap<String, Node> kids = new TreeMap<String, Node>();
        final ArrayList<File> tracks = new ArrayList<File>();
        int total;
        Node(File d, String l, int k, Node p) { dir = d; label = l; kind = k; parent = p; }
    }

    private final float S;
    private final Cb cb;
    private final String playing;
    private final TextView back, crumb, msg;
    private final TextView btnShuffle, btnRepeat, btnPlayFolder;
    private final ListView lv;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Node top, cur;
    private final List<Object> rows = new ArrayList<Object>();
    private final BaseAdapter adapter;
    private volatile boolean stopped;
    private boolean moved;

    private static Node cache;
    private static long cacheAt;
    private static volatile boolean building;
    private static final HashMap<String, TrackMeta> MS = new HashMap<String, TrackMeta>();

    static void invalidateCache() {
        synchronized (MusicPicker.class) {
            cache = null;
            cacheAt = 0;
        }
    }

    static void prewarm(final Context c) {
        synchronized (MusicPicker.class) {
            if (building || (cache != null && android.os.SystemClock.uptimeMillis() - cacheAt < 60000)) return;
            building = true;
        }
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Node t = index(app, true);
                    synchronized (MusicPicker.class) {
                        cache = t;
                        cacheAt = android.os.SystemClock.uptimeMillis();
                    }
                } catch (Throwable ignored) {
                } finally {
                    building = false;
                }
            }
        }, "StradaMusicIndex").start();
    }

    MusicPicker(Context c, String playingPath, Cb cb) {
        super(c);
        this.cb = cb;
        this.playing = playingPath != null ? playingPath : "";
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int sw = dm.widthPixels, sh = dm.heightPixels;
        float k = sw >= sh ? Math.min(sw / 1024f, sh / 600f) : Math.min(sw / 600f, sh / 1024f);
        S = k > 0 ? k : 1f;
        setOrientation(VERTICAL);

        // Barra superior: botón subir + ruta
        LinearLayout path = new LinearLayout(c);
        path.setGravity(Gravity.CENTER_VERTICAL);
        path.setPadding(px(18), 0, px(20), px(8));
        back = text("‹", 28, Main.TEXT, true);
        back.setGravity(Gravity.CENTER);
        back.setBackground(pillBg(Main.BTN, 14));
        back.setPadding(0, 0, 0, px(3));
        back.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { up(); }
        });
        path.addView(back, new LayoutParams(px(46), px(40)));

        crumb = text("", 15, Main.SOFT, false);
        crumb.setSingleLine(true);
        crumb.setEllipsize(TextUtils.TruncateAt.START);
        LayoutParams cl = new LayoutParams(0, -2, 1);
        cl.leftMargin = px(12);
        path.addView(crumb, cl);
        addView(path, new LayoutParams(-1, -2));

        // Controles rápidos: Aleatorio, Repetir, Reproducir carpeta
        LinearLayout controls = new LinearLayout(c);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(px(18), 0, px(18), px(10));

        btnShuffle = chip("");
        btnShuffle.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                LocalMusic.toggleShuffle(getContext());
                refreshModeButtons();
            }
        });
        controls.addView(btnShuffle, chipLp(0));

        btnRepeat = chip("");
        btnRepeat.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                LocalMusic.toggleRepeat(getContext());
                refreshModeButtons();
            }
        });
        controls.addView(btnRepeat, chipLp(px(8)));

        btnPlayFolder = chip("▶  " + I18n.t("Tocar carpeta"));
        btnPlayFolder.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (cur != null && !cur.tracks.isEmpty() && MusicPicker.this.cb != null) {
                    MusicPicker.this.cb.chosen(cur.dir, new ArrayList<File>(cur.tracks), 0);
                }
            }
        });
        controls.addView(btnPlayFolder, chipLp(px(8)));
        addView(controls, new LayoutParams(-1, -2));

        refreshModeButtons();

        // Lista
        FrameLayout box = new FrameLayout(c);
        lv = new ListView(c);
        lv.setCacheColorHint(Color.TRANSPARENT);
        lv.setSelector(new ColorDrawable(Color.TRANSPARENT));
        lv.setDivider(new InsetDrawable(new ColorDrawable(Main.LIGHT ? 0x14000000 : 0x18FFFFFF), px(22), 0, px(22), 0));
        lv.setDividerHeight(Math.max(1, px(1)));
        lv.setVerticalFadingEdgeEnabled(false);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int p) { return rows.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int p, View cv, ViewGroup parent) { return row(p, cv); }
        };
        lv.setAdapter(adapter);
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> a, View v, int p, long id) { tap(p); }
        });
        box.addView(lv, new FrameLayout.LayoutParams(-1, -1));

        msg = text(I18n.t("Buscando música…"), 16, Main.MUTED, false);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(px(24), 0, px(24), 0);
        box.addView(msg, new FrameLayout.LayoutParams(-1, -1));

        addView(box, new LayoutParams(-1, 0, 1));
        back.setAlpha(0.35f);
        load(c);
    }

    private int px(float v) { return Math.round(v * S); }

    private TextView text(CharSequence t, float size, int color, boolean bold) {
        TextView v = new TextView(getContext());
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * S * Main.FONT);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private TextView chip(String label) {
        TextView v = text(label, 13, Main.TEXT, true);
        v.setGravity(Gravity.CENTER);
        v.setSingleLine(true);
        v.setPadding(px(12), px(8), px(12), px(8));
        v.setBackground(pillBg(Main.BTN, 12));
        return v;
    }

    private LayoutParams chipLp(int leftMargin) {
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.leftMargin = leftMargin;
        return lp;
    }

    private GradientDrawable pillBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    private void refreshModeButtons() {
        boolean shuf = LocalMusic.isShuffle();
        btnShuffle.setText((shuf ? "⇄ " : "⇄ ") + I18n.t("Aleatorio") + (shuf ? " · ON" : ""));
        btnShuffle.setBackground(pillBg(shuf ? Main.RED : Main.BTN, 12));
        btnShuffle.setTextColor(shuf ? Color.WHITE : Main.TEXT);

        boolean repOne = LocalMusic.getRepeatMode() == 1;
        btnRepeat.setText("↻ " + I18n.t(repOne ? "Repetir 1" : "Repetir carpeta"));
        btnRepeat.setBackground(pillBg(repOne ? Main.RED : Main.BTN, 12));
        btnRepeat.setTextColor(repOne ? Color.WHITE : Main.TEXT);
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int want = px(430);
        int mode = MeasureSpec.getMode(hSpec);
        int hh = mode == MeasureSpec.UNSPECIFIED ? want : Math.min(want, MeasureSpec.getSize(hSpec));
        super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY));
    }

    void stop() { stopped = true; }

    boolean up() {
        if (cur == null || cur.parent == null) return false;
        moved = true;
        show(cur.parent, cur);
        return true;
    }

    private void load(final Context c) {
        final Node cached;
        synchronized (MusicPicker.class) { cached = cache; }
        if (cached != null) apply(cached);
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                if (cached == null) {
                    final Node quick = index(app, false);
                    if (quick.total > 0) h.post(new Runnable() {
                        @Override public void run() { apply(quick); }
                    });
                }
                final Node full = index(app, true);
                synchronized (MusicPicker.class) {
                    cache = full;
                    cacheAt = android.os.SystemClock.uptimeMillis();
                }
                h.post(new Runnable() {
                    @Override public void run() { apply(full); }
                });
            }
        }, "StradaMusicPicker").start();
    }

    private void apply(Node t) {
        if (stopped || t == null) return;
        boolean first = top == null || !moved;
        Node was = cur;
        top = t;
        if (first) {
            Node start = top;
            String target = playing.length() > 0 ? new File(playing).getParent() : null;
            if (target != null && target.length() > 0) {
                Node n = find(top, target);
                if (n != null) start = n;
            }
            if (start == top && top.kids.size() == 1) start = top.kids.values().iterator().next();
            show(start, null);
            return;
        }
        Node n = top;
        if (was != null && was.parent != null && was.dir != null) {
            Node f = find(top, was.dir.getAbsolutePath());
            if (f != null) n = f;
        }
        int pos = lv.getFirstVisiblePosition();
        View v0 = lv.getChildAt(0);
        int off = v0 != null ? v0.getTop() : 0;
        show(n, null);
        if (n.dir != null && was != null && was.dir != null && n.dir.getAbsolutePath().equals(was.dir.getAbsolutePath())) {
            lv.setSelectionFromTop(pos, off);
        }
    }

    static List<File> msAudio(Context c) {
        List<File> out = new ArrayList<File>();
        Cursor cu = null;
        try {
            cu = c.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[]{
                        MediaStore.Audio.Media.DATA,
                        MediaStore.Audio.Media.TITLE,
                        MediaStore.Audio.Media.ARTIST,
                        MediaStore.Audio.Media.DURATION
                    },
                    MediaStore.Audio.Media.SIZE + " > 10240",
                    null, null);
            if (cu != null) {
                HashMap<String, TrackMeta> m = new HashMap<String, TrackMeta>();
                while (cu.moveToNext()) {
                    String path = cu.getString(0);
                    if (path == null) continue;
                    File f = new File(path);
                    if (!LocalMusic.isAudio(f.getName())) continue;
                    String title = cu.getString(1);
                    String artist = cu.getString(2);
                    long dur = cu.isNull(3) ? -1 : cu.getLong(3);
                    if ("<unknown>".equalsIgnoreCase(artist)) artist = null;
                    m.put(path, new TrackMeta(title, artist, dur));
                    out.add(f);
                }
                synchronized (MS) { MS.putAll(m); }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (cu != null) cu.close(); } catch (Throwable ignored) { }
        }
        return out;
    }

    static Node index(Context c, boolean fs) {
        Node top = new Node(null, "", 0, null);
        ArrayList<File> roots = new ArrayList<File>();
        ArrayList<Integer> kinds = new ArrayList<Integer>();
        roots.add(Backup.primary()); kinds.add(1);
        try {
            for (File u : Backup.removable(c)) {
                roots.add(u);
                kinds.add(2);
            }
        } catch (Throwable ignored) { }

        LinkedHashMap<String, File> all = new LinkedHashMap<String, File>();
        for (File f : msAudio(c)) if (f.exists()) all.put(f.getAbsolutePath(), f);
        if (fs) {
            HashSet<String> seen = new HashSet<String>();
            int[] budget = {6000};
            for (File r : roots) {
                List<File> found = new ArrayList<File>();
                try { LocalMusic.scan(r, 0, found, seen, budget); } catch (Throwable ignored) { }
                for (File f : found) all.put(f.getAbsolutePath(), f);
            }
        }

        for (int i = 0; i < roots.size(); i++) {
            File r = roots.get(i);
            int kind = kinds.get(i);
            String label = kind == 1 ? I18n.t("Memoria de la pantalla") : I18n.t("Memoria USB") + " · " + r.getName();
            Node rn = new Node(r, label, kind, top);
            top.kids.put(String.format(Locale.US, "%03d", i), rn);
            String base = r.getAbsolutePath();
            for (File f : all.values()) {
                String p = f.getAbsolutePath();
                if (!p.startsWith(base + "/")) continue;
                String[] parts = p.substring(base.length() + 1).split("/");
                Node n = rn;
                n.total++;
                top.total++;
                File d = r;
                for (int k = 0; k < parts.length - 1; k++) {
                    d = new File(d, parts[k]);
                    String key = parts[k].toLowerCase(Locale.US) + "\u0000" + parts[k];
                    Node ch = n.kids.get(key);
                    if (ch == null) {
                        ch = new Node(d, parts[k], 0, n);
                        n.kids.put(key, ch);
                    }
                    n = ch;
                    n.total++;
                }
                n.tracks.add(f);
            }
        }
        sortAll(top);
        return top;
    }

    private static void sortAll(Node n) {
        Collections.sort(n.tracks, new Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareToIgnoreCase(b.getName()); }
        });
        for (Node k : n.kids.values()) sortAll(k);
    }

    private static Node find(Node top, String path) {
        for (Node r : top.kids.values()) {
            String base = r.dir.getAbsolutePath();
            if (!path.equals(base) && !path.startsWith(base + "/")) continue;
            Node n = r;
            if (path.length() > base.length()) {
                for (String part : path.substring(base.length() + 1).split("/")) {
                    Node ch = n.kids.get(part.toLowerCase(Locale.US) + "\u0000" + part);
                    if (ch == null) break;
                    n = ch;
                }
            }
            return n;
        }
        return null;
    }

    private void show(Node n, Node from) {
        cur = n;
        rows.clear();
        rows.addAll(n.kids.values());
        rows.addAll(n.tracks);
        adapter.notifyDataSetChanged();
        back.setAlpha(n.parent == null ? 0.35f : 1f);
        btnPlayFolder.setVisibility(n.tracks.isEmpty() ? GONE : VISIBLE);

        StringBuilder sb = new StringBuilder();
        for (Node k = n; k != null && k.parent != null; k = k.parent) {
            if (sb.length() > 0) sb.insert(0, "  ›  ");
            sb.insert(0, k.label);
        }
        crumb.setText(n.parent == null ? I18n.t("Almacenamientos") : sb.toString());
        if (rows.isEmpty()) {
            msg.setText(I18n.t("No hay música en esta carpeta"));
            msg.setVisibility(VISIBLE);
        } else {
            msg.setVisibility(GONE);
        }

        int sel = 0;
        if (from != null) sel = Math.max(0, rows.indexOf(from));
        else for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i) instanceof File && ((File) rows.get(i)).getAbsolutePath().equals(playing)) {
                sel = i;
                break;
            }
        }
        lv.setSelection(Math.max(0, sel - 1));
    }

    private void tap(int p) {
        if (p < 0 || p >= rows.size()) return;
        Object o = rows.get(p);
        if (o instanceof Node) {
            moved = true;
            show((Node) o, null);
        } else if (o instanceof File && cb != null) {
            cb.chosen(cur.dir, new ArrayList<File>(cur.tracks), cur.tracks.indexOf(o));
        }
    }

    private static final class Holder {
        TextView badge, name, sub, arrow;
    }

    private StateListDrawable rowBg() {
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(Main.LIGHT ? 0x12000000 : 0x16FFFFFF));
        sl.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return sl;
    }

    private View row(int p, View cv) {
        Holder hd;
        LinearLayout r;
        if (cv == null) {
            Context c = getContext();
            r = new LinearLayout(c);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(px(64));
            r.setBackground(rowBg());
            r.setPadding(px(20), px(8), px(20), px(8));
            hd = new Holder();

            hd.badge = text("", 20, Main.TEXT, true);
            hd.badge.setGravity(Gravity.CENTER);
            r.addView(hd.badge, new LayoutParams(px(46), px(46)));

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            hd.name = text("", 16, Main.TEXT, true);
            hd.name.setMaxLines(1);
            hd.name.setEllipsize(TextUtils.TruncateAt.END);
            hd.sub = text("", 13, Main.MUTED, false);
            hd.sub.setSingleLine(true);
            hd.sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(hd.name);
            col.addView(hd.sub);
            LayoutParams ll = new LayoutParams(0, -2, 1);
            ll.leftMargin = px(14);
            r.addView(col, ll);

            hd.arrow = text("›", 24, Main.MUTED, false);
            LayoutParams al = new LayoutParams(-2, -2);
            al.leftMargin = px(8);
            r.addView(hd.arrow, al);

            r.setTag(hd);
            r.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
        } else {
            r = (LinearLayout) cv;
            hd = (Holder) r.getTag();
        }

        Object o = rows.get(p);
        if (o instanceof Node) {
            Node n = (Node) o;
            hd.badge.setText(n.kind == 1 ? "▣" : n.kind == 2 ? "USB" : "▤");
            hd.badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, (n.kind == 2 ? 12 : 20) * S * Main.FONT);
            hd.badge.setTextColor(Main.TEXT);
            hd.badge.setBackground(pillBg(Main.BTN, 12));
            hd.name.setText(n.label);
            hd.name.setTextColor(Main.TEXT);
            hd.sub.setText(n.total == 0 ? I18n.t("Sin música") : n.total + " " + I18n.t("canciones"));
            hd.arrow.setVisibility(VISIBLE);
        } else {
            File f = (File) o;
            boolean now = f.getAbsolutePath().equals(playing);
            hd.badge.setText(now ? "▶" : "♪");
            hd.badge.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * S * Main.FONT);
            hd.badge.setTextColor(now ? Color.WHITE : Main.SOFT);
            hd.badge.setBackground(pillBg(now ? Main.RED : Main.BTN, 12));

            TrackMeta meta;
            synchronized (MS) { meta = MS.get(f.getAbsolutePath()); }
            String title = (meta != null && meta.title != null && !meta.title.trim().isEmpty())
                    ? meta.title.trim() : LocalMusic.stripExt(f.getName());
            hd.name.setText(title);
            hd.name.setTextColor(now ? Main.RED : Main.TEXT);

            StringBuilder sub = new StringBuilder();
            if (now) sub.append(I18n.t("Reproduciendo"));
            else if (meta != null && meta.artist != null && !meta.artist.trim().isEmpty()) sub.append(meta.artist.trim());
            else sub.append(formatSize(f.length()));
            if (meta != null && meta.durationMs > 0) {
                sub.append(" · ").append(formatTime(meta.durationMs));
            }
            hd.sub.setText(sub.toString());
            hd.arrow.setVisibility(GONE);
        }
        return r;
    }

    private static String formatTime(long ms) {
        long sec = ms / 1000;
        long m = sec / 60;
        long s = sec % 60;
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }
}
