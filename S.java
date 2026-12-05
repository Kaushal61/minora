package m.s;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.json.JSONObject;

public class S extends Activity {
    static final String DISP = "https://auroraoss.com/api/auth";
    static final String FDFE = "https://android.clients.google.com/fdfe/";
    static final String V_CODE = "84121800";
    static final String V_STR = "41.2.18-29 [0] [PR] 635232859";
    static final int GSF_V = 240913038;

    static volatile S cur;
    static String email, authTok, gsfId, chkTok, cfgTok, dfeCookie;
    static volatile long lastAuth;
    static volatile App dlApp;
    static volatile boolean dlRun, dlPause, dlCancel;
    static volatile String dlStat = "";
    final Handler ui = new Handler(Looper.getMainLooper());
    Runnable tapTask;
    long lastTap;
    String lastTapPkg = "";

    EditText q;
    TextView st;
    ListView lv;
    final ArrayList<App> items = new ArrayList<>();
    ArrayAdapter<String> ad;
    final ArrayList<String> rows = new ArrayList<>();
    volatile boolean busy;

    static class App {
        String name, pkg;
        int vc;
        long sz;
    }

    static class DlFile {
        String name, url, gzUrl, cookie;
        long sz;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        cur = this;
        loadTok();
        if (!dlRun && !dlPause) clean();

        int p = (int) (12 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFFFFFFF);

        q = new EditText(this);
        q.setHint("Search Play Store");
        q.setSingleLine(true);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        q.setPadding(p, p, p, p);
        q.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int act, KeyEvent ev) {
                if (act == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });
        root.addView(q);

        st = new TextView(this);
        st.setPadding(p, p / 2, p, p / 2);
        st.setTextColor(0xFF000000);
        st.setVisibility(View.GONE);
        root.addView(st);

        lv = new ListView(this);
        ad = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            @Override
            public View getView(int pos, View cv, ViewGroup par) {
                TextView tv = (TextView) super.getView(pos, cv, par);
                tv.setTextColor(0xFF000000);
                tv.setPadding(p, p / 2, p, p / 2);
                return tv;
            }
        };
        lv.setAdapter(ad);
        lv.setOnItemClickListener((par, v, pos, id) -> {
            if (pos < 0 || pos >= items.size()) return;
            App a = items.get(pos);
            long now = System.currentTimeMillis();
            if (dlApp != null && a.pkg.equals(dlApp.pkg)) {
                if (now - lastTap < 350 && a.pkg.equals(lastTapPkg)) {
                    if (tapTask != null) ui.removeCallbacks(tapTask);
                    lastTap = 0;
                    cancelDl();
                } else {
                    lastTap = now;
                    lastTapPkg = a.pkg;
                    if (tapTask != null) ui.removeCallbacks(tapTask);
                    tapTask = () -> {
                        if (dlRun) {
                            dlPause = true;
                            dlRun = false;
                            status("Paused: " + dlStat);
                        } else if (dlPause) {
                            startDl(a);
                        }
                    };
                    ui.postDelayed(tapTask, 350);
                }
                return;
            }
            if (!busy && !dlRun) startDl(a);
        });
        root.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    void handleIntent(Intent i) {
        if (i == null || i.getData() == null) return;
        String id = i.getData().getQueryParameter("id");
        if (id != null && !id.trim().isEmpty()) {
            q.setText(id.trim());
            doSearch();
        }
    }
    
    @Override
    protected void onResume() {
        super.onResume();
        cur = this;
        if (!dlStat.isEmpty()) status(dlStat);
    }

    void loadTok() {
        if (authTok != null) return;
        SharedPreferences sp = getSharedPreferences("t", MODE_PRIVATE);
        String a = sp.getString("a", "");
        if (!a.isEmpty()) {
            authTok = a;
            email = sp.getString("e", "");
            gsfId = sp.getString("g", "");
            chkTok = sp.getString("c", "");
            cfgTok = sp.getString("f", "");
            dfeCookie = sp.getString("d", "");
        }
    }

    void saveTok() {
        getSharedPreferences("t", MODE_PRIVATE).edit()
                .putString("a", authTok != null ? authTok : "")
                .putString("e", email != null ? email : "")
                .putString("g", gsfId != null ? gsfId : "")
                .putString("c", chkTok != null ? chkTok : "")
                .putString("f", cfgTok != null ? cfgTok : "")
                .putString("d", dfeCookie != null ? dfeCookie : "")
                .apply();
    }

    void clearTok() {
        authTok = null;
        getSharedPreferences("t", MODE_PRIVATE).edit().clear().apply();
    }

    void startDl(App a) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            status("Allow Install Unknown Apps, then tap again");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {}
            return;
        }
        if (dlApp == null || !a.pkg.equals(dlApp.pkg)) clean();
        dlApp = a;
        dlCancel = false;
        dlPause = false;
        dlRun = true;
        startForegroundService(new Intent(this, D.class));
    }

    void cancelDl() {
        dlCancel = true;
        dlPause = false;
        dlRun = false;
        dlApp = null;
        dlStat = "";
        stopService(new Intent(this, D.class));
        clean();
        status("Cancelled");
    }
    
    @Override
    protected void onDestroy() {
        if (cur == this) cur = null;
        super.onDestroy();
    }

    void status(String s) {
        runOnUiThread(() -> {
            if (s == null || s.isEmpty()) {
                st.setVisibility(View.GONE);
            } else {
                st.setText(s);
                st.setVisibility(View.VISIBLE);
            }
        });
    }

    void clean() {
        try {
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            for (PackageInstaller.SessionInfo si : pi.getMySessions()) {
                try { pi.abandonSession(si.getSessionId()); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        delDir(getCacheDir());
    }

    static void delDir(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        if (fs != null) for (File c : fs) { delDir(c); c.delete(); }
    }

    static String mb(long b) {
        return b <= 0 ? "" : String.format(Locale.US, "%.1f MB", b / 1048576.0);
    }

    void doSearch() {
        String term = q.getText().toString().trim();
        if (term.isEmpty() || busy) return;
        busy = true;
        new Thread(() -> {
            try {
                if (authTok == null) {
                    status("Connecting...");
                    try { auth(); } catch (Exception ignored) {}
                }
                status("Searching...");
                ArrayList<App> res = search(term);
                runOnUiThread(() -> {
                    items.clear();
                    rows.clear();
                    items.addAll(res);
                    for (App a : res) {
                        String s = mb(a.sz);
                        rows.add(a.name + "\n" + a.pkg + (s.isEmpty() ? "" : "  •  " + s));
                    }
                    ad.notifyDataSetChanged();
                    status(res.isEmpty() ? "No results" : null);
                });
            } catch (Exception e) {
                status("Error: " + err(e));
            } finally {
                busy = false;
            }
        }).start();
    }

    static String err(Exception e) {
        String m = e.getMessage();
        return m != null && !m.isEmpty() ? m : e.getClass().getSimpleName();
    }

    // ---- Device Properties (Real Device, Spoof OFF) ----

    String[] abis() {
        String[] a = Build.SUPPORTED_ABIS;
        return (a != null && a.length > 0) ? a : new String[]{"armeabi-v7a"};
    }

    String[] features() {
        FeatureInfo[] fi = getPackageManager().getSystemAvailableFeatures();
        ArrayList<String> out = new ArrayList<>();
        if (fi != null) for (FeatureInfo f : fi) if (f != null && f.name != null) out.add(f.name);
        return out.toArray(new String[0]);
    }

    String[] libs() {
        String[] s = getPackageManager().getSystemSharedLibraryNames();
        return s != null ? s : new String[0];
    }

    String finskyUa() {
        StringBuilder ab = new StringBuilder();
        for (String s : abis()) { if (ab.length() > 0) ab.append(';'); ab.append(s); }
        return "Android-Finsky/" + V_STR + " (api=3,versionCode=" + V_CODE
                + ",sdk=" + Build.VERSION.SDK_INT
                + ",device=" + Build.DEVICE
                + ",hardware=" + Build.HARDWARE
                + ",product=" + Build.PRODUCT
                + ",platformVersionRelease=" + Build.VERSION.RELEASE
                + ",model=" + Build.MODEL
                + ",buildId=" + Build.ID
                + ",isWideScreen=0,supportedAbis=" + ab + ")";
    }

    static String join(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (String s : a) {
            if (s == null || s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }

    JSONObject propsJson() throws Exception {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        Configuration cfg = getResources().getConfiguration();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int gl = am != null ? am.getDeviceConfigurationInfo().reqGlEsVersion : 196610;
        JSONObject j = new JSONObject();
        j.put("UserReadableName", Build.MANUFACTURER + " " + Build.MODEL);
        j.put("Build.HARDWARE", Build.HARDWARE);
        j.put("Build.RADIO", Build.getRadioVersion() != null ? Build.getRadioVersion() : "unknown");
        j.put("Build.BOOTLOADER", Build.BOOTLOADER);
        j.put("Build.FINGERPRINT", Build.FINGERPRINT);
        j.put("Build.BRAND", Build.BRAND);
        j.put("Build.DEVICE", Build.DEVICE);
        j.put("Build.VERSION.SDK_INT", String.valueOf(Build.VERSION.SDK_INT));
        j.put("Build.VERSION.RELEASE", Build.VERSION.RELEASE);
        j.put("Build.MODEL", Build.MODEL);
        j.put("Build.MANUFACTURER", Build.MANUFACTURER);
        j.put("Build.PRODUCT", Build.PRODUCT);
        j.put("Build.ID", Build.ID);
        j.put("TouchScreen", String.valueOf(cfg.touchscreen > 0 ? cfg.touchscreen : 3));
        j.put("Keyboard", String.valueOf(cfg.keyboard > 0 ? cfg.keyboard : 1));
        j.put("Navigation", String.valueOf(cfg.navigation > 0 ? cfg.navigation : 1));
        j.put("ScreenLayout", String.valueOf(cfg.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK));
        j.put("HasHardKeyboard", "false");
        j.put("HasFiveWayNavigation", "false");
        j.put("Screen.Density", String.valueOf(dm.densityDpi));
        j.put("Screen.Width", String.valueOf(dm.widthPixels));
        j.put("Screen.Height", String.valueOf(dm.heightPixels));
        j.put("Platforms", join(abis()));
        j.put("Features", join(features()));
        j.put("SharedLibraries", join(libs()));
        j.put("Locales", "en_US,en_IN,en");
        j.put("GL.Version", String.valueOf(gl));
        j.put("GL.Extensions", "GL_OES_EGL_image,GL_OES_compressed_ETC1_RGB8_texture,GL_OES_depth24");
        j.put("TimeZone", TimeZone.getDefault().getID());
        j.put("Roaming", "mobile-notroaming");
        j.put("Client", "android-google");
        j.put("GSF.version", String.valueOf(GSF_V));
        j.put("Vending.version", V_CODE);
        j.put("Vending.versionString", V_STR);
        j.put("CellOperator", "310260");
        j.put("SimOperator", "310260");
        return j;
    }

    byte[] devCfgProto() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        Configuration cfg = getResources().getConfiguration();
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        int gl = am != null ? am.getDeviceConfigurationInfo().reqGlEsVersion : 196610;
        PbOut p = new PbOut();
        p.i(1, cfg.touchscreen > 0 ? cfg.touchscreen : 3);
        p.i(2, cfg.keyboard > 0 ? cfg.keyboard : 1);
        p.i(3, cfg.navigation > 0 ? cfg.navigation : 1);
        p.i(4, cfg.screenLayout & Configuration.SCREENLAYOUT_SIZE_MASK);
        p.i(5, 0);
        p.i(6, 0);
        p.i(7, dm.densityDpi);
        p.i(8, gl);
        for (String s : libs()) p.s(9, s);
        for (String s : features()) p.s(10, s);
        for (String s : abis()) p.s(11, s);
        p.i(12, dm.widthPixels);
        p.i(13, dm.heightPixels);
        p.s(14, "en_US");
        p.s(14, "en");
        p.s(15, "GL_OES_EGL_image");
        p.s(15, "GL_OES_compressed_ETC1_RGB8_texture");
        return p.toBytes();
    }

    // ---- Anonymous Auth + Google Play Checkin/TOC ----

    void auth() throws Exception {
        lastAuth = System.currentTimeMillis();
        byte[] dj = propsJson().toString().getBytes(StandardCharsets.UTF_8);
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "com.aurora.store-4.6.4-67");
        h.put("Content-Type", "application/json");
        String body = new String(http("POST", DISP, h, dj), StandardCharsets.UTF_8);
        JSONObject j = new JSONObject(body);
        email = j.optString("email", "");
        String rawAuth = j.optString("auth", j.optString("authToken", ""));
        if (rawAuth.isEmpty()) throw new IOException("Dispenser empty auth");

        gsfId = j.optString("gsfId", "");
        chkTok = j.optString("deviceCheckInConsistencyToken", "");
        cfgTok = j.optString("deviceConfigToken", "");
        dfeCookie = j.optString("dfeCookie", "");

        if (gsfId.isEmpty()) checkin();
        authTok = rawAuth.startsWith("aas_et/") ? aasToToken(email, rawAuth) : rawAuth;
        if (cfgTok.isEmpty()) uploadCfg();
        if (dfeCookie.isEmpty()) toc();
        saveTok();
    }

    void checkin() throws Exception {
        PbOut build = new PbOut();
        build.s(1, Build.FINGERPRINT);
        build.s(2, Build.HARDWARE);
        build.s(3, Build.BRAND);
        build.s(4, Build.getRadioVersion() != null ? Build.getRadioVersion() : "unknown");
        build.s(5, Build.BOOTLOADER);
        build.s(6, "android-google");
        build.i(7, System.currentTimeMillis() / 1000L);
        build.i(8, GSF_V);
        build.s(9, Build.DEVICE);
        build.i(10, Build.VERSION.SDK_INT);
        build.s(11, Build.MODEL);
        build.s(12, Build.MANUFACTURER);
        build.s(13, Build.PRODUCT);
        build.i(14, 0);

        PbOut chk = new PbOut();
        chk.b(1, build.toBytes());
        chk.i(2, 0);
        chk.s(6, "310260");
        chk.s(7, "310260");
        chk.s(8, "mobile-notroaming");
        chk.i(9, 0);

        PbOut req = new PbOut();
        req.s(2, "");
        req.b(3, chk.toBytes());
        req.s(6, "en_US");
        req.s(12, TimeZone.getDefault().getID());
        req.i(14, 3);
        req.b(18, devCfgProto());
        req.i(20, 0);

        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/x-protobuf");
        h.put("User-Agent", "Android-Checkin/2.0 (" + Build.DEVICE + " " + Build.ID + ")");
        byte[] resp = http("POST", "https://android.clients.google.com/checkin", h, req.toBytes());

        PbIn in = new PbIn(resp);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 7 && w == 1) gsfId = Long.toHexString(in.fixed64());
            else if (f == 12 && w == 2) chkTok = in.str();
            else in.skip(w);
        }
        if (gsfId == null || gsfId.isEmpty()) throw new IOException("Checkin failed");
    }

    String aasToToken(String em, String aas) throws Exception {
        String form = "androidId=" + enc(gsfId)
                + "&app=com.android.vending"
                + "&client_sig=38918a453d07199354f8b19af05ec6562ced5788"
                + "&callerPkg=com.android.vending"
                + "&callerSig=38918a453d07199354f8b19af05ec6562ced5788"
                + "&device_country=in"
                + "&Email=" + enc(em)
                + "&google_play_services_version=" + GSF_V
                + "&lang=en_US"
                + "&oauth2_foreground=1"
                + "&sdk_version=" + Build.VERSION.SDK_INT
                + "&service=" + enc("oauth2:https://www.googleapis.com/auth/googleplay")
                + "&Token=" + enc(aas);
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/x-www-form-urlencoded");
        h.put("User-Agent", "GoogleAuth/1.4 (" + Build.DEVICE + " " + Build.ID + ")");
        h.put("device", gsfId);
        h.put("app", "com.android.vending");
        String txt = new String(http("POST", "https://android.clients.google.com/auth",
                h, form.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
        for (String line : txt.split("\n")) {
            if (line.startsWith("Auth=")) return line.substring(5).trim();
        }
        throw new IOException("Token exchange failed");
    }

    Map<String, String> fdfeHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Authorization", "Bearer " + authTok);
        h.put("User-Agent", finskyUa());
        h.put("X-DFE-Device-Id", gsfId);
        h.put("Accept-Language", "en-US");
        h.put("X-DFE-Client-Id", "am-android-google");
        h.put("X-DFE-Network-Type", "4");
        if (chkTok != null && !chkTok.isEmpty()) h.put("X-DFE-Device-Checkin-Consistency-Token", chkTok);
        if (cfgTok != null && !cfgTok.isEmpty()) h.put("X-DFE-Device-Config-Token", cfgTok);
        if (dfeCookie != null && !dfeCookie.isEmpty()) h.put("X-DFE-Cookie", dfeCookie);
        return h;
    }

    void uploadCfg() throws Exception {
        PbOut req = new PbOut();
        req.b(1, devCfgProto());
        Map<String, String> h = fdfeHeaders();
        h.put("Content-Type", "application/x-protobuf");
        byte[] resp = http("POST", FDFE + "uploadDeviceConfig", h, req.toBytes());
        byte[] pl = payload(resp);
        if (pl == null) return;
        PbIn in = new PbIn(pl);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 28 && w == 2) {
                PbIn u = new PbIn(in.bytes());
                int ut;
                while ((ut = u.tag()) != 0) {
                    if ((ut >>> 3) == 1 && (ut & 7) == 2) cfgTok = u.str();
                    else u.skip(ut & 7);
                }
            } else in.skip(w);
        }
    }

    void toc() throws Exception {
        byte[] resp = http("GET", FDFE + "toc", fdfeHeaders(), null);
        byte[] pl = payload(resp);
        if (pl == null) return;
        String tosTok = "";
        PbIn in = new PbIn(pl);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 6 && w == 2) {
                PbIn tc = new PbIn(in.bytes());
                int tt;
                while ((tt = tc.tag()) != 0) {
                    int tf = tt >>> 3, tw = tt & 7;
                    if (tf == 7 && tw == 2) tosTok = tc.str();
                    else if (tf == 9 && tw == 2) dfeCookie = tc.str();
                    else tc.skip(tw);
                }
            } else in.skip(w);
        }
        if (!tosTok.isEmpty()) {
            try {
                Map<String, String> h = fdfeHeaders();
                h.put("Content-Type", "application/x-www-form-urlencoded");
                http("POST", FDFE + "acceptTos", h,
                        ("tost=" + enc(tosTok) + "&toscme=false").getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        }
    }

    // ---- Search, Details & Delivery ----

    boolean isAuthErr(Exception e) {
        String m = e.getMessage();
        return m != null && (m.contains("401") || m.contains("403") || m.contains("429"));
    }

    byte[] fdfeGet(String url) throws Exception {
        try {
            return http("GET", url, fdfeHeaders(), null);
        } catch (IOException e) {
            if (isAuthErr(e) && System.currentTimeMillis() - lastAuth >= 60000) {
                clearTok();
                auth();
                return http("GET", url, fdfeHeaders(), null);
            }
            throw e;
        }
    }

    ArrayList<App> webSearch(String term) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
        h.put("Accept-Language", "en-US,en;q=0.9");
        String html = new String(http("GET",
                "https://play.google.com/store/search?q=" + enc(term) + "&c=apps&hl=en&gl=in", h, null),
                StandardCharsets.UTF_8);
        LinkedHashMap<String, App> map = new LinkedHashMap<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<a[^>]*href=\"/store/apps/details\\?id=([a-zA-Z0-9_]+(?:\\.[a-zA-Z0-9_]+)+)(?:&[^\"]*)?\"[^>]*>(.*?)</a>",
                        java.util.regex.Pattern.DOTALL)
                .matcher(html);
        while (m.find()) {
            String pkg = m.group(1);
            if (!map.containsKey(pkg) && map.size() >= 25) continue;
            String raw = m.group(2).replaceAll("<[^>]+>", "\n");
            String name = "";
            for (String line : raw.split("\n")) {
                String s = line.trim();
                if (s.length() < 2 || s.equalsIgnoreCase("star") || s.equalsIgnoreCase("free")
                        || s.equalsIgnoreCase("installed") || s.matches("[0-9.,+]+")) continue;
                name = s.replace("&amp;", "&").replace("&#39;", "'").replace("&#x27;", "'").replace("&quot;", "\"");
                break;
            }
            App ex = map.get(pkg);
            if (ex == null) {
                App a = new App();
                a.pkg = pkg;
                a.name = name.isEmpty() ? pkg : name;
                map.put(pkg, a);
            } else if (ex.name.equals(pkg) && !name.isEmpty()) {
                ex.name = name;
            }
        }
        return new ArrayList<>(map.values());
    }

    ArrayList<App> search(String term) throws Exception {
        LinkedHashMap<String, App> map = new LinkedHashMap<>();
        if (term.matches("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+")) {
            if (authTok != null) {
                try {
                    App d = details(term);
                    if (d != null) { map.put(d.pkg, d); return new ArrayList<>(map.values()); }
                } catch (Exception ignored) {}
            }
            App f = new App();
            f.pkg = term;
            f.name = term;
            map.put(f.pkg, f);
            return new ArrayList<>(map.values());
        }
        if (term.length() >= 3) {
            String[] ws = term.toLowerCase(Locale.US).split("\\s+");
            LinkedHashMap<String, String> cand = new LinkedHashMap<>();
            HashSet<String> known = new HashSet<>();
            String[][] hidden = {
                {"Android System WebView", "com.google.android.webview"},
                {"Trichrome Library", "com.google.android.trichromelibrary"},
                {"Google Play services", "com.google.android.gms"},
                {"Google Play Store", "com.android.vending"},
                {"Google Services Framework (GSF)", "com.google.android.gsf"},
                {"Google Partner Setup", "com.google.android.partnersetup"},
                {"Carrier Services", "com.google.android.ims"},
                {"Speech Services by Google", "com.google.android.tts"},
                {"Android Accessibility Suite", "com.google.android.marvin.talkback"},
                {"Android System Intelligence", "com.google.android.as"},
                {"Android Auto", "com.google.android.projection.gearhead"},
                {"Android System SafetyCore", "com.google.android.safetycore"},
                {"Digital Wellbeing", "com.google.android.apps.wellbeing"},
                {"Google Chrome", "com.android.chrome"}
            };
            for (String[] h : hidden) {
                String hay = (h[0] + " " + h[1]).toLowerCase(Locale.US);
                boolean all = true;
                for (String w : ws) if (!hay.contains(w)) { all = false; break; }
                if (all) { cand.put(h[1], h[0]); known.add(h[1]); }
            }
            PackageManager pm = getPackageManager();
            for (ApplicationInfo ai : pm.getInstalledApplications(
                    PackageManager.MATCH_UNINSTALLED_PACKAGES | PackageManager.MATCH_DISABLED_COMPONENTS)) {
                String lbl = String.valueOf(pm.getApplicationLabel(ai));
                String hay = (lbl + " " + ai.packageName).toLowerCase(Locale.US);
                boolean all = true;
                for (String w : ws) if (!hay.contains(w)) { all = false; break; }
                if (all) {
                    String p = ai.packageName.equals("com.android.webview") ? "com.google.android.webview" : ai.packageName;
                    if (!cand.containsKey(p)) cand.put(p, lbl);
                }
            }
            int tries = 0;
            for (Map.Entry<String, String> e : cand.entrySet()) {
                if (tries >= 4) break;
                tries++;
                String p = e.getKey();
                App d = null;
                if (authTok != null) {
                    try { d = details(p); } catch (Exception ignored) {}
                }
                if (d != null) {
                    map.put(d.pkg, d);
                } else if (known.contains(p)) {
                    App f = new App();
                    f.pkg = p;
                    f.name = e.getValue();
                    map.put(p, f);
                }
            }
        }
        boolean ok = false;
        if (authTok != null) {
            try {
                byte[] resp = fdfeGet(FDFE + "search?c=3&q=" + enc(term));
                parseWrapper(resp, map);
                ok = true;
            } catch (Exception ignored) {}
        }
        if (!ok) {
            for (App a : webSearch(term)) if (!map.containsKey(a.pkg)) map.put(a.pkg, a);
        }
        return new ArrayList<>(map.values());
    }

    App details(String pkg) throws Exception {
        byte[] resp = fdfeGet(FDFE + "details?doc=" + enc(pkg));
        byte[] pl = payload(resp);
        if (pl == null) return null;
        PbIn in = new PbIn(pl);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 2 && w == 2) {
                PbIn dr = new PbIn(in.bytes());
                int dt;
                while ((dt = dr.tag()) != 0) {
                    if ((dt >>> 3) == 4 && (dt & 7) == 2) {
                        LinkedHashMap<String, App> m = new LinkedHashMap<>();
                        parseItem(dr.bytes(), m, false);
                        if (!m.isEmpty()) return m.values().iterator().next();
                    } else dr.skip(dt & 7);
                }
            } else in.skip(w);
        }
        return null;
    }
    ArrayList<DlFile> delivery(String pkg, int vc) throws Exception {
        String dtok = "";
        try {
            Map<String, String> h = fdfeHeaders();
            h.put("Content-Type", "application/x-www-form-urlencoded");
            byte[] pr = http("POST", FDFE + "purchase", h,
                    ("ot=1&doc=" + enc(pkg) + "&vc=" + vc).getBytes(StandardCharsets.UTF_8));
            byte[] pl = payload(pr);
            if (pl != null) {
                PbIn in = new PbIn(pl);
                int t;
                while ((t = in.tag()) != 0) {
                    if ((t >>> 3) == 4 && (t & 7) == 2) {
                        PbIn br = new PbIn(in.bytes());
                        int bt;
                        while ((bt = br.tag()) != 0) {
                            int bf = bt >>> 3, bw = bt & 7;
                            if ((bf == 55 || bf == 50) && bw == 2 && dtok.isEmpty()) dtok = br.str();
                            else br.skip(bw);
                        }
                    } else in.skip(t & 7);
                }
            }
        } catch (Exception ignored) {}

        String url = FDFE + "delivery?ot=1&doc=" + enc(pkg) + "&vc=" + vc
                + (dtok.isEmpty() ? "" : "&dtok=" + enc(dtok));
        byte[] resp = fdfeGet(url);
        byte[] pl = payload(resp);
        ArrayList<DlFile> out = new ArrayList<>();
        if (pl == null) return out;

        PbIn in = new PbIn(pl);
        int t;
        while ((t = in.tag()) != 0) {
            if ((t >>> 3) == 21 && (t & 7) == 2) {
                PbIn dr = new PbIn(in.bytes());
                int dt;
                while ((dt = dr.tag()) != 0) {
                    if ((dt >>> 3) == 2 && (dt & 7) == 2) parseDelivery(dr.bytes(), out);
                    else dr.skip(dt & 7);
                }
            } else in.skip(t & 7);
        }
        return out;
    }

    static void parseDelivery(byte[] data, ArrayList<DlFile> out) {
        DlFile base = new DlFile();
        base.name = "base";
        StringBuilder ck = new StringBuilder();
        ArrayList<DlFile> splits = new ArrayList<>();
        PbIn in = new PbIn(data);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 1 && w == 0) base.sz = in.varint();
            else if (f == 3 && w == 2) base.url = in.str();
            else if (f == 11 && w == 2) base.gzUrl = in.str();
            else if (f == 5 && w == 2) {
                PbIn c = new PbIn(in.bytes());
                String cn = "", cv = "";
                int ct;
                while ((ct = c.tag()) != 0) {
                    if ((ct >>> 3) == 1 && (ct & 7) == 2) cn = c.str();
                    else if ((ct >>> 3) == 2 && (ct & 7) == 2) cv = c.str();
                    else c.skip(ct & 7);
                }
                if (!cn.isEmpty()) {
                    if (ck.length() > 0) ck.append("; ");
                    ck.append(cn).append('=').append(cv);
                }
            } else if (f == 15 && w == 2) {
                DlFile sp = new DlFile();
                PbIn s = new PbIn(in.bytes());
                int st;
                while ((st = s.tag()) != 0) {
                    int sf = st >>> 3, sw = st & 7;
                    if (sf == 1 && sw == 2) sp.name = s.str();
                    else if (sf == 2 && sw == 0) sp.sz = s.varint();
                    else if (sf == 5 && sw == 2) sp.url = s.str();
                    else if (sf == 6 && sw == 2) sp.gzUrl = s.str();
                    else s.skip(sw);
                }
                if ((sp.url != null && !sp.url.isEmpty()) || (sp.gzUrl != null && !sp.gzUrl.isEmpty())) {
                    splits.add(sp);
                }
            } else in.skip(w);
        }
        String cookie = ck.toString();
        if ((base.url != null && !base.url.isEmpty()) || (base.gzUrl != null && !base.gzUrl.isEmpty())) {
            base.cookie = cookie;
            out.add(base);
        }
        for (DlFile sp : splits) {
            sp.cookie = cookie;
            out.add(sp);
        }
    }

    static byte[] payload(byte[] wrapper) {
        PbIn in = new PbIn(wrapper);
        int t;
        while ((t = in.tag()) != 0) {
            if ((t >>> 3) == 1 && (t & 7) == 2) return in.bytes();
            else in.skip(t & 7);
        }
        return null;
    }

    static void parseWrapper(byte[] wrapper, LinkedHashMap<String, App> out) {
        PbIn in = new PbIn(wrapper);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 1 && w == 2) parsePayload(in.bytes(), out);
            else if (f == 3 && w == 2) {
                PbIn pf = new PbIn(in.bytes());
                int pt;
                while ((pt = pf.tag()) != 0) {
                    if ((pt >>> 3) == 2 && (pt & 7) == 2) parseWrapper(pf.bytes(), out);
                    else pf.skip(pt & 7);
                }
            } else in.skip(w);
        }
    }

    static void parsePayload(byte[] pl, LinkedHashMap<String, App> out) {
        PbIn in = new PbIn(pl);
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 1 && w == 2) {
                PbIn lr = new PbIn(in.bytes());
                int lt;
                while ((lt = lr.tag()) != 0) {
                    if ((lt >>> 3) == 2 && (lt & 7) == 2) parseItem(lr.bytes(), out);
                    else lr.skip(lt & 7);
                }
            } else if (f == 5 && w == 2) {
                PbIn sr = new PbIn(in.bytes());
                int st;
                while ((st = sr.tag()) != 0) {
                    if ((st >>> 3) == 3 && (st & 7) == 2) parseItem(sr.bytes(), out);
                    else sr.skip(st & 7);
                }
            } else in.skip(w);
        }
    }

    static void parseItem(byte[] data, LinkedHashMap<String, App> out) {
        parseItem(data, out, true);
    }

    static void parseItem(byte[] data, LinkedHashMap<String, App> out, boolean filterAds) {
        String title = "", pkg = "", id = "";
        int vc = 0;
        long sz = 0;
        ArrayList<byte[]> kids = new ArrayList<>();
        PbIn in = new PbIn(data);
        boolean adItem = false;
        int t;
        while ((t = in.tag()) != 0) {
            int f = t >>> 3, w = t & 7;
            if (f == 1 && w == 2) id = in.str();
            else if (f == 5 && w == 2) title = in.str();
            else if (f == 11 && w == 2) kids.add(in.bytes());
            else if (f == 13 && w == 2) {
                PbIn d = new PbIn(in.bytes());
                int dt;
                while ((dt = d.tag()) != 0) {
                    if ((dt >>> 3) == 1 && (dt & 7) == 2) {
                        PbIn ad = new PbIn(d.bytes());
                        int at;
                        while ((at = ad.tag()) != 0) {
                            int af = at >>> 3, aw = at & 7;
                            if (af == 3 && aw == 0) vc = (int) ad.varint();
                            else if (af == 9 && aw == 0) sz = ad.varint();
                            else if (af == 14 && aw == 2) pkg = ad.str();
                            else ad.skip(aw);
                        }
                    } else d.skip(dt & 7);
                }
            }
            else if (f == 48 && w == 2) adItem = true;
            else in.skip(w);
        }
        if (pkg.isEmpty() && !filterAds && id.contains(".")) pkg = id;
        if ((!filterAds || !adItem) && !pkg.isEmpty() && !title.isEmpty() && !out.containsKey(pkg)) {
            App a = new App();
            a.name = title;
            a.pkg = pkg;
            a.vc = vc;
            a.sz = sz;
            out.put(pkg, a);
        }
        for (byte[] k : kids) parseItem(k, out, filterAds);
    }

    // ---- HTTP & Minimal Protobuf Wire Codec ----

    static String enc(String s) throws UnsupportedEncodingException {
        return URLEncoder.encode(s, "UTF-8");
    }

    static byte[] http(String method, String url, Map<String, String> hdr, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept-Encoding", "gzip");
        if (hdr != null) for (Map.Entry<String, String> e : hdr.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        if (body != null) {
            c.setDoOutput(true);
            try (OutputStream os = c.getOutputStream()) { os.write(body); }
        }
        int code = c.getResponseCode();
        InputStream raw = code >= 400 ? c.getErrorStream() : c.getInputStream();
        byte[] data = new byte[0];
        if (raw != null) {
            boolean gz = "gzip".equalsIgnoreCase(c.getContentEncoding());
            try (InputStream in = gz ? new GZIPInputStream(raw) : raw) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                data = bo.toByteArray();
            }
        }
        c.disconnect();
        if (code == 429) throw new IOException(url.contains("auroraoss") ? "Dispenser 429 (Airplane ON/OFF)" : "Play 429");
        if (code >= 400) throw new IOException("HTTP " + code);
        if (code >= 400) throw new IOException("HTTP " + code);
        return data;
    }

    static class PbOut {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        void v(long x) {
            while ((x & ~0x7FL) != 0) { o.write((int) ((x & 0x7F) | 0x80)); x >>>= 7; }
            o.write((int) x);
        }
        void i(int f, long x) { v(((long) f << 3)); v(x); }
        void b(int f, byte[] d) { if (d == null) return; v(((long) f << 3) | 2); v(d.length); o.write(d, 0, d.length); }
        void s(int f, String x) { if (x != null) b(f, x.getBytes(StandardCharsets.UTF_8)); }
        byte[] toBytes() { return o.toByteArray(); }
    }

    static class PbIn {
        final byte[] d;
        int p;
        PbIn(byte[] d) { this.d = d; }
        int tag() { return p >= d.length ? 0 : (int) varint(); }
        long varint() {
            long r = 0;
            for (int sh = 0; sh < 64 && p < d.length; sh += 7) {
                int b = d[p++] & 0xFF;
                r |= (long) (b & 0x7F) << sh;
                if ((b & 0x80) == 0) return r;
            }
            return r;
        }
        long fixed64() {
            if (p + 8 > d.length) { p = d.length; return 0; }
            long r = 0;
            for (int i = 0; i < 8; i++) r |= ((long) (d[p++] & 0xFF)) << (i * 8);
            return r;
        }
        byte[] bytes() {
            int n = (int) varint();
            if (n <= 0 || p + n > d.length) { p = d.length; return new byte[0]; }
            byte[] r = Arrays.copyOfRange(d, p, p + n);
            p += n;
            return r;
        }
        String str() { return new String(bytes(), StandardCharsets.UTF_8); }
        void skip(int w) {
          if (w == 0) varint();
            else if (w == 1) p = Math.min(d.length, p + 8);
            else if (w == 2) {
                int n = (int) varint();
                p = (n < 0 || p + n > d.length) ? d.length : p + n;
            } else if (w == 3) {
                int t;
                while ((t = tag()) != 0 && (t & 7) != 4) skip(t & 7);
            } else if (w == 5) p = Math.min(d.length, p + 4);
            else p = d.length;
        }
    }

    public static class R extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (i == null) return;
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            S s = cur;
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ci = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ci != null) {
                    ci.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) {
                        PendingIntent pi = PendingIntent.getActivity(c, 3, ci, PendingIntent.FLAG_UPDATE_CURRENT);
                        nm.notify(3, new Notification.Builder(c, "d")
                                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                                .setContentTitle("Tap to install")
                                .setContentText("Download ready")
                                .setAutoCancel(true)
                                .setContentIntent(pi)
                                .build());
                    }
                    try {
                        c.startActivity(ci);
                    } catch (Exception e) {
                        if (s != null) { s.status("Error: " + err(e)); s.busy = false; }
                    }
                } else if (s != null) {
                    s.status("Error: No install prompt");
                    s.busy = false;
                }
            } else if (st == PackageInstaller.STATUS_SUCCESS) {
                if (s != null) {
                    s.clean();
                    s.status("Installed");
                    s.busy = false;
                }
            } else if (s != null) {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                s.clean();
                s.status(st == PackageInstaller.STATUS_FAILURE_ABORTED ? "Cancelled"
                        : "Install failed" + (msg != null && !msg.isEmpty() ? ": " + msg : ""));
                s.busy = false;
            }
        }
    }
public static class D extends Service {
        NotificationManager nm;

        @Override
        public int onStartCommand(Intent intent, int flags, int id) {
            nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel("d", "Downloads", NotificationManager.IMPORTANCE_LOW);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            App a = dlApp;
            if (a == null) { stopSelf(); return START_NOT_STICKY; }
            startForeground(2, notif(a.name, "Preparing..."));
            new Thread(() -> runDl(a)).start();
            return START_NOT_STICKY;
        }

        Notification notif(String title, String txt) {
            Intent open = new Intent(this, S.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT);
            return new Notification.Builder(this, "d")
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(title)
                    .setContentText(txt)
                    .setOnlyAlertOnce(true)
                    .setOngoing(dlRun)
                    .setContentIntent(pi)
                    .build();
        }

        void upd(String title, String txt) {
            dlStat = txt;
            if (nm != null) nm.notify(2, notif(title, txt));
            S s = cur;
            if (s != null) s.status(txt);
        }

        void runDl(App a) {
            PackageInstaller.Session ses = null;
            int sid = -1;
            try {
                S helper = cur;
                if (helper == null) { stopSelf(); return; }
                if (authTok == null) { upd(a.name, "Connecting..."); helper.auth(); }
                int vc = a.vc;
                if (vc <= 0) {
                    upd(a.name, "Checking...");
                    App d = helper.details(a.pkg);
                    if (d != null && d.vc > 0) vc = d.vc;
                }
                if (vc <= 0) throw new IOException("No version found");

                ArrayList<DlFile> files = helper.delivery(a.pkg, vc);
                if (files.isEmpty()) throw new IOException("Not available");
                for (DlFile f : files) {
                    String u = (f.url != null && !f.url.isEmpty()) ? f.url : f.gzUrl;
                    if (u == null || !u.startsWith("http")) throw new IOException("Bad URL");
                }

                long total = 0, done = 0;
                for (DlFile f : files) total += Math.max(0, f.sz);
                File dir = getCacheDir();

                byte[] buf = new byte[32768];
                long lastUi = 0;
                for (int i = 0; i < files.size(); i++) {
                    if (!dlRun || dlCancel) break;
                    DlFile f = files.get(i);
                    File outF = new File(dir, "p" + i + ".apk");
                    long have = outF.exists() ? outF.length() : 0;
                    if (f.sz > 0 && have >= f.sz) { done += have; continue; }

                    String u = (f.url != null && !f.url.isEmpty()) ? f.url : f.gzUrl;
                    boolean gz = (f.url == null || f.url.isEmpty());
                    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    c.setInstanceFollowRedirects(true);
                    c.setRequestProperty("User-Agent", helper.finskyUa());
                    if (f.cookie != null && !f.cookie.isEmpty()) c.setRequestProperty("Cookie", f.cookie);
                    if (!gz && have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");

                    int code = c.getResponseCode();
                    if (code >= 400) throw new IOException("DL " + code);
                    boolean append = (!gz && have > 0 && code == 206);
                    if (append) done += have;
                    try (InputStream raw = c.getInputStream();
                         InputStream in = gz ? new GZIPInputStream(raw) : raw;
                         FileOutputStream os = new FileOutputStream(outF, append)) {
                        int n;
                        while (dlRun && !dlCancel && (n = in.read(buf)) > 0) {
                            os.write(buf, 0, n);
                            done += n;
                            long now = System.currentTimeMillis();
                            if (now - lastUi > 300) {
                                lastUi = now;
                                String p = total > 0
                                        ? String.format(Locale.US, "%.1f / %.1f MB", done / 1048576.0, total / 1048576.0)
                                        : mb(done);
                                upd(a.name, p);
                            }
                        }
                    } finally {
                        c.disconnect();
                    }
                }

                if (dlCancel) {
                    delDir(dir);
                    stopForeground(true);
                    stopSelf();
                    return;
                }
                if (dlPause) {
                    upd(a.name, "Paused: " + dlStat);
                    stopForeground(false);
                    stopSelf();
                    return;
                }

                upd(a.name, "Installing...");
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(a.pkg);
                sid = pi.createSession(sp);
                ses = pi.openSession(sid);
                for (int i = 0; i < files.size(); i++) {
                    File inF = new File(dir, "p" + i + ".apk");
                    try (FileInputStream fis = new FileInputStream(inF);
                         OutputStream out = ses.openWrite("p" + i + ".apk", 0, inF.length())) {
                        int n;
                        while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
                        ses.fsync(out);
                    }
                }
                PendingIntent piCb = PendingIntent.getBroadcast(
                        this, sid, new Intent(this, R.class), PendingIntent.FLAG_UPDATE_CURRENT);
                ses.commit(piCb.getIntentSender());
                ses.close();
                ses = null;
                dlRun = false;
                dlApp = null;
                stopForeground(true);
                stopSelf();
            } catch (Exception e) {
                if (ses != null) try { ses.abandon(); ses.close(); } catch (Exception ignored) {}
                else if (sid >= 0) try { getPackageManager().getPackageInstaller().abandonSession(sid); } catch (Exception ignored) {}
                dlRun = false;
                dlPause = false;
                dlApp = null;
                delDir(getCacheDir());
                upd(a.name, "Error: " + err(e));
                stopForeground(true);
                stopSelf();
            }
        }

        @Override public IBinder onBind(Intent i) { return null; }
    }
}
