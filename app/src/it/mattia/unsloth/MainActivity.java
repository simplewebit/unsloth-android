package it.mattia.unsloth;

import android.app.Activity;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Environment;
import android.os.LocaleList;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import android.Manifest;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ArrayAdapter;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.drawerlayout.widget.DrawerLayout;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// v3.0: AppCompatActivity (non Activity): serve per il tema dark/sistema
// via AppCompatDelegate + risorse values-night (tema DayNight).
public class MainActivity extends AppCompatActivity {

    private static final String PREFS = "unsloth";
    private static final int HIDE_SCROLL_Y = 100;
    private static final int SHOW_SCROLL_Y = 20;

    private DrawerLayout drawerLayout;
    private LinearLayout bar;
    private ScrollTrackingWebView webView;
    // v2.8: riferimento statico alla WebView, cosi i service (KeepAlive,
    // GenService) possono leggere/iniettare i token nella pagina senza
    // passare per l'Activity.
    private static volatile java.lang.ref.WeakReference<ScrollTrackingWebView> sWebView = null;
    private EditText editHost;
    private EditText editDdns;
    private EditText editPort;
    private ScrollView optionsPanel;
    private Switch switchScreenOn;
    private boolean mScreenOnEnabled = true;
    private Switch switchWakeScreen;
    private LinearLayout errorPanel;
    private TextView errorText;
    private TextView creditContact;
    private TextView creditVersion;
    // v3.0.1: changelog - link "Changelog" nella pagina Credits (verso
    // CHANGELOG.md su GitHub) e pannello a tutto schermo mostrato alla prima
    // apertura di una nuova versione (una volta per versionCode).
    private ScrollView changelogPanel;
    private TextView creditChangelog;
    private static final String CHANGELOG_GITHUB_URL =
            "https://github.com/simplewebit/unsloth-android/blob/main/CHANGELOG.md";
    // Home della repo GitHub (link dalla pagina Credits).
    private static final String GITHUB_REPO_URL =
            "https://github.com/simplewebit/unsloth-android";
    private ScrollView logPanel;
    private TextView logText;
    private Switch switchLog;
    private Spinner spinnerLang;
    // v3.0: tema scelto nelle opzioni: "light", "dark", "system".
    private Spinner spinnerTheme;
    private String mTheme = "system";
    // v3.0: palette della pagina Studio (id della SPA, key localStorage "palette").
    private Spinner spinnerPalette;
    private String mPalette = "standard";
    // Id delle palette Studio, nello STESSO ordine di @array/palette_options
    // nelle strings.xml: la posizione nello spinner vale come index qui.
    private static final String[] PALETTE_IDS = {
            "standard", "matcha", "espresso", "butterfly-pea", "cherry", "earl-grey",
            "neon-cyberpunk", "macaron", "trick-or-treat", "mint", "taro", "licorice",
            "blueberry", "tangerine", "honey", "plum", "wasabi", "oat-milk",
            "cinnamon", "dragon-fruit", "peach", "yuzu", "cotton-candy", "pina-paraiso"
    };
    private static int palettePos(String id) {
        for (int i = 0; i < PALETTE_IDS.length; i++) {
            if (PALETTE_IDS[i].equals(id)) return i;
        }
        return 0;
    }
    // v3.0: crash guard: true mentre l'activity e' viva (onResume..onStop).
    // CrashTickReceiver lo usa per distinguere "l'app e' viva" dal
    // "processo ripreso adesso dall'allarme" (allora l'activity non esiste).
    public static boolean sActivityAlive = false;
    private View btnLogRow;
    private ScrollView creditsPanel;
    // Lingua scelta nelle opzioni: "auto" (sistema), "it", "en".
    private String mLang = "auto";
    // Context con le Resources configurate nella lingua scelta (se non auto):
    // l'android.jar di build non ha updateConfiguration, quindi uso
    // createConfigurationContext + override di getResources.
    private Context mLocaleContext;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        try {
            mLang = getSharedPreferences(PREFS, MODE_PRIVATE).getString("lang", "auto");
            if (mLang == null) mLang = "auto";
            // v3.0: il context di lingua NON si crea qui: in
            // attachBaseContext la configuration non ha ancora la flag
            // night applicata da AppCompatDelegate, e con lingua it/en il
            // dark risolverebbe i colori day. Si crea in onCreate dopo
            // super.onCreate() (vedi li).
        } catch (Exception e) {
        }
    }

    @Override
    public android.content.res.Resources getResources() {
        if (mLocaleContext != null) return mLocaleContext.getResources();
        return super.getResources();
    }
    private View gestureStrip;
    private ImageView btnReload;
    private String currentUrl;
    private boolean mErrorActive = false;
    // Ultimo thread visto in un URL (persistito): la "ultima chat attiva".
    private volatile String mLastThread = null;
    private boolean mGenServiceStarting = false;
    // Finestra di "generazione recente": se un run e' partito da meno di GEN_WINDOW_MS,
    // non ri-sincronizziamo (niente svuotamento IndexedDB / reload) per non distruggere
    // la chat in corso. Robusto anche con piu' cicli onResume/screen-on dentro la finestra.
    private static final long GEN_WINDOW_MS = 10 * 60 * 1000L;
    // Cooldown minimo tra un resync e l'altro (30 s): schermo acceso +
    // generazione finita + rientro in primo piano non devono far reload.
    private static final long RESYNC_COOLDOWN_MS = 30 * 1000L;
    private volatile long mGenStartMs = 0;
    // v3.7.4: quante volte un verdetto rinviato ha messo in coda un retest
    // (cap 3); azzerata quando esce un verdetto certo (attiva o posta).
    private volatile int mSyncRetestDepth = 0;
    // Id del run avviato da questo telefono (catturato dal polling
    // /chat-runs/<id>/events): cosi un run "mio" resta riconosciuto come mio
    // anche oltre la finestra di 10 min di isRecentGen() (run lunghi > 10 min).
    private volatile String mMyRunId = null;
    // Thread in cui gira il run mio (catturato insieme a mMyRunId): serve
    // al banner "risposta pronta" per mostrare il thread giusto anche se
    // il lettore cambia chat mentre il run e' in corso.
    private volatile String mMyRunThreadId = null;
    // Flag process-local: questo processo ha avviato o catturato un run
    // (POST chat-runs / v1/chat/completions o poll /events). Il banner
    // "risposta pronta" scatta solo per transizioni viste in questo
    // processo: un valore letto dalle prefs di una sessione precedente non
    // deve attivare il banner per un vecchio thread.
    private volatile boolean mRunStartedInThisProcess = false;
    // v3.6.2: anteprima del ragionamento di un run esterno senza SSE (partito
    // dal desktop, senza chat-run): testo dell'ultimo messaggio assistant nel
    // thread, mostrato nel banner come segno che il sistema sta ragionando.
    private volatile String mPreviewText = "";
    // v3.6.2: ultimo timestamp di fetch della anteprima (throttle).
    private volatile long mPreviewFetchMs = 0;
    // v3.6.2: thread associato all'anteprima (reset al cambio thread).
    private volatile String mPreviewThreadId = "";
    // Thread per cui ripristinare lo scroll all'avvio (ultimo thread ripreso).
    private volatile String mScrollRestoreThread = null;
    // Timestamp del ultimo onPause: serve a capire se la generazione e' finita
    // MENTRE eravamo via (gen_done_ts > mSuspendTs) o prima (in quel caso il
    // check /active lo decide).
    private volatile long mSuspendTs = 0;
    // Ultimo resync "gen-finita": evita raddoppi se onResume riparte piu' volte.
    private volatile long mGenResyncTs = 0;
    // Ultimo resync generale (cooldown): evita reload a raffica tra trigger diversi.
    private volatile long mLastResyncTs = 0;
    // 29/11: watchdog WiFi per il fallback DDNS.
    private android.os.Handler mLoadWatchdogHandler;
    private Runnable mLoadWatchdogRunnable;

    private boolean isRecentGen() {
        return mGenStartMs != 0 && (System.currentTimeMillis() - mGenStartMs) < GEN_WINDOW_MS;
    }
    // Helper condiviso tra onCreate/onNewIntent/onResume (30/11): il tap sulle
    // notifiche "risposta pronta" (done) e di conferma utente (approval) non
    // ricarica la pagina al rientro; le altre (ongoing, restart, download)
    // ricaricano la pagina come prima.
    private static boolean isReentryNoReload(String notifType) {
        return "done".equals(notifType) || "approval".equals(notifType);
    }

    // 29/11: WiFi non di casa -> DDNS automatico dopo 30 s di tentativo di
    // caricare la pagina via IP configurato.
    private static final long WIFI_IP_ATTEMPT_MS = 30000L;

    // Host di una URL (es. "http://192.168.50.62:8888/chat" -> "192.168.50.62").
    private static String hostFromUrl(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            return u.getHost() == null ? "" : u.getHost();
        } catch (Exception e) {
            return "";
        }
    }

    // Host configurato dalle prefs (default "").
    private String configuredHost(String key) {
        try {
            String s = getSharedPreferences(PREFS, MODE_PRIVATE).getString(key, "");
            return s == null ? "" : s;
        } catch (Exception e) {
            return "";
        }
    }

    // Porta configurata dalle prefs (default "8888").
    private String configuredPort() {
        try {
            String p = getSharedPreferences(PREFS, MODE_PRIVATE).getString("port", "8888");
            return (p == null || p.isEmpty()) ? "8888" : p;
        } catch (Exception e) {
            return "8888";
        }
    }

    // Carica l'URL con watchdog WiFi: solo se l'URL punta all'IP locale
    // configurato e il DDNS e' compilato, dopo 30 s di carico impossibile la
    // pagina passa automaticamente al DDNS. Cancello il watchdog a pagina
    // finita, a errore e in onDestroy. Non usato per navigazione in-app.
    private void loadWithWiFiWatchdog(String url) {
        cancelWiFiWatchdog();
        final String host = hostFromUrl(url);
        final String ip = configuredHost("host");
        final String ddns = configuredHost("ddns");
        if (!ip.isEmpty() && host.equals(ip) && !ddns.isEmpty()) {
            mLoadWatchdogHandler = new android.os.Handler(getMainLooper());
            mLoadWatchdogRunnable = () -> onWiFiWatchdogFire(url);
            mLoadWatchdogHandler.postDelayed(mLoadWatchdogRunnable, WIFI_IP_ATTEMPT_MS);
        }
        if (url != null && !url.isEmpty()) {
            webView.loadUrl(url);
        }
    }

    private void cancelWiFiWatchdog() {
        if (mLoadWatchdogHandler != null && mLoadWatchdogRunnable != null) {
            mLoadWatchdogHandler.removeCallbacks(mLoadWatchdogRunnable);
            mLoadWatchdogRunnable = null;
        }
    }

    private void onWiFiWatchdogFire(String url) {
        mLoadWatchdogRunnable = null;
        String ip = configuredHost("host");
        String ddns = configuredHost("ddns");
        String host = hostFromUrl(url);
        if (!ip.isEmpty() && host.equals(ip) && !ddns.isEmpty()) {
            App.log("WIFI-DDNS: watchdog scatto su " + url + " -> fallback DDNS " + ddns);
            tryFallbackToDdns();
        }
    }

    // Prova il fallback al DDNS quando l'IP configurato non risponde.
    // Ritorna true se il fallback e' stato impostato e eseguito.
    private boolean tryFallbackToDdns() {
        String ip = configuredHost("host");
        String ddns = configuredHost("ddns");
        if (ip.isEmpty() || ddns.isEmpty()) return false;
        String host = hostFromUrl(webView.getUrl() == null ? currentUrl : webView.getUrl());
        if (!host.equals(ip)) return false;
        String port = configuredPort();
        String base = App.baseUrl(ddns, port);
        App.log("WIFI-DDNS: fallback " + ip + " -> " + base);
        cancelWiFiWatchdog();
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        mErrorActive = false;
        webView.setVisibility(View.VISIBLE);
        currentUrl = base;
        updateBar();
        webView.loadUrl(base);
        return true;
    }

    // All'avvio: aprire da solo il thread più recente dal server (una volta per connessione).
    // Pending sidebar-open dopo una nuova chat nata da una pagina non-chat (ts).
    private volatile long mAutoOpenSidebarTs = 0;
    private volatile boolean mAutoOpenPending = false;
    // Il thread vivo e' stato aperto o confermato da openLiveThread: evita di
    // rilanciare healAndOpenLive a ogni pushState della SPA.
    private volatile boolean mLiveOpened = false;
    // Un heal e' gia' in corso (lettura token con retry): anti-doppio heal.
    private volatile boolean mHealRunning = false;
    // Rientro in primo piano dopo essere stati in secondo piano (da ri-sincronizzare).
    private volatile boolean mWasSuspended = false;
    // L'attività è visibile (in primo piano).
    private volatile boolean mInForeground = false;
    // Lo schermo si è spento mentre l'app era in primo piano (always-on off).
    private volatile boolean mScreenOffWhileForeground = false;
    private BroadcastReceiver mScreenReceiver;
    private float mScrollY = 0;
    private float mSwipeStartY = -1;
    // Thread target arrivato dal tap sulla notifica (extra "threadId"):
    // all'avvio openLiveThread lo apre al posto del thread piu' recente.
    private volatile String mTargetThreadId = "";
    // true quando mTargetThreadId viene dal tap sulla notifica (extra
    // "threadId"): solo allora il cold-start naviga diretta appena la
    // pagina base e caricata (senza passare dal controllo server di
    // openLiveThread). Per il resume dell'ultimo thread (mLastThread)
    // resta il flusso con verifica.
    private volatile boolean mTargetFromNotification = false;
    // 3.5 + 30/11: il tap sulle notifiche "risposta pronta" (done) e di
    // conferma utente (approval) al rientro NON ricarica la chat (nessun
    // reload "generazione finita"). Dalle altre notifiche il tap ricarica.
    private volatile boolean mReentryViaNotification = false;
    // URL della pagina in cui e' partito l'ultimo heal: dopo il refresh
    // ricarico questa pagina (la chat corrente), non la pagina base.
    private volatile String mHealReturnUrl = null;

    // v1.5: rilevazione cross-client dei run. Mentre l'app e' su una pagina
    // chat fa polling di /chat-runs/active?threadId=X (account-level): se nel
    // thread corrente c'e' un run attivo - anche partito da un altro client -
    // mostra il banner "elaborazione in corso", blocca l'invio e a runs vuoto
    // ri-sincronizza la chat dal server.
    private static final long RUN_POLL_MS = 3000;
    // 3.5: poll dedicato per rilevare la conferma utente: 0.7 s
    // (non 3 s) -> la conferma va segnalata praticamente in tempo reale.
    private static final long APPROVAL_POLL_MS = 700;
    private volatile boolean mPollRunning = false;
    private volatile boolean mRunActive = false;
    // v3.7.2: tick idle consecutivi del run-poll (debounce del verdetto
    // «finito»: un solo tick non basta piu a dichiare «risposta pronta»).
    private volatile int mIdleStreak = 0;
    private volatile String mSawActiveThread = "";
    // Thread REALE del run attivo (thread_id letto da active-generations):
    // per il banner "risposta pronta" a completione si usa questo quando il
    // run gira in un'altra chat (mSawActiveThread resta la chat guardata).
    // "" = il run e' nel thread corrente. Misto del fix del trigger: prima
    // mSawActiveThread veniva etichettato con la chat aperta anche quando il
    // run era altrove, e il banner usciva a caso (o non usciva nel caso utile).
    private volatile String mRunOtherThread = "";
    private volatile long mLastAuthRefreshMs = 0;
    // URL della pagina WebView, aggiornata solo sui callback main-thread
    // (onPageStarted/Finished/CommitVisible e reportUrl). I thread di
    // background (run-poll, checkGenStatusAndResync) la leggono invece di
    // chiamare webView.getUrl(), che fuori dal thread UI lancia un'eccezione
    // (violation StrictMode WebViewMethodCalledOnWrongThread).
    private volatile String mPageUrl = "";
    // v3.2: cambio di rete -> ri-resolve l'host e ricarica la pagina (IP/DDNS).
    private ConnectivityManager mConnectivityManager;
    private ConnectivityManager.NetworkCallback mNetworkCallback;
    private volatile long mLastNetSwitchMs = 0;
    private Thread mRunPollThread;
    private Button mBtnRetry;

    // v2.7: mirroring di un run partito da un altro client. Il run-poll lo
    // rileva su /chat-runs/active e qui l'app apre un SSE nativo
    // (POST /chat-runs/<id>/events?after=N, stesso pattern di GenService):
    // 1) tiene il run vivo: finche' l'app e' iscritta Studio lo conta
    //    "attento" e non ferma un run stopWhenUnattended;
    // 2) streamma i chunk nel banner: la riga sotto del banner mostra la
    //    preview del testo generato sul PC (stesso stream che Studio
    //    mostrerebbe nella web view).
    // A fine run il run-poll chiude lo stream e fa il resync esistente.
    // Finche' il run esterno e' attivo, il box errore "interrupted" della SPA
    // (con il Retry inutile, che darebbe 409) resta nascosto: la SPA lo
    // mostra perche' il run adottato dalla web view non viene registrato nel
    // set activeRuns dell'adapter (K_/Vu non chiamati nel percorso
    // wake/merge). hideRetryBox lo nasconde con uno stile nel DOM.
    private volatile String mMirrorRunId = null;
    private volatile boolean mMirrorStop = true;
    private volatile long mMirrorAfter = 0;
    private Thread mMirrorThread;
    private final StringBuilder mMirrorText = new StringBuilder();
    private volatile long mLastMirrorUiMs = 0;

    // Download blob: un solo job alla volta, chunk base64 dal WebView
    private static final int BLOB_CHUNK = 2 * 1024 * 1024;
    private String mBlobName;
    private String mBlobPendingName;
    private long mBlobTotal;
    private long mBlobReceived;
    private int mBlobChunkIndex;
    // Versione dell'app: incrementata a ogni build, usata nel check update
    // GitHub e nel User-Agent (non più mostrata a schermo).
    static final String APP_VERSION = "3.8.2";

    // v2: banner aggiornamento (check GitHub all'avvio, download nativo + install).
    private View updateBanner;
    private TextView updateText;
    private Button btnUpdateDownload;
    private TextView updateStatus;
    private Button btnCheckUpdates;
    private boolean mUpdateAvailable = false;
    private String mUpdateApkUrl;
    private boolean mUpdateChecking;
    private boolean mUpdateDownloading;

    // v3.4: banner in-app "risposta pronta" + stato del thread che tiene.
    private View responseBanner;
    private TextView responseBannerTitle;
    private TextView responseBannerSub;
    private String mResponseBannerThreadId = "";

    // 3.5: banner in-app "conferma utente" richiesta dalla chat (tool call in
    // attesa di approvazione): tap -> apre la chat; X -> nasconde solo il banner.
    private View approvalBanner;
    private TextView approvalSub;
    private String mApprovalBannerThreadId = "";
    // Dedup per messaggio (tid + ":" + messageId): una conferma gia'
    // segnalata non si ripresenta ad ogni poll.
    private String mApprovalShownKey = "";
    private volatile boolean mApprovalPollRunning = false;
    private Thread mApprovalPollThread;

    private int mBlobChunkCount;
    private OutputStream mBlobOut;
    private Uri mBlobUri;
    private final ArrayList<String> mRecentDownloads = new ArrayList<>();
    private BroadcastReceiver mDownloadReceiver;
    private final java.util.HashMap<Long, String> mDownloadTitles = new java.util.HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        App.log("MainActivity.onCreate: inizio");
        // v3.8: hook del service per il banner — a run finito, se
        // siamo in primo piano compare il banner in-app «risposta
        // pronta» (la notifica id 2 li' viene soppressa): 13/12 22:17,
        // run su thread diverso, nessuna riga RUN-POLL e niente a video.
        GenService.bannerHook = new GenService.DoneBannerHook() {
            @Override
            public void onDone(final String tid, final String title, final int mode) {
                try {
                    if (getSharedPreferences("unsloth", MODE_PRIVATE)
                            .getBoolean("app_foreground", false)) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                showResponseReadyBanner(tid, title, mode);
                            }
                        });
                    }
                } catch (Exception e) {
                    App.log("BANNER hook: " + e);
                }
            }
        };
        super.onCreate(savedInstanceState);
        App.log("MainActivity.onCreate: super.onCreate ok");
        // v3.0: qui AppCompatDelegate ha gia' applicato il night mode
        // (scelto in App.onCreate dai prefs), quindi la configuration
        // corrente include la flag night: il context di lingua (se non
        // auto) si crea ADESSO, cosi in dark i colori values-night si
        // risolvono anche con lingua it/en.
        try {
            if (!"auto".equals(mLang)) {
                Locale loc = "it".equals(mLang) ? Locale.ITALIAN : Locale.ENGLISH;
                Configuration c = getResources().getConfiguration();
                c.setLocale(loc);
                c.setLocales(new LocaleList(loc));
                mLocaleContext = getApplicationContext().createConfigurationContext(c);
            }
        } catch (Exception e) {
        }
        // v3.0: tema (light/dark/system) e palette Studio, applicati al
        // chrome nativo dal night mode e alla pagina Studio da
        // injectAppearanceJs (localStorage.theme / localStorage.palette).
        mTheme = getSharedPreferences(PREFS, MODE_PRIVATE).getString("theme", "system");
        if (mTheme == null) mTheme = "system";
        // v3.0: palette Studio (key "palette", default "standard").
        mPalette = getSharedPreferences(PREFS, MODE_PRIVATE).getString("palette", "standard");
        if (mPalette == null) mPalette = "standard";
        // Se l'avvio viene dal tap sulla notifica, l'intent porta l'extra
        // "threadId": all'avvio si apre quella chat. Le notifiche "risposta
        // pronta" (done) e di conferma utente (approval) aprono la chat senza
        // ricaricare la pagina; dalle altre notifiche il tap ricarica.
        try {
            Intent li = getIntent();
            if (li != null) {
                mReentryViaNotification = isReentryNoReload(li.getStringExtra("notifType"));
                String tt = li.getStringExtra("threadId");
                if (tt != null && !tt.isEmpty()) {
                    mTargetThreadId = tt;
                    mTargetFromNotification = true;
                    App.log("OPEN-THREAD: target dall'intent " + tt + " (reentry=" + mReentryViaNotification + ")");
                }
            }
        } catch (Exception e) {
        }
        // La lingua (se non "auto") e' gia' applicata in attachBaseContext:
        // getResources() restituisce le Resources della lingua scelta, quindi
        // il layout gonfiato qui sotto usa le stringhe (@string) giuste.
        try {
            setContentView(R.layout.activity_main);
            App.log("MainActivity.onCreate: setContentView ok");
        } catch (Exception e) {
            App.log("MainActivity.onCreate: setContentView FAILED: " + e.getMessage());
            throw e;
        }

        // Channel notifiche download
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel("downloads", getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription(getString(R.string.downloads_channel_desc));
            nm.createNotificationChannel(ch);
        }

        // Channel notifiche generazione: gen_done_v2 (HIGH) per la notifica
        // "risposta pronta", gen_keepalive per la notifica ongoing.
        GenService.ensureChannels(this);

        // Android 13+: il permesso POST_NOTIFICATIONS va chiesto a runtime,
        // altrimenti le notifiche non appaiono affatto.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            App.log("Notifiche: permesso POST_NOTIFICATIONS richiesto");
        }

        // Notifica quando un download DownloadManager completa
        mDownloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (id == -1) return;
                String title = mDownloadTitles.remove(id);
                if (title == null || title.isEmpty()) title = downloadTitleFromPrefs(id);
                if (title == null || title.isEmpty()) title = downloadTitleFromManager(id);
                if (title == null || title.isEmpty()) title = "file";
                App.log("DOWNLOAD completato: " + title);
                // URI e MIME del file, per aprire il file col tap sulla notifica
                Uri fileUri = null;
                String fileMime = null;
                try {
                    DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    if (dm != null) {
                        android.database.Cursor c = dm.query(new DownloadManager.Query().setFilterById(id));
                        if (c != null) {
                            try {
                                if (c.moveToFirst()) {
                                    int iu = c.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
                                    if (iu >= 0) {
                                        String s = c.getString(iu);
                                        if (s != null && !s.isEmpty()) fileUri = Uri.parse(s);
                                    }
                                    int im = c.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE);
                                    if (im >= 0) fileMime = c.getString(im);
                                }
                            } finally {
                                c.close();
                            }
                        }
                    }
                } catch (Exception e) {
                    App.log("download file uri FAILED: " + e.getMessage());
                }
                App.log("DOWNLOAD tap -> uri=" + (fileUri == null ? "NULL" : fileUri.toString()) + " mime=" + (fileMime == null ? "?" : fileMime));
                // Toast sempre (richiesto da Mattia) + notifica se il permesso è concesso
                Toast.makeText(context, getString(R.string.download_done, title), Toast.LENGTH_LONG).show();
                boolean notifOk = Build.VERSION.SDK_INT < 33
                        || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
                notifyDownload((int) id, title, getString(R.string.download_done_notif), false, openFilePendingIntent(fileUri, fileMime));
            }
        };
        // RECEIVER_EXPORTED: serve per ricevere il broadcast di completamento
        // del DownloadManager (viene da un'altra app); NOT_EXPORTED non lo riceve mai.
        registerReceiver(mDownloadReceiver, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), Context.RECEIVER_EXPORTED);

        // Rileva schermo spento/acceso: serve a capire il trigger dei timeout e
        // a ri-sincronizzare quando lo schermo torna acceso in primo piano.
        mScreenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String a = intent.getAction();
                if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    App.log("SCREEN OFF (schermo spento)");
                    if (mInForeground) mScreenOffWhileForeground = true;
                } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                    App.log("SCREEN ON (schermo acceso)");
                    if (mInForeground && mScreenOffWhileForeground) {
                        mScreenOffWhileForeground = false;
                        if (!isRecentGen()) {
                            wakeRefreshThenResync();
                        } else {
                            App.log("RESYNC screen-on: generazione recente, salto");
                        }
                    }
                }
            }
        };
        IntentFilter screenFilter = new IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(mScreenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED);

        try {
            drawerLayout = findViewById(R.id.drawer_layout);
            bar = findViewById(R.id.bar);
            webView = findViewById(R.id.webview);
            sWebView = new java.lang.ref.WeakReference<>(webView);
            App.log("MainActivity.onCreate: webView trovato");

            // File picker per input[type=file] (tasto allega della chat):
            // senza WebChromeClient.onShowFileChooser la WebView lo ignora in silenzio.
            webView.setWebChromeClient(new WebChromeClient() {
                @Override
                public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> callback,
                        android.webkit.WebChromeClient.FileChooserParams params) {
                    mFileCallback = callback;
                    try {
                        Intent intent = params.createIntent();
                        startActivityForResult(intent, REQ_FILE_CHOOSER);
                        App.log("FILE_CHOOSER: picker aperto");
                        return true;
                    } catch (Exception e) {
                        App.log("FILE_CHOOSER errore: " + e);
                        mFileCallback = null;
                        return false;
                    }
                }
            });
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setLoadWithOverviewMode(true);
            ws.setUseWideViewPort(true);
            // Niente cache HTTP: la pagina e le sue risposte API devono essere sempre fresche
            ws.setCacheMode(WebSettings.LOAD_NO_CACHE);

            // Download: http/https -> DownloadManager; blob -> estrazione via JS
            webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
                App.log("DOWNLOAD requested: url=" + url
                        + " disp=" + contentDisposition
                        + " mime=" + mimeType
                        + " len=" + contentLength);
                if (url == null) return;
                // Chromium chiama il listener due volte per lo stesso download:
                // ignora i duplicati entro 5 secondi
                String key = url + "|" + contentLength;
                long now = System.currentTimeMillis();
                synchronized (mRecentDownloads) {
                    mRecentDownloads.removeIf(s -> now - Long.parseLong(s.substring(s.lastIndexOf('|') + 1)) > 5000);
                    for (String s : mRecentDownloads) {
                        if (s.startsWith(key + "|")) return;
                    }
                    mRecentDownloads.add(key + "|" + now);
                }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    startHttpDownload(url, contentDisposition, mimeType);
                } else if (url.startsWith("blob:")) {
                    // Fallback: l'intercettazione JS dovrebbe averlo gestito prima;
                    // se siamo qui, proviamo a estrarre dal blob URL
                    String name = nameFromDisposition(contentDisposition);
                    startBlobFromUrl(url, name != null ? name : "download.bin", mimeType);
                } else {
                    App.log("DOWNLOAD ignorato (schema non gestito): " + url);
                }
            });

            // Ponte JS per i download blob: la pagina ci passa il Blob e il nome
            webView.addJavascriptInterface(new JsBridge(), "UnslothBridge");

            editHost = findViewById(R.id.edit_host);
        editDdns = findViewById(R.id.edit_ddns);
            editPort = findViewById(R.id.edit_port);
            // Porta predefinita 8888: se il campo resta vuoto viene usata,
            // e nel campo compare in grigio chiaro come suggerimento.
            editPort.setHint("8888");
            editPort.setHintTextColor(android.graphics.Color.LTGRAY);
            optionsPanel = findViewById(R.id.options_panel);
            switchScreenOn = findViewById(R.id.switch_screen_on);
            switchWakeScreen = findViewById(R.id.switch_wake_screen);
            errorPanel = findViewById(R.id.error_panel);
            errorText = findViewById(R.id.error_text);
            logPanel = findViewById(R.id.log_panel);
            creditsPanel = findViewById(R.id.credits_panel);
            logText = findViewById(R.id.log_text);
            gestureStrip = findViewById(R.id.gesture_strip);
            // v2: banner nuova versione (visibile solo se GitHub ha una release
            // più recente di APP_VERSION).
            updateBanner = findViewById(R.id.update_banner);
            updateText = findViewById(R.id.update_text);
            btnUpdateDownload = findViewById(R.id.btn_update_download);
            btnUpdateDownload.setOnClickListener(v -> startUpdate());
            updateStatus = findViewById(R.id.update_status);
            btnCheckUpdates = findViewById(R.id.btn_check_updates);
            btnCheckUpdates.setOnClickListener(v -> manualUpdateCheck());
            // v3.4: banner in-app "risposta pronta": tap -> apre la chat
            // all'ultimo messaggio; X -> nasconde solo il banner.
            responseBanner = findViewById(R.id.response_ready_banner);
            responseBannerTitle = findViewById(R.id.response_ready_title);
            responseBannerSub = findViewById(R.id.response_ready_sub);
            View responseClose = findViewById(R.id.response_ready_close);
            if (responseBanner != null) {
                responseBanner.setOnClickListener(v -> {
                    String tid = mResponseBannerThreadId;
                    dismissResponseReadyBanner();
                    if (tid != null && !tid.isEmpty()) {
                        openThreadAtLastMessage(tid);
                    }
                });
            }
            if (responseClose != null) {
                responseClose.setOnClickListener(v -> dismissResponseReadyBanner());
            }
            // 3.5: banner in-app "conferma utente": tap -> apre la chat
            // all'ultimo messaggio; X -> nasconde solo il banner.
            approvalBanner = findViewById(R.id.approval_banner);
            approvalSub = findViewById(R.id.approval_sub);
            View approvalClose = findViewById(R.id.approval_close);
            if (approvalBanner != null) {
                approvalBanner.setOnClickListener(v -> {
                    String tid = mApprovalBannerThreadId;
                    dismissApprovalBanner();
                    cancelApprovalNotification();
                    if (tid != null && !tid.isEmpty()) {
                        openThreadAtLastMessage(tid);
                    }
                });
            }
            if (approvalClose != null) {
                approvalClose.setOnClickListener(v -> dismissApprovalBanner());
            }
            // v3.0.1: link pagina Credits bianchi in dark (il jar di build non
            // ha l'attributo android:textLinkColor: lo imposto qui).
            creditContact = findViewById(R.id.credit_contact);
            creditVersion = findViewById(R.id.credit_version);
            if (creditVersion != null) {
                creditVersion.setText("v" + APP_VERSION);
            }
            if (creditContact != null) {
                creditContact.setLinkTextColor(getResources().getColor(R.color.credit_link));
            }
            // v3.5: bottone "Changelog" nella pagina Credits ->
            // CHANGELOG.md su GitHub (stile outlined, testo @color/credit_link;
            // TextView cliccabile — pattern credit_github_link).
            creditChangelog = findViewById(R.id.credit_changelog);
            if (creditChangelog != null) {
                creditChangelog.setOnClickListener(v -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse(CHANGELOG_GITHUB_URL)));
                    } catch (Exception e) {
                        Toast.makeText(this, "No browser available",
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
            // v3.4: icona GitHub + "GitHub repo" -> home della repo GitHub.
            View creditGithub = findViewById(R.id.credit_github_link);
            if (creditGithub != null) {
                creditGithub.setOnClickListener(v -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse(GITHUB_REPO_URL)));
                    } catch (Exception e) {
                        Toast.makeText(this, "No browser available",
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
            changelogPanel = findViewById(R.id.changelog_panel);
            View btnCloseChangelog = findViewById(R.id.btn_close_changelog);
            btnCloseChangelog.setOnClickListener(v -> hideChangelog());
            App.log("MainActivity.onCreate: view trovati (versione " + APP_VERSION + ")");


            // Opzione schermo sempre acceso (default: on, comportamento attuale)
            mScreenOnEnabled = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("screen_on", true);
            switchScreenOn.setChecked(mScreenOnEnabled);
            switchScreenOn.setOnCheckedChangeListener((v, checked) -> {
                mScreenOnEnabled = checked;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("screen_on", checked).apply();
                if (checked) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                App.log("OPZIONI schermo sempre acceso: " + (checked ? "on" : "off"));
            });

            // Opzione "accendi schermo": se attiva, lo schermo si accende
            // per pochi secondi quando la risposta e' pronta (GenService).
            boolean mWakeScreenEnabled = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("wake_screen", true);
            if (switchWakeScreen != null) {
                switchWakeScreen.setChecked(mWakeScreenEnabled);
                switchWakeScreen.setOnCheckedChangeListener((v, checked) -> {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("wake_screen", checked).apply();
                    App.log("OPZIONI accendi schermo: " + (checked ? "on" : "off"));
                });
            }

            // Opzione log on/off (default: on). Off = niente scrittura di
            // crash.log (il crash handler scrive sempre) e il pulsante Log
            // nel drawer scompare.
            final SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean logEnabled = prefs.getBoolean("log_enabled", true);
            App.logEnabled = logEnabled;
            switchLog = findViewById(R.id.switch_log);
            btnLogRow = findViewById(R.id.btn_log);
            btnLogRow.setVisibility(logEnabled ? View.VISIBLE : View.GONE);
            switchLog.setChecked(logEnabled);
            // v2.9: svuota crash.log anche dal pannello Options (stesso handler
            // del tasto del pannello Log). Lo si vede solo se il Log e' attivo.
            final View btnClearLogOptions = findViewById(R.id.btn_clear_log_options);
            btnClearLogOptions.setVisibility(logEnabled ? View.VISIBLE : View.GONE);
            btnClearLogOptions.setOnClickListener(v -> clearLog());
            switchLog.setOnCheckedChangeListener((v, checked) -> {
                App.logEnabled = checked;
                prefs.edit().putBoolean("log_enabled", checked).apply();
                btnLogRow.setVisibility(checked ? View.VISIBLE : View.GONE);
                btnClearLogOptions.setVisibility(checked ? View.VISIBLE : View.GONE);
                App.log("OPZIONI log: " + (checked ? "on" : "off"));
            });

            // Selettore lingua: Automatica / Italiano / Inglese. Al cambio
            // salvo il pref e faccio recreate() per riapplicare la lingua
            // a tutto il layout.
            spinnerLang = findViewById(R.id.spinner_lang);
            ArrayAdapter<CharSequence> langAdapter = ArrayAdapter.createFromResource(
                    this, R.array.lang_options, android.R.layout.simple_spinner_item);
            langAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinnerLang.setAdapter(langAdapter);
            int langPos = "it".equals(mLang) ? 1 : ("en".equals(mLang) ? 2 : 0);
            spinnerLang.setSelection(langPos);
            spinnerLang.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    String l = position == 1 ? "it" : (position == 2 ? "en" : "auto");
                    if (l.equals(mLang)) return; // selezione iniziale: niente recreate
                    mLang = l;
                    prefs.edit().putString("lang", l).apply();
                    App.log("OPZIONI lingua: " + l);
                    recreate();
                }
                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });

            // v3.0: tema (Chiaro/Scuro/Sistema). Al cambio:
            // 1) prefs,
            // 2) injectAppearanceJs: scrive localStorage.theme (e
            //    localStorage.palette) nella pagina Studio (theme-boot.js
            //    li applica al primo paint, anche dopo il reload che
            //    segue il recreate),
            // 3) setDefaultNightMode: ricrea l'activity (comportamento
            //    di AppCompat) e il chrome nativo riparte in dark/light.
            spinnerTheme = findViewById(R.id.spinner_theme);
            ArrayAdapter<CharSequence> themeAdapter = ArrayAdapter.createFromResource(
                    this, R.array.theme_options, android.R.layout.simple_spinner_item);
            themeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinnerTheme.setAdapter(themeAdapter);
            int themePos = "light".equals(mTheme) ? 0 : ("dark".equals(mTheme) ? 1 : 2);
            spinnerTheme.setSelection(themePos);
            spinnerTheme.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    String t = position == 0 ? "light" : (position == 1 ? "dark" : "system");
                    if (t.equals(mTheme)) return; // selezione iniziale: niente cambio
                    mTheme = t;
                    prefs.edit().putString("theme", t).apply();
                    App.log("OPZIONI tema: " + t);
                    injectAppearanceJs();
                    AppCompatDelegate.setDefaultNightMode(App.nightModeFor(t));
                }
                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });

            // v3.0: palette della pagina Studio. Al cambio: prefs +
            // localStorage.palette (theme-boot.js applica data-palette su
            // <html> al load; l'iniezione qui sotto applica anche subito
            // l'attributo CSS alla pagina gia' aperta).
            spinnerPalette = findViewById(R.id.spinner_palette);
            ArrayAdapter<CharSequence> paletteAdapter = ArrayAdapter.createFromResource(
                    this, R.array.palette_options, android.R.layout.simple_spinner_item);
            paletteAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinnerPalette.setAdapter(paletteAdapter);
            spinnerPalette.setSelection(palettePos(mPalette));
            spinnerPalette.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                    String p = (position >= 0 && position < PALETTE_IDS.length)
                            ? PALETTE_IDS[position] : "standard";
                    if (p.equals(mPalette)) return; // selezione iniziale: niente cambio
                    mPalette = p;
                    prefs.edit().putString("palette", p).apply();
                    App.log("OPZIONI palette: " + p);
                    injectAppearanceJs();
                }
                @Override
                public void onNothingSelected(android.widget.AdapterView<?> parent) {
                }
            });

            // Download del log: FileProvider (gia' nel manifest) + intent
            // ACTION_SEND con chooser, cosi il file si allega a email/issue.
            View btnDownloadLog = findViewById(R.id.btn_download_log);
            btnDownloadLog.setOnClickListener(v -> saveLogToDownloads());
            // v2.9: svuota crash.log dal pannello Log.
            View btnClearLog = findViewById(R.id.btn_clear_log);
            btnClearLog.setOnClickListener(v -> clearLog());
        } catch (Exception e) {
            App.log("MainActivity.onCreate: findViewById FAILED: " + e.getMessage());
            throw e;
        }

        ImageView btnMenu = findViewById(R.id.btn_menu);
        btnMenu.setOnClickListener(v -> drawerLayout.openDrawer(Gravity.START));
        View btnChat = findViewById(R.id.btn_chat);
        btnChat.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            hideKeyboard();
            lockKeyboardSoon(); // v3.3: chiusa anche se la SPA rifocalizza il composer (focusin listener)
            if (currentUrl == null) return;
            mErrorActive = false;
            errorPanel.setVisibility(View.GONE);
            logPanel.setVisibility(View.GONE);
            creditsPanel.setVisibility(View.GONE);
            optionsPanel.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            updateBar();
            // v3.1: apri DIRETTAMENTE l'ultima chat (mLastThread, seguita dal
            // bridge reportUrl/reportNewThread e salvata nei prefs). goBack
            // seguiva la cronologia WebView dell'SPA, che spesso portava su
            // una pagina "chat nuova" (?new=<nonce>) e cosi' si apriva una
            // chat nuova invece dell'ultima.
            String last = (mLastThread != null) ? mLastThread : "";
            boolean alreadyOn = false;
            if (!last.isEmpty()) {
                try {
                    String u = mPageUrl;
                    if (u != null) {
                        Uri uu = Uri.parse(u);
                        String q = uu.getQueryParameter("thread");
                        alreadyOn = last.equals(q);
                    }
                } catch (Exception e) {
                }
            }
            if (alreadyOn) {
                App.log("CHAT: gia' sull'ultima chat " + last);
                return;
            }
            if (!last.isEmpty()) {
                try {
                    App.log("CHAT: apri ultima chat " + last);
                    webView.loadUrl(currentUrl + "/chat?thread="
                            + java.net.URLEncoder.encode(last, "UTF-8"));
                } catch (Exception e) {
                    App.log("CHAT: errore nav " + e.getMessage());
                }
                return;
            }
            if (webView.canGoBack()) {
                App.log("CHAT: niente thread noto, goBack");
                webView.goBack();
            } else {
                // Niente cronologia: torna alla pagina iniziale di Unsloth
                App.log("CHAT: niente cronologia -> home " + currentUrl);
                webView.loadUrl(currentUrl);
            }
        });
        // v2.6: "Progetti e sessioni": chiude il drawer dell'app e apre la barra
        // laterale sinistra dell'SPA (lista di tutte le chat e i progetti),
        // cliccando il bottone "Open sidebar" dell'SPA stesso.
        View btnProjectsSessions = findViewById(R.id.btn_projects_sessions);
        btnProjectsSessions.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            if (isInChatView()) {
                openSpaSidebarDelayed(0);
            } else {
                // Fuori da una chat (log, pannello, pagina interna): apri una nuova
                // chat e, quando la pagina e' pronta, apri la barra (come in chat).
                mAutoOpenSidebarTs = System.currentTimeMillis();
                openSpaPage("/chat?new=" + java.util.UUID.randomUUID());
            }
        });
        // v2.5: voci del drawer sulle pagine SPA di Studio (route verificate nel
        // frontend: /hub = hub dei modelli, /images = immagini, /settings =
        // impostazioni; la chat nuova e' /chat?new=<nonce>, come il bottone
        // "New chat" dell'SPA).
        View btnNewChat = findViewById(R.id.btn_newchat);
        btnNewChat.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openSpaPage("/chat?new=" + java.util.UUID.randomUUID());
        });
        View btnModelHub = findViewById(R.id.btn_modelhub);
        btnModelHub.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openSpaPage("/hub");
        });
        View btnImages = findViewById(R.id.btn_images);
        btnImages.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openSpaPage("/images");
        });
        View btnStudioSettings = findViewById(R.id.btn_studio_settings);
        btnStudioSettings.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openSpaPage("/settings");
        });
        View btnSettings = findViewById(R.id.btn_settings);
        btnSettings.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openOptions();
        });
        View btnLog = findViewById(R.id.btn_log);
        btnLog.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            showLog();
        });
        View btnCredits = findViewById(R.id.btn_credits);
        btnCredits.setOnClickListener(v -> {
            drawerLayout.closeDrawer(Gravity.START);
            openCredits();
        });

        // Icona di ricarica a destra nella barra: ricarica la pagina corrente
        // senza cache (tipo Ctrl+F5). Visibile solo dentro la chat/Unsloth
        // (la gestisce updateBar in base ai pannelli attivi).
        btnReload = findViewById(R.id.btn_reload);
        btnReload.setOnClickListener(v -> {
            if (webView.getVisibility() != View.VISIBLE) return;
            String u = webView.getUrl();
            if (u == null) return;
            App.log("RELOAD: pagina corrente senza cache " + u);
            webView.clearCache(true);
            loadWithWiFiWatchdog(u);
        });

        Button btnConnect = findViewById(R.id.btn_connect);
        btnConnect.setOnClickListener(v -> connectFromSettings());
        mBtnRetry = (Button) findViewById(R.id.btn_retry);
        mBtnRetry.setOnClickListener(v -> {
            // Riprova usa l'indirizzo scritto nel campo Opzioni, se c'è uno
            // valido: cosi un indirizzo appena modificato (ma non ancora con
            // "Salva e connetti") viene provato al posto dell'ultimo.
            String h = editHost.getText().toString().trim();
            String d = editDdns.getText().toString().trim();
            String p = editPort.getText().toString().trim();
            if (p.isEmpty()) p = "8888";
            if ((!h.isEmpty() || !d.isEmpty()) && p.matches("[0-9]+")
                    && Integer.parseInt(p) >= 1 && Integer.parseInt(p) <= 65535) {
                saveAndConnect(h, d, p);
            } else if (currentUrl != null) {
                mErrorActive = false;
                errorPanel.setVisibility(View.GONE);
                logPanel.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                updateBar();
                loadWithWiFiWatchdog(currentUrl);
            }
        });

        // Barra che si nasconde quando scorri la pagina verso il basso
        webView.setOnScrollListener((newScrollX, newScrollY, oldScrollY, scrollYRange) -> {
            mScrollY = newScrollY;
            updateBar();
        });

        // Striscia trasparente in alto: swipe verso il basso per far riapparire la barra
        float density = getResources().getDisplayMetrics().density;
        gestureStrip.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mSwipeStartY = ev.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (mSwipeStartY >= 0 && ev.getY() - mSwipeStartY > 30 * density) {
                        showBar();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    mSwipeStartY = -1;
                    return true;
            }
            return true;
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return false;
                }
                return true;
            }

            // Diagnostica: logga ogni richiesta di rete per identificare l'API dei messaggi
            // del thread e la richiesta della generazione. Ritorna null = comportamento normale.
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    Uri u = request.getUrl();
                    String sc = u.getScheme();
                    if ("http".equalsIgnoreCase(sc) || "https".equalsIgnoreCase(sc)) {
                        App.log("REQ " + request.getMethod() + " " + u.toString());
                        String uStr = u.toString();
                        // Cattura l'id del thread corrente dalle richieste API
                        // (/api/chat/threads/<tid>/...): serve a GenService per
                        // monitorare il run nel thread giusto.
                        int ti = uStr.indexOf("/api/chat/threads/");
                        if (ti >= 0) {
                            String rest = uStr.substring(ti + "/api/chat/threads/".length());
                            int tj = rest.indexOf('/');
                            if (tj > 0) {
                                String tid = rest.substring(0, tj);
                                if (!tid.isEmpty() && !tid.equals("undefined")) {
                                    getSharedPreferences(PREFS, MODE_PRIVATE)
                                            .edit().putString("current_thread", tid).apply();
                                }
                            }
                        }
                        // Studio avvia una generazione con POST /api/inference/chat-runs (crea il run).
                        // Il polling dei token e' /chat-runs/<id>/events?after=N; il cancel e' /chat-runs/<id>/cancel.
                        // v3.5.1: l'inferenza puo' anche partire con POST /v1/chat/completions
                        // (app desktop; e probabilmente la SPA mobile: 0 chat-runs e 106 /v1/chat/completions
                        // nel log del 25/11). In entrambi i casi questo telefono ha avviato la generazione:
                        // mGenStartMs ( finestra isRecentGen ) segna il tempo di avvio, e GenService,
                        // che monitora solo i chat-runs, parte solo per il POST chat-runs.
                        boolean isChatRunPost = "POST".equalsIgnoreCase(request.getMethod())
                                && uStr.contains("/api/inference/chat-runs")
                                && !uStr.contains("/events")
                                && !uStr.contains("/cancel");
                        boolean isV1CompletionPost = "POST".equalsIgnoreCase(request.getMethod())
                                && uStr.contains("/v1/chat/completions")
                                && !uStr.contains("/events")
                                && !uStr.contains("/cancel");
                        if (isChatRunPost || isV1CompletionPost) {
                            mRunStartedInThisProcess = true;
                            mGenStartMs = System.currentTimeMillis();
                            // v3.6.2: il thread in cui parte la generazione (anche
                            // per i run /v1/chat/completions, che non passano dal
                            // polling /events): serve al riconoscimento "mio" nel
                            // poll e al banner "risposta pronta" quando il run e' in corso.
                            mMyRunThreadId = currentThreadId();
                            // v3.5.1: persisto anche il timestamp: se il processo
                            // viene ucciso a meta' run e l'app si riavvia, isRecentGen()
                            // lo vede dai prefs e il run resta riconosciuto come mio.
                            getSharedPreferences(PREFS, MODE_PRIVATE)
                                    .edit().putLong("gen_start_ms", mGenStartMs)
                                    .putString("my_run_thread", mMyRunThreadId).apply();
                            // La generazione parte ORA: avvio GenService subito
                            // (notifica persistente "generazione in corso" e
                            // keep-alive anche se l'app va in background).
                            // Solo per i chat-runs: un run /v1/chat/completions
                            // non ha id chat-run da monitorare (GenService non
                            // avrebbe niente da fare e smetterebbe subito).
                            if (isChatRunPost) {
                                startGenServiceNow();
                            }
                        }
                        // Studio, dopo il POST chat-runs, fa polling
                        // /chat-runs/<runId>/events: quell'id e' il "run mio",
                        // salvato (anche in prefs) per il poll /active: cosi un
                        // run lungo partito da qui non diventa "cross-client".
                        int evi = uStr.indexOf("/api/inference/chat-runs/");
                        if (evi >= 0 && uStr.contains("/events")) {
                            String rest2 = uStr.substring(evi + "/api/inference/chat-runs/".length());
                            int ej = rest2.indexOf('/');
                            if (ej > 0) {
                                String rid = rest2.substring(0, ej);
                                if (!rid.isEmpty() && !rid.equals("undefined")) {
                                    mRunStartedInThisProcess = true;
                                    mMyRunId = rid;
                                    mMyRunThreadId = currentThreadId();
                                    getSharedPreferences(PREFS, MODE_PRIVATE)
                                            .edit().putString("my_run_id", rid)
                                            .putString("my_run_thread", mMyRunThreadId)
                                            .apply();
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    // ignora
                }
                return null;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                App.log("onReceivedError: mainFrame=" + request.isForMainFrame()
                        + " desc=" + (error != null && error.getDescription() != null ? error.getDescription() : "null"));
                if (request.isForMainFrame()) {
                    cancelWiFiWatchdog();
                    // WiFi non di casa: se l'IP configurato non risponde,
                    // passa automaticamente al DDNS (niente pannello errore).
                    if (tryFallbackToDdns()) return;
                    showError(error);
                }
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                mPageUrl = url;
                if (mAutoOpenSidebarTs != 0 && (url == null || !url.contains("/chat"))) {
                    mAutoOpenSidebarTs = 0;
                }
                injectBlobInterceptor();
                injectUrlReporter();
                injectComposerGuard();
                injectWarningHider();
                injectBranchLatestJs();
                // v3.0: applica tema e palette alla pagina (best effort:
                // anche se l'iniezione atterra nel documento precedente,
                // localStorage e' per-origin e resta).
                injectAppearanceJs();
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                mPageUrl = url;
                App.log("onPageCommitVisible: " + url);
                mScrollY = 0;
                if (!mErrorActive) {
                    errorPanel.setVisibility(View.GONE);
                }
                updateBar();
                // Doppo il commit il documento in memoria e' quello nuovo
                // e completo: l'iniezione ritardata tocca sempre la pagina
                // vera (le iniezioni di onPageStarted finiscono spesso nel
                // documento precedente, che muore col cambio). La guardia
                // window.__unslothToastGuard evita i doppi.
                new android.os.Handler(getMainLooper())
                        .postDelayed(MainActivity.this::injectWarningHider, 500);
                // v3.5.1: il picker delle versioni, rileggo dopo la pagina vera.
                new android.os.Handler(getMainLooper())
                        .postDelayed(MainActivity.this::injectBranchLatestJs, 500);
                // v3.0: backstop di tema e palette (doppia sicurezza sul
                // localStorage dopo eventuali clearCache(true)).
                new android.os.Handler(getMainLooper())
                        .postDelayed(MainActivity.this::injectAppearanceJs, 500);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                mPageUrl = url;
                cancelWiFiWatchdog();
                syncTokensFromPage();
                injectWarningHider();
                injectBranchLatestJs();
                // Banner in-app: se sto in chat del thread, sparisce.
                if (!mResponseBannerThreadId.isEmpty() && mResponseBannerThreadId.equals(currentThreadId())) {
                    dismissResponseReadyBanner();
                }
                if (!mApprovalBannerThreadId.isEmpty() && mApprovalBannerThreadId.equals(currentThreadId())) {
                    dismissApprovalBanner();
                }
                // Cold-start da tap sulla notifica: se c'e' un thread target,
                // navigazione diretta immediatamente (senza aspettare
                // autoOpenPending/healAndOpenLive). Il thread target viene
                // consumato qui perche' openLiveThread poi non lo usa.
                if (mTargetFromNotification && mTargetThreadId != null && !mTargetThreadId.isEmpty()) {
                    final String fid = mTargetThreadId;
                    mTargetThreadId = "";
                    mTargetFromNotification = false;
                    App.log("OPEN-THREAD: cold-start navigazione diretta " + fid);
                    if (currentUrl != null && !currentUrl.isEmpty()) {
                        try {
                            String target = currentUrl + "/chat?thread="
                                    + java.net.URLEncoder.encode(fid, "UTF-8");
                            App.log("OPEN-THREAD: apri " + target);
                            webView.loadUrl(target);
                            scrollToBottomAfterLoad();
                        } catch (Exception e) {
                            App.log("OPEN-THREAD: errore " + e.getMessage());
                        }
                    } else {
                        App.log("OPEN-THREAD: currentUrl assente, resto dove sono");
                    }
                    mAutoOpenPending = false;
                    return;
                }
                if (mAutoOpenPending && url != null && !url.contains("/login")) {
                    mAutoOpenPending = false;
                    healAndOpenLive();
                }
                if (mAutoOpenSidebarTs != 0 && url != null && !url.contains("/login")
                        && (System.currentTimeMillis() - mAutoOpenSidebarTs < 30000)) {
                    mAutoOpenSidebarTs = 0;
                    openSpaSidebarDelayed(0);
                }
                restoreScrollIfResuming(url);
                if (url != null && url.contains("/chat")) lockKeyboardSoon(); // v3.3: chiusa anche se la SPA rifocalizza il composer
                else hideKeyboardSoon();
            }
        });

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        mLastThread = prefs.getString("last_thread", null);
        // Run avviato dalla sessione precedente, ancora attivo: riapendolo
        // l'app lo riconosce come "mio" (niente banner cross-client).
        mMyRunId = prefs.getString("my_run_id", null);
        mMyRunThreadId = prefs.getString("my_run_thread", null);
        // v3.5.1: il timestamp di avvio persisto anche per i run /v1/chat/completions
        // (che non hanno mostrato alcun id): ripristinare lo rende isRecentGen() vero
        // anche se il processo e' stato ucciso a meta' run.
        mGenStartMs = prefs.getLong("gen_start_ms", 0);
        setupNetworkCallback();
        String ip = prefs.getString("host", "");
        String ddns = prefs.getString("ddns", "");
        String port = prefs.getString("port", "8888");
        App.log("MainActivity.onCreate: prefs ip=" + ip + " ddns=" + ddns + " port=" + port);
        if (!ip.isEmpty() || !ddns.isEmpty()) {
            editHost.setText(ip);
            editDdns.setText(ddns);
            editPort.setText(port);
            connect(ip, ddns, port);
        } else {
            Toast.makeText(this, getString(R.string.no_address_set),
                    Toast.LENGTH_LONG).show();
            openOptions();
        }
        // v3.0.1: prima apertura di una versione nuova (o installazione da
        // zero): mostra il pannello changelog una volta per versionCode.
        try {
            int currentVc = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionCode;
            SharedPreferences prefsVc = getSharedPreferences(PREFS, MODE_PRIVATE);
            int shownVc = prefsVc.getInt("changelog_shown_vc", -1);
            if (shownVc != currentVc) {
                prefsVc.edit().putInt("changelog_shown_vc", currentVc).apply();
                TextView ct = findViewById(R.id.changelog_title);
                ct.setText("Changelog " + APP_VERSION);
                TextView cx = findViewById(R.id.changelog_text);
                cx.setText(getString(R.string.changelog_current));
                openChangelog();
                App.log("Changelog: prima apertura della versione " + APP_VERSION
                        + " (versionCode " + currentVc + ")");
            }
        } catch (Exception e) {
        }
        App.log("MainActivity.onCreate: FINE - app avviata con successo");
    }

    // Se sto riaprendo l'ultimo thread all'avvio (mScrollRestoreThread),
    // ripristino la posizione di scroll salvata in onPause. Studio puo'
    // renderizzare i messaggi dopo onPageFinished: ripeto il scrollTo a
    // intervalli (1.5-10 s); l'ultima chiamata vince. Una sola volta per
    // connessione.
    private void restoreScrollIfResuming(String url) {
        if (mScrollRestoreThread == null || url == null) return;
        int i = url.indexOf("thread=");
        if (i < 0) return;
        i += 7;
        int j = url.indexOf('&', i);
        String id = j > 0 ? url.substring(i, j) : url.substring(i);
        try {
            id = java.net.URLDecoder.decode(id, "UTF-8");
        } catch (Exception ignored) {
        }
        if (!id.equals(mScrollRestoreThread)) return;
        final String tid = id;
        mScrollRestoreThread = null; // consumato: una volta per connessione
        final long y = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("scroll_" + tid, 0);
        if (y <= 0) return;
        final int yv = (int) y;
        final android.os.Handler h = new android.os.Handler(getMainLooper());
        long[] delays = {1500L, 3000L, 5000L, 8000L, 10000L};
        for (long d : delays) {
            h.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        webView.evaluateJavascript("window.scrollTo(0," + yv + ")", null);
                    } catch (Exception e) {
                        // ignora
                    }
                }
            }, d);
        }
        App.log("SCROLL-RESTORE: thread " + tid + " a y=" + yv);
    }

    // v3.4: apre la chat del thread (tap banner in-app o tap notifica) e la
    // porta all'ultimo messaggio: scroll nativo + JS con retry, perche' la SPA
    // renderizza i messaggi dopo il caricamento.
    private void openThreadAtLastMessage(String tid) {
        if (tid == null || tid.isEmpty()) return;
        dismissResponseReadyBanner();
        // Conferma utente: se il banner in-app e' per lo stesso thread, sparisce
        // e la heads-up del sistema (id 3) non resta da sola.
        if (!mApprovalBannerThreadId.isEmpty() && mApprovalBannerThreadId.equals(tid)) {
            dismissApprovalBanner();
            cancelApprovalNotification();
        }
        // Notifica heads-up esterna: al tap su banner in-app o su notifica
        // esterna, la heads-up del sistema sparisce (non resta in mezzo allo
        // schermo mentre apriamo la chat).
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(2);
        } catch (Exception ignored) {
        }
        String curTid = currentThreadId();
        mErrorActive = false;
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        creditsPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.GONE);
        if (changelogPanel != null) changelogPanel.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        updateBar();
        hideKeyboard();
        lockKeyboardSoon();
        // Il tap sulla notifica porta direttamente all'ultimo messaggio:
        // azzero la posizione salvata di questo thread, cosi' il ripristino
        // non riporta a una posizione vecchia.
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove("scroll_" + tid).apply();
        } catch (Exception ignored) {
        }
        if (tid.equals(curTid)) {
            scrollToBottomAfterLoad();
            return;
        }
        if (currentUrl != null && !currentUrl.isEmpty()) {
            try {
                String target = currentUrl + "/chat?thread="
                        + java.net.URLEncoder.encode(tid, "UTF-8");
                App.log("OPEN-THREAD: apri " + target);
                webView.loadUrl(target);
                scrollToBottomAfterLoad();
            } catch (java.io.UnsupportedEncodingException e) {
                App.log("OPEN-THREAD: errore encode " + e.getMessage());
            }
        }
    }

    // v3.4: scroll alla fine dei messaggi (WebView window-scroll + viewport
    // interna di Studio), con retry ritardati perche' la SPA renderizza
    // dopo il caricamento.
    private void scrollToBottomAfterLoad() {
        android.os.Handler h = new android.os.Handler(getMainLooper());
        long[] delays = {600L, 1200L, 2500L, 4500L};
        for (long d : delays) {
            h.postDelayed(() -> {
                try {
                    webView.evaluateJavascript("(function(){"
                            + "var vp=document.querySelector('.aui-thread-viewport');"
                            + "if(vp){vp.scrollTop=vp.scrollHeight;}"
                            + "var de=document.documentElement;"
                            + "window.scrollTo(0,de.scrollHeight);"
                            + "var bd=document.body;"
                            + "if(bd&&bd.scrollHeight>de.scrollHeight)window.scrollTo(0,bd.scrollHeight);"
                            + "})();", null);
                } catch (Exception ignored) {
                }
            }, d);
        }
    }

    // v3.4: banner in-app "risposta pronta". Mostrato quando una generazione
    // finisce (proprio o di un altro client). Tap -> apre la chat all'ultimo
    // messaggio; X -> nasconde solo il banner.
    private void showResponseReadyBanner(String tid, String title) {
        showResponseReadyBanner(tid, title, 0);
    }

    // v3.8: mode 0 ok, 1 finito dopo errore+retry, 2 finito con errore —
    // stesso modo della notifica: titolo e suffisso del banner seguono il
    // run (13/12, Mattia: «gestisci solo la prima» asimmetria).
    private void showResponseReadyBanner(String tid, String title, int mode) {
        if (responseBanner == null || tid == null || tid.isEmpty()) {
            App.log("BANNER: saltato (view/tid nulli)");
            return;
        }
        // Se l'app e' in secondo piano, la "risposta pronta" la mostra solo
        // la notifica Android (GenService): il banner in-app resta nascosto.
        boolean foreground = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("app_foreground", false);
        if (!foreground) {
            App.log("BANNER: saltato, app non in primo piano (tocca la notifica)");
            return;
        }
        if (responseBanner.getVisibility() == View.VISIBLE && tid.equals(mResponseBannerThreadId)) {
            App.log("BANNER: gia' visibile per lo stesso thread");
            return;
        }
        // v3.8.1: stessa chat = nessun banner (Mattia 14/12): se il run è
        // finito sulla chat gia' aperta a video, la risposta e' davanti
        // agli occhi e il segnale e' superfluo. La decisione si prende solo
        // sul parametro `thread` dell'URL della pagina (aggiornato a ogni
        // navigazione, pushState compreso via reportUrl): parametro vuoto
        // = lista chat / vista ignota, non la stessa chat, il banner resta
        // (conserva i fix del 13/12: run su thread diverso e banner dal
        // service). Niente fallback in prefs: portava il thread d'origine
        // anche quando l'utente era altrove.
        String urlTid = threadIdFromPageUrl();
        if (!urlTid.isEmpty() && urlTid.equals(tid)) {
            App.log("BANNER: stesso thread, niente banner");
            return;
        }
        // v3.8.2: chat nuova - Studio tiene l'URL su ?new=<nonce> e l'id del
        // thread non ci finisce mai (nota v2.5 in injectUrlReporter), quindi
        // urlTid resta vuoto e la guardia qui sopra non basta: la stessa chat
        // si riconosce dalla coppia nonce->thread registrata da NEW-THREAD
        // (reportNewThread), confrontata con l'URL corrente della pagina.
        if (urlTid.isEmpty()) {
            String nonce = newChatIdFromPageUrl();
            if (!nonce.isEmpty()) {
                String pairNonce = getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getString("newchat_uuid", "");
                String pairTid = getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getString("newchat_tid", "");
                if (nonce.equals(pairNonce) && tid.equals(pairTid)) {
                    App.log("BANNER: stesso thread (chat nuova), niente banner");
                    return;
                }
            }
        }
        // Banner in-app visibile: la notifica heads-up del sistema (id 2)
        // va via - il banner in-app e' la sola fonte di "risposta pronta"
        // che si vede quando l'app e' in primo piano.
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(2);
        } catch (Exception ignored) {
        }
        mResponseBannerThreadId = tid;
        if (responseBannerTitle != null) {
            responseBannerTitle.setText(mode == 2
                    ? R.string.banner_ready_title_error
                    : R.string.channel_done);
        }
        if (responseBannerSub != null) {
            String base = (title == null || title.isEmpty())
                    ? getString(R.string.banner_ready_sub_default)
                    : "\u00ab" + title + "\u00bb";
            String suffix = mode == 2
                    ? getString(R.string.notif_ready_suffix_error)
                    : (mode == 1 ? getString(R.string.notif_ready_suffix_retry) : "");
            responseBannerSub.setText(base + suffix);
        }
        responseBanner.setVisibility(View.VISIBLE);
        updateBar();
    }

    private void dismissResponseReadyBanner() {
        if (responseBanner != null) responseBanner.setVisibility(View.GONE);
        mResponseBannerThreadId = "";
        updateBar();
    }

    // 3.5: banner in-app "conferma utente": tap -> apre la chat all'ultimo
    // messaggio; X -> nasconde solo il banner. Regola come "risposta pronta":
    // solo in primo piano; se siamo gia' nella chat del thread il segnale e'
    // davanti agli occhi, niente banner.
    private void showApprovalBanner(String tid, String title) {
        if (approvalBanner == null || tid == null || tid.isEmpty()) return;
        boolean foreground = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean("app_foreground", false);
        if (!foreground) return;
        if (approvalBanner.getVisibility() == View.VISIBLE && tid.equals(mApprovalBannerThreadId)) return;
        if (tid.equals(currentThreadId())) {
            App.log("APPROVAL: stessa chat, niente banner");
            return;
        }
        // Banner visibile: la heads-up Android (id 3) non deve comparire.
        cancelApprovalNotification();
        mApprovalBannerThreadId = tid;
        if (approvalSub != null) {
            approvalSub.setText((title == null || title.isEmpty())
                    ? getString(R.string.banner_approval_sub_default)
                    : "\u00ab" + title + "\u00bb");
        }
        approvalBanner.setVisibility(View.VISIBLE);
        updateBar();
    }

    private void dismissApprovalBanner() {
        if (approvalBanner != null) approvalBanner.setVisibility(View.GONE);
        mApprovalBannerThreadId = "";
        updateBar();
    }

    private void cancelApprovalNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(3);
        } catch (Exception ignored) {
        }
    }

    // 3.5: rilevamento conferma utente (tool call in attesa di approvazione).
    // Il DOM della pagina mostra i bottoni Allow/Always allow/Deny/Full Access
    // (structured tool-call card); si leggono via evaluateJavascript e si
    // impilano banner/notifica secondo le regole: stesso thread della pagina
    // -> tutto silenziato (lo si vede); primo piano -> banner in-app;
    // background -> solo notifica Android (+ accendi schermo se on).
    private static final String JS_DETECT_APPROVAL =
            "(function(){"
            + "var btns=document.querySelectorAll('button[data-slot=\"button\"]');"
            + "var texts=['Allow','Always allow','Deny','Full Access'];"
            + "for(var i=0;i<btns.length;i++){"
            + "  var t=(btns[i].textContent||'').trim();"
            + "  if(texts.indexOf(t)>=0){"
            + "    var el=btns[i];"
            + "    while(el){"
            + "      var mid=el.getAttribute&&el.getAttribute('data-message-id');"
            + "      if(mid) return {found:true,messageId:mid};"
            + "      el=el.parentElement;"
            + "    }"
            + "    return {found:true,messageId:''};"
            + "  }"
            + "}"
            + "return {found:false};"
            + "})();";

    // Chiamata dal thread di polling a ogni giro. Non blocca nulla: la JS gira
    // sulla UI, il callback (che chiama handleApprovalDetection) arriva
    // sul thread UI.
    private void checkApprovalPending() {
        String url = mPageUrl;
        if (url == null || !url.contains("chat")) return;
        String tid = currentThreadId();
        if (tid == null || tid.isEmpty()) return;
        runOnUiThread(() -> {
            try {
                if (webView == null) return;
                webView.evaluateJavascript(JS_DETECT_APPROVAL, new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        handleApprovalDetection(currentThreadId(), value);
                    }
                });
            } catch (Exception e) {
                App.log("APPROVAL: evaluateJavascript errore " + e.getMessage());
            }
        });
    }

    private void handleApprovalDetection(String tid, String jsonValue) {
        if (tid == null || tid.isEmpty()) return;
        try {
            if (jsonValue == null) return;
            org.json.JSONObject j = new org.json.JSONObject(jsonValue);
            boolean found = j.optBoolean("found");
            String messageId = j.optString("messageId", "");
            if (!found) {
                // Conferma presa/risolta: azzero dedup e nasconde il banner.
                if (!mApprovalShownKey.isEmpty()) {
                    App.log("APPROVAL: conferma presa, azzero dedup");
                    mApprovalShownKey = "";
                    dismissApprovalBanner();
                }
                return;
            }
            // Prima il controllo "gia' nella chat con la conferma pendente":
            // in questo caso niente chiave e nessun segnale (il segnale
            // potrebbe riapparire se l'utente cambia chat). Poi dedup per messageId.
            boolean foreground = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean("app_foreground", false);
            if (foreground && tid.equals(currentThreadId())) {
                // Già nella chat con la conferma pendente: tutto silenziato
                // (niente banner in-app, niente notifica Android, niente wake).
                App.log("APPROVAL: stessa chat, silenziato");
                return;
            }
            String key = tid + ":" + messageId;
            if (key.equals(mApprovalShownKey)) return;
            mApprovalShownKey = key;
            App.log("APPROVAL: found tid=" + tid + " foreground=" + foreground);
            // Notifica/banner immediato con testo di default (quasi in tempo
            // reale): il titolo della chat viene aggiornato dopo.
            showApprovalBanner(tid, "");
            GenService.postApprovalPending(MainActivity.this, tid, "");
            fetchApprovalTitleAsync(tid, messageId);
        } catch (Exception e) {
            App.log("APPROVAL: gestione errore " + e.getMessage());
        }
    }

    // Titolo della chat (opzionale) letto in thread dedicato: il callback di
    // evaluateJavascript gira sul thread UI e una richiesta sincrona si
    // bloccherebbe. Al risveglio del titolo, banner o notifica secondo lo stato
    // attuale.
        // 3.5: il titolo della chat viene dopo la notifica (che già esiste
    // con il testo di default): aggiorna banner e notifica con il titolo
    // reale. Se la conferma è stata presa/risolta o la pagina è cambiata,
    // non aggiorna nulla.
    private void fetchApprovalTitleAsync(final String tid, final String messageId) {
        final String[] titleBox = new String[1];
        new Thread(new Runnable() {
            @Override
            public void run() {
                String title = "";
                try {
                    SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
                    String ip = p.getString("host", "");
                    String ddns = p.getString("ddns", "");
                    String port = p.getString("port", "8888");
                    String tok = p.getString("auth_access", "");
                    if (!((ip.isEmpty() && ddns.isEmpty()) || tok.isEmpty())) {
                        String base = App.baseUrl(App.resolveHost(MainActivity.this, ip, ddns, port), port);
                        title = fetchThreadTitle(base, tok, tid);
                    }
                } catch (Exception ignored) {
                }
                titleBox[0] = title;
                runOnUiThread(() -> {
                    try {
                        String t2 = titleBox[0] != null ? titleBox[0] : "";
                        String key = tid + ":" + messageId;
                        if (!key.equals(mApprovalShownKey)) return;
                        boolean foregroundNow = getSharedPreferences(PREFS, MODE_PRIVATE)
                                .getBoolean("app_foreground", false);
                        boolean sameNow = tid.equals(currentThreadId());
                        if (foregroundNow && sameNow) {
                            // In chat con la conferma: nessun segnale.
                            cancelApprovalNotification();
                            dismissApprovalBanner();
                            App.log("APPROVAL: stessa chat ora, niente da aggiornare");
                            return;
                        }
                        if (foregroundNow) {
                            // Primo piano (altra chat): aggiorna il banner se visibile.
                            if (approvalBanner != null && approvalBanner.getVisibility() == View.VISIBLE
                                    && tid.equals(mApprovalBannerThreadId) && approvalSub != null) {
                                approvalSub.setText((t2 == null || t2.isEmpty())
                                        ? getString(R.string.banner_approval_sub_default)
                                        : "\u00AB" + t2 + "\u00BB");
                            }
                        }
                        // Re-post con titolo reale (stesso id 3): aggiorna la notifica in
                        // background; no-op in primo piano.
                        GenService.postApprovalPending(MainActivity.this, tid, t2);
                    } catch (Exception ignored) {
                    }
                });
            }
        }, "approval-title").start();
    }

    private void showBar() {
        bar.setVisibility(View.VISIBLE);
        gestureStrip.setVisibility(View.GONE);
    }

    private void hideBar() {
        bar.setVisibility(View.GONE);
        if (webView.getVisibility() == View.VISIBLE) {
            gestureStrip.setVisibility(View.VISIBLE);
        }
    }

    private void updateBar() {
        boolean webActive = webView.getVisibility() == View.VISIBLE
                && optionsPanel.getVisibility() != View.VISIBLE
                && errorPanel.getVisibility() != View.VISIBLE
                && logPanel.getVisibility() != View.VISIBLE;
        // Icona di ricarica: solo dentro la chat/Unsloth, non nei pannelli.
        if (btnReload != null) btnReload.setVisibility(webActive ? View.VISIBLE : View.GONE);
        // v2: banner solo sulla schermata principale: nascosto quando un pannello
        // è aperto (altrimenti coprirebbe il contenuto del pannello, es. Credits).
        if (updateBanner != null) {
            updateBanner.setVisibility(mUpdateAvailable && webActive ? View.VISIBLE : View.GONE);
        }
        if (webActive && mScrollY > HIDE_SCROLL_Y) {
            hideBar();
        } else {
            showBar();
        }
    }

    // True se siamo dentro una chat vera (pagina SPA /chat) e nessun pannello locale e' aperto.
    private boolean isInChatView() {
        if (logPanel.getVisibility() == View.VISIBLE
                || optionsPanel.getVisibility() == View.VISIBLE
                || creditsPanel.getVisibility() == View.VISIBLE
                || errorPanel.getVisibility() == View.VISIBLE
                || changelogPanel.getVisibility() == View.VISIBLE) return false;
        if (webView.getVisibility() != View.VISIBLE) return false;
        String url = mPageUrl;
        return url != null && url.contains("/chat");
    }

    private void openOptions() {
        creditsPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.VISIBLE);
        webView.setVisibility(View.GONE);
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        updateBar();
        editHost.requestFocus();
    }

    // v2.5: apre una pagina SPA di Studio (path relativo alla base salvata).
    // Le route sono verificate nel frontend dist e sul server vivo:
    // /hub = hub dei modelli, /images = immagini, /settings = impostazioni,
    // /chat?new=<nonce> = nuova chat (come il bottone "New chat" dell'SPA).
    private void openSpaPage(String path) {
        if (currentUrl == null) return;
        try {
            String url = new java.net.URL(new java.net.URL(currentUrl), path).toString();
            App.log("SPA: apri " + url);
            mErrorActive = false;
            errorPanel.setVisibility(View.GONE);
            logPanel.setVisibility(View.GONE);
            creditsPanel.setVisibility(View.GONE);
            optionsPanel.setVisibility(View.GONE);
            webView.setVisibility(View.VISIBLE);
            updateBar();
            webView.loadUrl(url);
        } catch (Exception e) {
            App.log("SPA: openSpaPage FAILED: " + e.getMessage());
        }
    }

    // v2.6: apre la barra laterale sinistra dell'SPA (chat e progetti)
    // cliccando il suo bottone toggle. L'aria-label dipende dalla lingua
    // dell'SPA: "Open sidebar" (EN) / "Apri la barra laterale" (IT).
    // Se la barra è già aperta esiste il bottone "Close sidebar": in quel
    // caso non facciamo niente. Se non c'è nessuno dei due (pagina senza
    // sidebar, SPA non caricata) lo segnala nel log.
    private void openSpaSidebar() {
        // Il toggle della sidebar dell'SPA, verificato nel bundle dist:
        // [data-slot="sidebar-edge-trigger"] esiste solo su desktop;
        // su mobile (viewport < 767px, il caso dell'app) il toggle e'
        // il bottone [data-slot="sidebar-trigger"] della topbar
        // (funzione di() nel chunk download-approval: al click chiama
        // toggleSidebar che apre o chiude lo sheet mobile). Il pannello
        // vero e' [data-slot="sidebar"] (assente dal DOM quando e'
        // chiuso): se c'e' con larghezza > 10 non clicco, per non
        // chiuderlo. Ultimo tentativo: aria-label in EN/IT.
        String js = "(function(){"
                + "var e=document.querySelector('[data-slot=\"sidebar-edge-trigger\"]');"
                + "if(e){e.click();return 'edge';}"
                + "var p=document.querySelector('[data-slot=\"sidebar\"]');"
                + "if(p&&p.getBoundingClientRect().width>10)return 'already-open';"
                + "var s=document.querySelector('[data-slot=\"sidebar-trigger\"]');"
                + "if(s){s.click();return 'trigger';}"
                + "var bs=document.querySelectorAll('button[aria-label]');"
                + "var labels=[];"
                + "for(var i=0;i<bs.length;i++)labels.push((bs[i].getAttribute('aria-label')||'').toLowerCase());"
                + "for(var i=0;i<bs.length;i++){"
                + "var l=labels[i];"
                + "if(l==='open sidebar'||l==='apri la barra laterale'){bs[i].click();return 'opened';}"
                + "if(l==='close sidebar'||l==='chiudi la barra laterale')return 'already-open';}"
                + "return 'not-found: '+labels.slice(0,40).join('|');})()";
        webView.evaluateJavascript(js, value -> App.log("SIDEBAR-OPEN: " + value));
    }

    // Apre la sidebar dell'SPA con ritardo e ritenta se il pannello non e'
    // ancora visibile dopo il click (l'onPageFinished arriva quando la
    // pagina e' montata ma prima che la SPA termini di montare i suoi
    // componenti). Se dopo l'ultimo tentativo il pannello resta chiuso o
    // la pagina non e' piu' /chat, si ferma.
    private void openSpaSidebarDelayed(int attempt) {
        App.log("SIDEBAR: tentativo " + attempt + " (pagina=" + mPageUrl + ")");
        new android.os.Handler(getMainLooper()).postDelayed(() -> {
            String u = mPageUrl;
            if (u == null || !u.contains("/chat")) {
                App.log("SIDEBAR: niente piu' /chat (" + u + "), stop retry");
                return;
            }
            openSpaSidebar();
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                webView.evaluateJavascript(
                        "(function(){var p=document.querySelector('[data-slot=\"sidebar\"]');"
                                + "if(p)return 'w=' + Math.round(p.getBoundingClientRect().width);"
                                + "var ds=document.querySelectorAll('[data-sidebar]');var w=0;"
                                + "for(var i=0;i<ds.length;i++){var r=ds[i].getBoundingClientRect();if(r.width>w)w=r.width;}"
                                + "return 'w=' + Math.round(w);})()",
                        value -> {
                            String v = String.valueOf(value);
                            App.log("SIDEBAR-RETRY-" + attempt + ": " + v);
                            int w = parseSidebarWidth(v);
                            if (w <= 10 && attempt < 5) {
                                openSpaSidebarDelayed(attempt + 1);
                            } else {
                                App.log("SIDEBAR: stop (larghezza=" + w + ")");
                            }
                        });
            }, 1500);
        }, 1000);
    }

    private static int parseSidebarWidth(String v) {
        int idx = v.indexOf('=');
        if (idx < 0) return 0;
        try {
            return Integer.parseInt(v.substring(idx + 1).replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private void connectFromSettings() {
        String ip = editHost.getText().toString().trim();
        String ddns = editDdns.getText().toString().trim();
        String port = editPort.getText().toString().trim();
        if (port.isEmpty()) port = "8888";
        if (ip.isEmpty() && ddns.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_address_set),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (!port.matches("[0-9]+")) return;
        int p = Integer.parseInt(port);
        if (p < 1 || p > 65535) return;
        saveAndConnect(ip, ddns, port);
    }

    private void saveAndConnect(String ip, String ddns, String port) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("host", ip)
                .putString("ddns", ddns)
                .putString("port", port)
                .apply();
        connect(ip, ddns, port);
    }

    // v3.2: cambio di rete (WiFi attivo dopo l'off, mobile dopo il WiFi) o
    // rientro in primo piano: ri-risolvo l'host con le regole correnti
    // (mobile -> DDNS, altrimenti IP) e, se il base url e' cambiato,
    // ricarico la pagina mantenendo path e querystring. In background non
    // faccio niente (onResume lo rifa al rientro); e se c'e' una
    // generazione in corso non ricarico per non perdere lo stream
    // (currentUrl resta aggiornato).
    private void maybeReloadHostOnChange() {
        if (currentUrl == null || currentUrl.isEmpty()) {
            App.log("RETE-SWITCH: skip, currentUrl vuoto o null");
            return;
        }
        if (!mInForeground) {
            App.log("RETE-SWITCH: skip, app in background");
            return;
        }
        final String cur = currentUrl;
        App.log("RETE-SWITCH: start cur=" + cur + " foreground=" + mInForeground);
        final String ip, ddns, port;
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String tmpIp = p.getString("host", "");
            String tmpDdns = p.getString("ddns", "");
            String tmpPort = p.getString("port", "8888");
            ip = tmpIp == null ? "" : tmpIp;
            ddns = tmpDdns == null ? "" : tmpDdns;
            port = tmpPort == null ? "8888" : tmpPort;
        } catch (Exception e) {
            App.log("RETE-SWITCH: errore lettura prefs " + e.getMessage());
            return;
        }
        if (ip.isEmpty() && ddns.isEmpty()) {
            App.log("RETE-SWITCH: skip, host/ddns vuoti nei prefs");
            return;
        }
        final String hostIps = "ip=" + ip + " ddns=" + ddns + " port=" + port;
        new Thread(() -> {
            try {
                App.log("RETE-SWITCH: thread resolve avviato " + hostIps);
                String host = App.resolveHost(MainActivity.this, ip, ddns, port);
                App.log("RETE-SWITCH: resolve -> host=" + host);
                if (host == null || host.isEmpty()) {
                    App.log("RETE-SWITCH: abort, host risolto vuoto");
                    return;
                }
                String base = App.baseUrl(host, port);
                App.log("RETE-SWITCH: base=" + base);
                if (base.equals(cur)) {
                    App.log("RETE-SWITCH: base = cur, nessun reload");
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - mLastNetSwitchMs < 1500L) {
                    App.log("RETE-SWITCH: cooldown attivo (" + (now - mLastNetSwitchMs) + " ms), nessun reload");
                    return;
                }
                mLastNetSwitchMs = now;
                App.log("RETE-SWITCH: " + cur + " -> " + base);
                final String newBase = base;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try {
                            currentUrl = newBase;
                            if (isRecentGen()) {
                                App.log("RETE-SWITCH: generazione in corso, non recarico (currentUrl aggiornato)");
                                return;
                            }
                            String url = mPageUrl;
                            String newUrl = newBase;
                            if (url != null && !url.isEmpty()) {
                                try {
                                    java.net.URL old = new java.net.URL(url);
                                    String path = old.getPath();
                                    String query = old.getQuery();
                                    String suffix = (path == null || path.isEmpty()) ? "" : path;
                                    if (query != null && !query.isEmpty()) suffix += "?" + query;
                                    newUrl = newBase + suffix;
                                } catch (Exception e) {
                                    App.log("RETE-SWITCH: URL page non valido (" + e.getMessage() + "), ricarico base");
                                }
                            }
                            App.log("RETE-SWITCH: reload URL=" + newUrl);
                            loadWithWiFiWatchdog(newUrl);
                        } catch (Exception e) {
                            App.log("RETE-SWITCH: errore reload " + e.getMessage());
                        }
                    }
                });
            } catch (Exception e) {
                App.log("RETE-SWITCH: errore resolve " + e.getMessage());
            }
        }).start();
    }

    private void onNetworkChanged(String event, Network network) {
        App.log("RETE-SWITCH: evento=" + event + " network=" + (network == null ? "null" : "id=" + network.getNetworkHandle()) + " currentUrl=" + currentUrl);
        maybeReloadHostOnChange();
    }

    // Registrato in onCreate, rimosso in onDestroy.
    private void setupNetworkCallback() {
        try {
            mConnectivityManager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (mConnectivityManager == null) return;
            mNetworkCallback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) {
                    onNetworkChanged("available", network);
                }
                @Override public void onLost(Network network) {
                    onNetworkChanged("lost", network);
                }
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities nc) {
                    onNetworkChanged("caps", network);
                }
            };
            mConnectivityManager.registerDefaultNetworkCallback(mNetworkCallback);
            App.log("RETE-SWITCH: callback registrato (metodo registerDefaultNetworkCallback)");
        } catch (Exception e) {
            App.log("RETE-SWITCH: callback non registrato: " + e.getMessage());
        }
    }

    private void teardownNetworkCallback() {
        try {
            if (mConnectivityManager != null && mNetworkCallback != null) {
                mConnectivityManager.unregisterNetworkCallback(mNetworkCallback);
            }
        } catch (Exception ignored) {}
        mNetworkCallback = null;
    }

    // v3.3 (26/11): mobile -> DDNS prima (se non risponde, non si prova l'IP); altrimenti IP prima, DDNS come fallback.
    // La risoluzione gira in background (fino a 20 s di probe) e carica
    // l'host risolto nel thread UI.
    private void connect(final String ip, final String ddns, final String port) {
        new Thread(() -> {
            String host = App.resolveHost(this, ip, ddns, port);
            if (host.isEmpty()) {
                runOnUiThread(this::openOptions);
                return;
            }
            String url = App.baseUrl(host, port);
            App.log("CONNECT: host risolto " + host + " (ip=" + ip + " ddns=" + ddns + ")");
            runOnUiThread(() -> connectUrl(url));
        }).start();
    }

    private void connectUrl(String url) {
        currentUrl = url;
        mAutoOpenPending = true;
        // Avvio (processo fresco, app killata) o ricollegamento: riprendo
        // l'ultimo thread visitato (mLastThread, salvato nei prefs da
        // reportUrl). openLiveThread lo verifica sul server e, se non esiste
        // piu', l'app resta sulla pagina base. Se mTargetThreadId e' gia' un
        // tap su notifica, non lo sovrascrivo.
        if ((mTargetThreadId == null || mTargetThreadId.isEmpty())
                && mLastThread != null && !mLastThread.isEmpty()) {
            mTargetThreadId = mLastThread;
            mTargetFromNotification = false;
            mScrollRestoreThread = mLastThread;
            App.log("RESUME: ultimo thread " + mLastThread);
        }
        mErrorActive = false;
        mScrollY = 0;
        creditsPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.GONE);
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        updateBar();
        // Se l'app era solo in secondo piano il processo e' ancora vivo e
        // onResume la mantiene sulla chat corrente senza riaprire nulla.
        loadWithWiFiWatchdog(currentUrl);
        // v2: all'avvio verifica se su GitHub c'è una release più recente.
        checkForNewVersion();
    }

    // URL di avvio: la pagina base; se nei prefs c'e' l'ultimo thread visitato
    // (mLastThread) l'avvio lo riprende via mTargetThreadId (vedi connect()).
    private String startupUrl() {
        return currentUrl;
    }

    // All'avvio: verifica che il token di auth sia vivo. Se scade lo rinnova
    // col refresh token; se anche quello e morto svuota lo stato locale della
    // web view e porta alla schermata di login di Studio. Poi apre da solo il
    // thread più recentemente aggiornato dal server, cosi l'app non resta su
    // un thread vecchio/morto scelto dallo stato locale.
    // Legge i token di auth dal localStorage senza usare nomi esatti: il nome
    // reale della chiave potrebbe contenere caratteri invisibili (la lettura
    // con la stringa letterale torna vuota pur con la chiave presente). L'access
    // token e un JWT (preffisso eyJ), il refresh token sta nella chiave con
    // "refresh".
    private static final String JS_READ_TOKENS =
            "(function(){try{var t='',r='';for(var k in localStorage){if(k.length<10||k.length>60)continue;" +
            "var v=localStorage.getItem(k)||'';if(!v)continue;" +
            "if(v.indexOf('eyJ')===0&&t.length<v.length)t=v;else if(k.indexOf('refresh')>=0&&r.length<v.length)r=v;}" +
            "return {t:t,r:r};}catch(e){return {t:'' ,r:''}}})()";

    private void healAndOpenLive() {
        final String base = currentUrl;
        if (base == null || base.isEmpty()) return;
        if (mHealRunning) {
            App.log("AUTH-HEAL: gia' in corso, salto");
            return;
        }
        mHealRunning = true;
        String js = JS_READ_TOKENS;
        final String curUrl = webView.getUrl();
        mHealReturnUrl = curUrl;
        // La SPA idrata il localStorage poco dopo onPageFinished: un primo
        // lettura vuota non significa sessione morta. Si rilegge con retry.
        readTokensWithRetry(js, 6, 2000L, (at, rt) -> {
            mHealRunning = false;
            long exp = jwtExpMs(at);
            long now = System.currentTimeMillis();
            if (!at.isEmpty() && exp > now + 5 * 60 * 1000L) {
                openLiveThread(base, at, rt, curUrl);
                return;
            }
            if (!at.isEmpty()) {
                // Token presente ma scaduto: rinnovo subito senza attendere.
                App.log("AUTH-HEAL: token scaduto (exp=" + exp + "), provo il refresh");
                tryRefresh(base, rt, this::afterHealOk, this::healFailed);
                return;
            }
            // Nessun token in pagina. Se nei prefs c'e un refresh salvato dal
            // keepalive lo uso; altrimenti NON svuoto lo stato locale: Studio
            // mostrera da solo la schermata di login se serve.
            String rtPrefs = getSharedPreferences(PREFS, MODE_PRIVATE).getString("auth_refresh", "");
            if (!rtPrefs.isEmpty()) {
                App.log("AUTH-HEAL: nessun token in pagina, provo il refresh dai prefs");
                tryRefresh(base, rtPrefs, this::afterHealOk, this::healFailed);
            } else {
                App.log("AUTH-HEAL: nessun token e nessun refresh disponibile: non tocco lo stato locale");
            }
        });
    }

    // Legge i token dalla pagina con retry (maxTries letture, delayMs tra una
    // e l'altra). Chiama il callback appena trova un access token non vuoto,
    // oppure al termine del ciclo con la coppia vuota.
    private void readTokensWithRetry(final String js, final int maxTries, final long delayMs,
                                     TokenPairCallback cb) {
        final android.os.Handler h = new android.os.Handler(getMainLooper());
        final int[] n = {0};
        final Runnable[] holder = new Runnable[1];
        holder[0] = new Runnable() {
            @Override
            public void run() {
                n[0]++;
                webView.evaluateJavascript(js, value -> {
                    String at = "", rt = "";
                    try {
                        org.json.JSONObject j = new org.json.JSONObject(value == null ? "{}" : value);
                        at = j.optString("t");
                        rt = j.optString("r");
                    } catch (Exception ignored) {
                    }
                    if (!at.isEmpty()) {
                        cb.onTokens(at, rt);
                        return;
                    }
                    if (n[0] < maxTries) {
                        App.log("AUTH-HEAL: lettura " + n[0] + " senza token, riprovo tra " + delayMs + " ms");
                        h.postDelayed(holder[0], delayMs);
                    } else {
                        cb.onTokens("", "");
                    }
                });
            }
        };
        holder[0].run();
    }

    // Apre un thread solo se c'e' un target esplicito (tap sulla notifica,
    // extra "threadId"). Altrimenti l'app resta dove si trova (pagina base o
    // chat corrente): niente auto-apertura dell'ultimo visitato ne' del piu'
    // recentemente aggiornato.
    private void openLiveThread(final String base, final String token, final String rt, final String curUrl) {
        if (mTargetThreadId == null || mTargetThreadId.isEmpty()) {
            App.log("LIVE-THREAD: nessun target, resto dove sono");
            return;
        }
        new Thread(() -> {
            try {
                java.net.URL u = new java.net.URL(base + "/api/chat/threads");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setRequestProperty("Authorization", "Bearer " + token);
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                int code = c.getResponseCode();
                if (code != 200) {
                    App.log("LIVE-THREAD: HTTP " + code);
                    if (code == 401 && rt != null && !rt.isEmpty()) {
                        // Token ruotato dal server (vivo per exp ma non accettato):
                        // rinnovo col refresh token e riprovo dopo il reload.
                        tryRefresh(base, rt, this::afterHealOk, this::healFailed);
                    }
                    return;
                }
                java.io.InputStream in = c.getInputStream();
                StringBuilder sb = new StringBuilder();
                java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                org.json.JSONObject root = new org.json.JSONObject(sb.toString());
                org.json.JSONArray arr = root.optJSONArray("threads");
                if (arr == null || arr.length() == 0) { App.log("LIVE-THREAD: lista thread vuota"); return; }
                boolean found = false;
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject t2 = arr.optJSONObject(i);
                    if (t2 != null && mTargetThreadId.equals(t2.optString("id"))) { found = true; break; }
                }
                if (!found) {
                    App.log("LIVE-THREAD: target non in lista, resto dove sono");
                    return;
                }
                final String fid = mTargetThreadId;
                mTargetThreadId = "";
                runOnUiThread(() -> {
                    try {
                        String target = base + "/chat?thread=" + java.net.URLEncoder.encode(fid, "UTF-8");
                        App.log("LIVE-THREAD: apri " + target);
                        mLiveOpened = true;
                        webView.loadUrl(target);
                        scrollToBottomAfterLoad();
                    } catch (Exception e) { App.log("LIVE-THREAD: errore nav " + e.getMessage()); }
                });
            } catch (Exception e) {
                App.log("LIVE-THREAD: errore " + e.getMessage());
            }
        }).start();
    }

    // Scadenza (ms epoch) del payload JWT di un token; -1 se non leggibile.
    private static long jwtExpMs(String token) {
        try {
            String[] p = token.split("\\.");
            if (p.length != 3) return -1;
            byte[] d = java.util.Base64.getUrlDecoder().decode(p[1]);
            org.json.JSONObject j = new org.json.JSONObject(new String(d, "UTF-8"));
            long s = j.optLong("exp", -1);
            return s > 0 ? s * 1000L : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    // v2.8: la pagina WebView e la fonte unica dei token di auth. Il refresh
    // token e single-use (rotazione monouso): se un actor nativo ruota il
    // token senza riscriverlo nella pagina, la SPA resta con la copia vecchia
    // e al suo prossimo refresh ottiene 401 e cade su /login. Questi helper
    // permettono ai service di leggere/iniettare i token direttamente nella
    // pagina, tenendo le due copie sempre in fase.
    public static ScrollTrackingWebView peekWebView() {
        java.lang.ref.WeakReference<ScrollTrackingWebView> r = sWebView;
        return r == null ? null : r.get();
    }

    public static boolean isPageAlive() {
        return peekWebView() != null;
    }

    // Scrive i token freschi nel localStorage della pagina. Se la pagina non
    // e viva lo salto: la SPA tiene la sua copia in localStorage e al prossimo
    // avvio riparte da li senza re-login.
    public static void injectAuthTokensToPage(final String at, final String rt) {
        if (at == null || rt == null || at.isEmpty() || rt.isEmpty()) return;
        final String js = "(function(){try{localStorage.setItem('unsloth_auth_token','" + at + "');" +
                "localStorage.setItem('unsloth_auth_refresh_token','" + rt + "');}catch(e){}})()";
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                ScrollTrackingWebView w = peekWebView();
                if (w == null) { App.log("AUTH-INJECT: pagina non viva, salto"); return; }
                w.evaluateJavascript(js, null);
            }
        });
    }

    // Legge i token dal localStorage della pagina in modo bloccante
    // (timeout ms). Ritorna "t|r" oppure "" se la pagina non e viva o non ha
    // token. Va chiamato da un thread di background.
    public static String readPageTokensBlocking(long timeoutMs) {
        ScrollTrackingWebView w = peekWebView();
        if (w == null) return "";
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final String[] out = new String[2];
        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                final ScrollTrackingWebView w2 = peekWebView();
                if (w2 == null) { latch.countDown(); return; }
                w2.evaluateJavascript(JS_READ_TOKENS, value -> {
                    try {
                        org.json.JSONObject j = new org.json.JSONObject(value == null ? "{}" : value);
                        out[0] = j.optString("t");
                        out[1] = j.optString("r");
                    } catch (Exception ignored) {
                    }
                    latch.countDown();
                });
            }
        });
        try {
            latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
        }
        if (out[0] == null || out[1] == null) return "";
        return out[0] + "|" + out[1];
    }

    interface TokenPairCallback { void onTokens(String at, String rt); }

    // Rinnova il token: prova prima il refresh token della web view, poi quello
    // salvato nei prefs dal keepalive. Su successo scrive i nuovi token nel
    // localStorage e nei prefs e ricarica la pagina; su fallimento mostra il login.
    private void tryRefresh(final String base, final String rtLocal,
                           TokenPairCallback ok, Runnable fail) {
        java.util.List<String> rts = new java.util.ArrayList<>();
        if (rtLocal != null && !rtLocal.isEmpty()) rts.add(rtLocal);
        String rtPrefs = getSharedPreferences(PREFS, MODE_PRIVATE).getString("auth_refresh", "");
        if (rtPrefs != null && !rtPrefs.isEmpty() && !rts.contains(rtPrefs)) rts.add(rtPrefs);
        if (rts.isEmpty()) {
            App.log("AUTH-HEAL: nessun refresh token disponibile");
            runOnUiThread(fail::run);
            return;
        }
        new Thread(() -> {
            for (String rt : rts) {
                try {
                    java.net.URL u = new java.net.URL(base + "/api/auth/refresh");
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                    c.setRequestMethod("POST");
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setDoOutput(true);
                    c.getOutputStream().write(("{\"refresh_token\":\"" + rt + "\"}").getBytes("UTF-8"));
                    int code = c.getResponseCode();
                    if (code != 200) { App.log("AUTH-HEAL: refresh HTTP " + code); continue; }
                    java.io.InputStream in = c.getInputStream();
                    StringBuilder sb = new StringBuilder();
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    org.json.JSONObject j = new org.json.JSONObject(sb.toString());
                    String at = j.optString("access_token");
                    String nrt = j.optString("refresh_token");
                    if (at.isEmpty() || nrt.isEmpty()) { App.log("AUTH-HEAL: 200 senza token"); continue; }
                    App.log("AUTH-HEAL: refresh ok, nuovo token emesso");
                    runOnUiThread(() -> ok.onTokens(at, nrt));
                    return;
                } catch (Exception e) {
                    App.log("AUTH-HEAL: refresh errore " + e.getMessage());
                }
            }
            runOnUiThread(fail::run);
        }).start();
    }

    // Refresh riuscito: nuovi token in prefs e in localStorage, poi ricarico la
    // pagina; al prossimo onPageFinished si apre da solo il thread più recente.
    private void afterHealOk(String at, String rt) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("auth_access", at).putString("auth_refresh", rt)
                .putLong("auth_synced_ts", System.currentTimeMillis()).apply();
        String js = "(function(){try{localStorage.setItem('unsloth_auth_token','" + at + "');" +
                "localStorage.setItem('unsloth_auth_refresh_token','" + rt + "');}catch(e){}})()";
        webView.evaluateJavascript(js, null);
        mAutoOpenPending = true;
        webView.clearCache(true);
        // Dopo il refresh torno alla chat che stavo usando (URL catturato al
        // momento del heal), non alla pagina base: cosi schermo spento/acceso
        // dentro una chat la mantiene, anche se il token era scaduto.
        String ret = mHealReturnUrl;
        if (ret == null || ret.isEmpty()) ret = startupUrl();
        App.log("AUTH-HEAL: token scritto, ricarico " + ret);
        webView.loadUrl(ret);
    }

    // Refresh fallito (sessione morta): svuoto localStorage e IndexedDB della
    // web view, cosi Studio non mostra piu la copia locale stantia, e vado
    // alla schermata di login. Dopo il login l'app apre da sola il thread vivo.
    private void healFailed() {
        App.log("AUTH-HEAL: refresh fallito, svuoto lo stato locale e vado al login");
        String js = "(function(){" +
                "try{localStorage.removeItem('unsloth_auth_token');}catch(e){}" +
                "try{localStorage.removeItem('unsloth_auth_refresh_token');}catch(e){}" +
                "function go(){try{location.href='/login';}catch(e){}}" +
                "if(!window.indexedDB||!indexedDB.deleteDatabase){go();return;}" +
                "if(!indexedDB.databases){var d2=indexedDB.deleteDatabase('unsloth-chat');" +
                "d2.onsuccess=function(){go();};d2.onerror=function(){go();};return;}" +
                "indexedDB.databases().then(function(list){" +
                "var names=list?list.map(function(d){return d.name;}):[];" +
                "var pending=0,done=function(){if(--pending===0)go();};" +
                "for(var i=0;i<names.length;i++){pending++;var del=indexedDB.deleteDatabase(names[i]);" +
                "del.onsuccess=done;del.onerror=function(){done();};del.onblocked=function(){done();};}" +
                "}).catch(function(e){go();});" +
                ")})();";
        webView.clearCache(true);
        mAutoOpenPending = true;
        webView.evaluateJavascript(js, null);
    }

    // Schermo acceso in una chat: rinnovo il token dai prefs (il keepalive
    // lo tiene fresco) e inietto quello fresco nella pagina, cosi' il
    // localStorage non resta stantio/morto. NON re-sincronizzo: niente
    // reload, niente clearCache, niente svuotamento IndexedDB. La pagina
    // resta dove era; gli ultimi messaggi li mostra la SPA. Se il refresh
    // e' rifiutato (logout o sessione morta) svuoto lo stato locale e vado
    // al login, come fa la SPA stessa; un errore di rete lascia la pagina
    // com'e' e non tocca lo stato locale.
    private void wakeRefreshThenResync() {
        String pageUrl = webView.getUrl();
        if (pageUrl == null || !pageUrl.contains("chat")) {
            App.log("AUTH-WAKE: non su una chat, salto");
            return;
        }
        String base = currentUrl;
        if (base == null || base.isEmpty()) {
            App.log("AUTH-WAKE: base url assente, salto");
            return;
        }
        String rtPrefs = getSharedPreferences(PREFS, MODE_PRIVATE).getString("auth_refresh", "");
        if (rtPrefs.isEmpty()) {
            App.log("AUTH-WAKE: nessun refresh nei prefs, salto");
            return;
        }
        new Thread(() -> {
            try {
                java.net.URL u = new java.net.URL(base + "/api/auth/refresh");
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                c.setDoOutput(true);
                c.getOutputStream().write(("{\"refresh_token\":\"" + rtPrefs + "\"}").getBytes("UTF-8"));
                int code = c.getResponseCode();
                if (code == 401) {
                    App.log("AUTH-WAKE: refresh rifiutato (401), sessione morta");
                    runOnUiThread(() -> healFailed());
                    return;
                }
                if (code != 200) {
                    App.log("AUTH-WAKE: refresh HTTP " + code + ", salto resync");
                    return;
                }
                java.io.InputStream in = c.getInputStream();
                StringBuilder sb = new StringBuilder();
                java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                org.json.JSONObject j = new org.json.JSONObject(sb.toString());
                final String fat = j.optString("access_token");
                final String fnrt = j.optString("refresh_token");
                if (fat.isEmpty() || fnrt.isEmpty()) {
                    App.log("AUTH-WAKE: 200 senza token, salto resync");
                    return;
                }
                App.log("AUTH-WAKE: refresh ok, inietto il token fresco");
                runOnUiThread(() -> {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString("auth_access", fat).putString("auth_refresh", fnrt)
                            .putLong("auth_synced_ts", System.currentTimeMillis()).apply();
                    String js = "(function(){try{localStorage.setItem('unsloth_auth_token','" + fat + "');" +
                            "localStorage.setItem('unsloth_auth_refresh_token','" + fnrt + "');}catch(e){}})()";
                    webView.evaluateJavascript(js, null);
                    App.log("AUTH-WAKE: token fresco iniettato, resto sulla pagina");
                });
            } catch (Exception e) {
                App.log("AUTH-WAKE: refresh errore " + e.getMessage() + ", salto resync");
            }
        }).start();
    }

    // A ogni pagina carica: salvo nei prefs i token correnti della web view,
    // cosi il keepalive ha sempre il refresh token più fresco.
    private void syncTokensFromPage() {
        // DEBUG temporaneo (v32b): elenca tutte le chiavi localStorage con la
        // lunghezza del valore, per capire cosa vede davvero la web view.
        String js = JS_READ_TOKENS;
        webView.evaluateJavascript(js, value -> {
            if (value == null || value.equals("null")) {
                App.log("SYNC-TOKENS: evaluateJavascript senza valore");
                return;
            }
            try {
                org.json.JSONObject j = new org.json.JSONObject(value);
                String at = j.optString("t");
                String rt = j.optString("r");
                if (at.isEmpty() || rt.isEmpty()) {
                    App.log("SYNC-TOKENS: nessun token in pagina");
                    return;
                }
                // Il keepalive ruota il refresh token nei prefs senza aggiornare
                // la pagina: dopo la rotazione i token della pagina sono vecchi.
                // Se li salvassi nei prefs cancellerei l'unico refresh ancora
                // vivo e al prossimo heal la sessione morrebbe. Salvo i token
                // della pagina solo se sono almeno freschi quanto quelli dei
                // prefs (stesso server: il confronto di exp e' affidabile).
                SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
                String atPrefs = p.getString("auth_access", "");
                long expPage = jwtExpMs(at);
                long expPrefs = atPrefs.isEmpty() ? -1 : jwtExpMs(atPrefs);
                if (expPage < 0 || expPrefs > expPage) {
                    App.log("SYNC-TOKENS: token pagina non piu' fresco dei prefs, salto");
                    return;
                }
                p.edit()
                        .putString("auth_access", at).putString("auth_refresh", rt)
                        .putLong("auth_synced_ts", System.currentTimeMillis()).apply();
                App.log("SYNC-TOKENS: salvati nei prefs");
            } catch (Exception ignored) {
            }
        });
    }

    // Programma l'allarme orario del keepalive (una volta ogni 50 minuti):
    // sveglia il processo per pochi secondi, un solo POST al server.
    private void scheduleKeepAlive() {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, KeepAliveReceiver.class);
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 1, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_CANCEL_CURRENT
                            | android.app.PendingIntent.FLAG_IMMUTABLE);
            long when = System.currentTimeMillis() + 50 * 60 * 1000L;
            try {
                if (Build.VERSION.SDK_INT >= 31) am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, when, pi);
                else am.setExact(android.app.AlarmManager.RTC_WAKEUP, when, pi);
            } catch (SecurityException e) {
                am.set(android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                        android.os.SystemClock.elapsedRealtime() + 50 * 60 * 1000L, pi);
                App.log("KEEPALIVE: allarme impreciso (permesso exact assente)");
            }
            App.log("KEEPALIVE: allarme programmato tra 50 min");
        } catch (Exception e) {
            App.log("KEEPALIVE: scheduling errore " + e.getMessage());
        }
    }

    private static double threadTs(org.json.JSONObject t, String key) {
        if (!t.has(key)) return -1;
        Object o = t.opt(key);
        if (o instanceof Number) return ((Number) o).doubleValue();
        String s = String.valueOf(o);
        if (s == null || s.isEmpty() || "null".equals(s)) return -1;
        try { return Double.parseDouble(s); } catch (Exception e) { /* non numerico */ }
        String[] pats = {"yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss"};
        for (String p : pats) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(p, java.util.Locale.US);
                return f.parse(s).getTime();
            } catch (Exception e) { /* prova il pattern successivo */ }
        }
        return -1;
    }

    private void showError(WebResourceError error) {
        String desc;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && error != null && error.getDescription() != null) {
            desc = error.getDescription().toString();
        } else {
            desc = "connessione rifiutata";
        }
        errorText.setText(getString(R.string.error_cannot_reach, currentUrl, desc));
        mErrorActive = true;
        webView.setVisibility(View.GONE);
        creditsPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        errorPanel.setVisibility(View.VISIBLE);
        updateBar();
    }

    @Override
    public void onBackPressed() {
        if (drawerLayout.isDrawerOpen(Gravity.START)) {
            drawerLayout.closeDrawer(Gravity.START);
            return;
        }
        if (creditsPanel.getVisibility() == View.VISIBLE) {
            hideCredits();
            return;
        }
        if (changelogPanel.getVisibility() == View.VISIBLE) {
            hideChangelog();
            return;
        }
        if (logPanel.getVisibility() == View.VISIBLE) {
            hideLog();
            return;
        }
        if (optionsPanel.getVisibility() == View.VISIBLE) {
            finish();
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        mInForeground = true;
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("app_foreground", true).apply();
        } catch (Exception ignored) {
        }
        App.log("onResume (primo piano)");
        sActivityAlive = true;
        // v3.1: al rientro nella chat la tastiera soft e' sempre chiusa:
        // tolgo quella eventualmente aperta e evito che si riapra da sola
        // quando l'activity torna in primo piano con un input in focus.
        hideKeyboard();
        if (mPageUrl != null && mPageUrl.contains("/chat")) lockKeyboardSoon(); // v3.3: chiusa anche se la SPA rifocalizza il composer
        else hideKeyboardSoon();
        // v3.0: marker del crash guard (file in getFilesDir): ora dell'ultimo
        // primo piano; e allarme ripetuto (~30 s) attivo finche l'app e' in
        // uso: se il processo muore, l'allarme riparte il processo e
        // CrashTickReceiver riavvia l'app.
        writeCrashGuardMarker(String.valueOf(System.currentTimeMillis()));
        scheduleCrashGuardTick();
        // v3.0: se l'app e' tornata in primo piano (anche dopo il riavvio del
        // crash guard via FSI), la notifica di riavvio non serve piu'.
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(CrashTickReceiver.RESTART_NOTIF_ID);
        } catch (Exception ignored) {}
        if (mScreenOnEnabled) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        // Rientro in primo piano dopo essere stati in secondo piano.
        // Se c'era una generazione in corso NON ri-sincronizziamo (niente reload
        // e niente svuotamento IndexedDB): altrimenti distruggiamo la chat in
        // corso e al rientro si torna alla home con "retry". La pagina WebView
        // conserva il suo stato; la generazione, se viva, e' gia' mostrata o
        // continua a streaming. Dal rientro (notifica done/approval o schermo
        // spento -> riacceso) NON ricarichiamo mai.
        boolean wasGenerating = isRecentGen();
        if (mWasSuspended) {
            mWasSuspended = false;
            // Rientro da notifica (tap, extra "threadId"): nessun reload.
            boolean entryViaNotification = mReentryViaNotification;
            mReentryViaNotification = false;
            if (!wasGenerating) {
                // Niente resync automatico al rientro: resto sulla chat senza
                // ricaricarla. Se serve a ricaricare c'e' il tasto refresh
                // nella barra in alto.
                App.log("onResume: niente resync, resto sulla chat");
            } else if (entryViaNotification) {
                // Rientro da notifica (done/approval): niente reload, niente
                // service. onStartCommand farebbe cancel(2) sulla notifica
                // "risposta pronta".
                App.log("onResume: rientro da notifica, niente reload");
            } else {
                // Race coperta: il POST chat-runs puo' essere arrivato in
                // background dopo onPause, quando startGenServiceNow non poteva
                // partire il FGS (ForegroundServiceStartNotAllowedException).
                // Al rientro l'app e' in primo piano: riprovo l'avvio del service
                // e poi verifico lo stato della generazione. entryViaNotification=true
                // qui (schermo offline -> riacceso): genFinitaResync non scatta mai.
                // v3.7.4: al rientro il run e' "avviato da poco" anche se
                // mGenStartMs era stato azzerato dal poll in background:
                // lo rinfresco per dare la grazia 10 s al check (12/13 13:13:
                // rientro con la generazione in corso -> verdetto «finita» falso).
                mGenStartMs = System.currentTimeMillis();
                startGenServiceNow();
                checkGenStatusAndResync(true);
            }
        }
        startRunPolling();
        startApprovalPolling();
        scheduleKeepAlive();
        // v3.2: cambio di rete durante il secondo piano: ri-risolvo l'host e,
        // se il base url e' cambiato, ricarico la pagina (le guardie stanno in maybeReloadHostOnChange).
        maybeReloadHostOnChange();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mInForeground = false;
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("app_foreground", false).apply();
        } catch (Exception ignored) {
        }
        mWasSuspended = true;
        mSuspendTs = System.currentTimeMillis();
        App.log("onPause (secondo piano)");
        // Salvo la posizione di scroll del thread corrente: serve a
        // "riprendere da dove eri" all'avvio successivo (processo killato).
        try {
            String tid = currentThreadId();
            if (tid != null && !tid.isEmpty() && mScrollY > 0) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putLong("scroll_" + tid, (long) mScrollY).apply();
            }
        } catch (Exception e) {
            // ignora
        }
        if (isRecentGen()) {
            // v3.1: se la generazione e' gia' finita (gen_done_ts segnato dopo
            // l'ultimo avvio), NON riavviare il service: onStartCommand
            // farebbe cancel(2) e cancellerebbe la notifica "risposta pronta".
            long doneTs = 0;
            try {
                doneTs = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("gen_done_ts", 0);
            } catch (Exception e) {
            }
            if (doneTs > 0 && doneTs >= mGenStartMs) {
                App.log("GEN: pausa, niente riavvio service (generazione gia' finita)");
            } else {
                Intent gi = new Intent(this, GenService.class);
                try {
                    String url = webView.getUrl();
                    if (url != null) {
                        Uri u = Uri.parse(url);
                        String t = u.getQueryParameter("thread");
                        if (t != null) gi.putExtra("threadId", t);
                    }
                } catch (Exception e) {
                    // ignora
                }
                try {
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(gi); else startService(gi);
                } catch (Exception e) {
                // Schermo spento: l'app e' gia' in background e Android 12+
                // vieta startForegroundService da qui -> senza catch il
                // processo crasha e al rientro si parte dalla pagina base.
                // Il service, se gia' partito col POST chat-runs, continua;
                // al rientro onResume riprova l'avvio (startGenServiceNow).
                App.log("GEN: avvio FGS in onPause fallito " + e.getMessage());
                }
            }
        }
    }

    // App gia' aperta (in primo piano): il tap sulla notifica "generazione"
    // o "risposta pronta" arriva qui. Naviga la WebView alla chat del thread.
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        try {
            if (intent != null && currentUrl != null) {
                // 3.5 + 30/11: solo le notifiche "risposta pronta" (done) e di
                // conferma utente (approval) aprono la chat senza ricaricare
                // la pagina (nessuna genFinitaResync al rientro). Dalle altre
                // notifiche (ongoing "generazione in corso", restart, download)
                // il tap ricarica la pagina come prima.
                mReentryViaNotification = isReentryNoReload(intent.getStringExtra("notifType"));
                String tt = intent.getStringExtra("threadId");
                if (tt != null && !tt.isEmpty()) {
                    final String fid = tt;
                    App.log("OPEN-THREAD: onNewIntent target " + fid + " (reentry=" + mReentryViaNotification + ")");
                    runOnUiThread(() -> openThreadAtLastMessage(fid));
                }
            }
        } catch (Exception e) {
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        App.log("onStop (app in background)");
        sActivityAlive = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // v3.0: in background: se il processo muore qui, il crash guard non
        // deve riavviare l'app (marker "closed"); tolgo anche l'allarme.
        writeCrashGuardMarker("closed");
        cancelCrashGuardTick();
    }

    // v3.0: marker del crash guard. File in getFilesDir (cartella
    // /data/data/<pkg>/files): timestamp dell'ultimo primo piano o
    // "closed" se l'app e' in background/chiusa. Lo legge
    // CrashTickReceiver per decidere se riavviare.
    private void writeCrashGuardMarker(String content) {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "crashguard_marker");
            java.io.FileWriter fw = new java.io.FileWriter(f);
            fw.write(content);
            fw.close();
        } catch (Exception e) {
            // non critico: senza marker il crash guard non fa niente
        }
    }

    // v3.0: allarme impreciso ripetuto (~30 s, request code 2), attivo solo
    // mentre l'app e' in uso (onResume lo programma, onStop lo cancella).
    // Se il processo principale muore, l'allarme persiste nel sistema: alla
    // scadenza Android riparte il processo principale per consegnare il
    // broadcast a CrashTickReceiver, che (solo se l'app era morta) posta una
    // notifica FSI: schermo off -> l'activity si apre da sola, schermo on ->
    // heads-up e un tap la apre (BAL: su Android 14 ogni via di
    // startActivity dal background e' chiusa, verificate).
    private void scheduleCrashGuardTick() {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, CrashTickReceiver.class);
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 2, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            am.setRepeating(android.app.AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + 30000, 30000, pi);
            App.log("CRASHGUARD: allarme tick programmato (~30 s)");
        } catch (Exception e) {
            App.log("CRASHGUARD: scheduling errore " + e.getMessage());
        }
    }

    private void cancelCrashGuardTick() {
        try {
            android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            Intent i = new Intent(this, CrashTickReceiver.class);
            android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 2, i,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pi);
        } catch (Exception e) {
            // ignora
        }
    }

    // Ri-sincronizza la chat corrente dal server: svuota la cache HTTP e il
    // database IndexedDB "unsloth-chat-background" (copia locale della storia
    // che Studio tiene nella web view) e ricarica la pagina. Stesso flusso
    // della Ricarica, ma senza re-target del thread perché l'URL lo porta già.
    // Avvia il keep-alive (foreground service) quando Studio invia la richiesta
    // di completamento: mantiene la generazione attiva anche con l'app in
    // background. Il token si legge dal localStorage della web view.
    private void startGenKeepAlive(final String base) {
        if (base == null || base.isEmpty()) return;
        if (mGenServiceStarting) return;
        mGenServiceStarting = true;
        String js = "(function(){var t=null;try{t=localStorage.getItem('unsloth_auth_token')||localStorage.getItem('unsloth_token')||localStorage.getItem('token');}catch(e){}if(!t){try{var m=/unsloth_auth_token=([^;]+)/.exec(document.cookie);if(m)t=m[1];}catch(e){}return t||'';}return ''})()";
        webView.evaluateJavascript(js, value -> {
            mGenServiceStarting = false;
            final String token = (value != null && !value.equals("null")) ? value : "";
            if (token.isEmpty()) {
                App.log("GEN: token assente, keep-alive non avviato");
                return;
            }
            App.log("GEN: avvio keep-alive host=" + base);
            Intent i = new Intent(MainActivity.this, GenService.class);
            i.putExtra("host", base);
            i.putExtra("token", token);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        });
    }

    // Parte GenService nel momento esatto in cui Studio crea il run
    // (POST /api/inference/chat-runs intercettato qui sopra). La notifica
    // persistente "generazione in corso" appare subito e il service mantiene
    // la generazione viva anche con l'app in background e schermo spento.
    // Host e token li legge GenService dai prefs (aggiornati da
    // syncTokensFromPage e dal refresh di KeepAliveService); qui passiamo
    // solo il threadId dell'URL corrente.
    private void startGenServiceNow() {
        try {
            Intent gi = new Intent(this, GenService.class);
            gi.putExtra("threadId", currentThreadId());
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(gi); else startService(gi);
            App.log("GEN: avvio dal POST chat-runs (thread=" + currentThreadId() + ")");
        } catch (Exception e) {
            // Es. ForegroundServiceStartNotAllowedException se l'app e' gia'
            // in background: il fallback resta l'avvio in onPause.
            App.log("GEN: avvio dal POST fallito " + e.getMessage());
        }
    }

    // v3.8.1: solo il parametro `thread` dell'URL corrente, senza fallback
    // in prefs (vedi showResponseReadyBanner): stringa vuota = nessun
    // parametro = la pagina non e' una chat con thread noto.
    private String threadIdFromPageUrl() {
        try {
            String url = mPageUrl;
            if (url != null && !url.isEmpty()) {
                Uri u = Uri.parse(url);
                String t = u.getQueryParameter("thread");
                if (t != null && !t.isEmpty()) return t;
            }
        } catch (Exception e) {}
        return "";
    }

    // v3.8.2: parametro `new` dell'URL della pagina (chat nuova: Studio lo
    // tiene in URL anche dopo la creazione del thread). Stesso schema di
    // threadIdFromPageUrl: stringa vuota = parametro assente.
    private String newChatIdFromPageUrl() {
        try {
            String url = mPageUrl;
            if (url != null && !url.isEmpty()) {
                Uri u = Uri.parse(url);
                String n = u.getQueryParameter("new");
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception e) {}
        return "";
    }

    private String currentThreadId() {
        // mPageUrl (cache main-thread): chiamare webView.getUrl() da un
        // thread di background lancia un'eccezione su alcuni Android.
        try {
            String url = mPageUrl;
            if (url != null && !url.isEmpty()) {
                Uri u = Uri.parse(url);
                String t = u.getQueryParameter("thread");
                if (t != null && !t.isEmpty()) return t;
            }
        } catch (Exception e) {}
        // Fallback: thread catturato dalle richieste API nel interceptor.
        try {
            return getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString("current_thread", "");
        } catch (Exception e) {
            return "";
        }
    }

    // v3.1: riapri la chat sempre con la tastiera soft chiusa (rientro in
    // primo piano, tap "Torna alla chat", tap sulla notifica).
    private void hideKeyboard() {
        try {
            InputMethodManager imm =
                    (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(webView.getWindowToken(),
                    InputMethodManager.HIDE_NOT_ALWAYS);
        } catch (Exception e) {
        }
    }

    // v3.2: dopo un rientro o una navigazione la SPA tende a rifocalizzare il
    // composer al mount (onPageFinished/onPageCommitVisible): chiudo la
    // tastiera soft anche con ritardi brevi per catturare quella
    // rifocalizzazione. I ritardi sono brevi e non ripetuti altrove.
    private void hideKeyboardSoon() {
        final long[] delays = {250L, 900L, 2000L};
        for (long d : delays) {
            new android.os.Handler(getMainLooper()).postDelayed(() -> {
                hideKeyboard();
                try {
                    webView.evaluateJavascript("try {"
                            + "var a = document.activeElement;"
                            + "if (a) {"
                            + " var t = a.tagName;"
                            + " var ce = a.getAttribute('contenteditable');"
                            + " if (t === 'INPUT' || t === 'TEXTAREA'"
                            + "   || (ce && ce !== 'false')) a.blur();"
                            + "} } catch(e) {}", null);
                } catch (Exception ignored) {
                }
            }, d);
        }
    }

    // v3.3/3.7: chiusura rapida della tastiera al rientro in chat. La SPA
    // rifocalizza il composer anche con ritardo: un focusin listener iniettato
    // in JS blura input/textarea che entrano in focus fino alla scadenza.
    // 1,5 s: breve e non blocca la scrittura al tap del composer.
    private void lockKeyboardSoon() {
        try {
            hideKeyboard();
        } catch (Exception ignored) {
        }
    }


    // v3.1: titolo del thread (GET /api/chat/threads/<id>) per la notifica
    // "risposta pronta" quando il service non ha segnato il completamento.
    private String fetchThreadTitle(String base, String tok, String tid) {
        if (tid == null || tid.isEmpty()) return "";
        try {
            java.net.URL u = new java.net.URL(base + "/api/chat/threads/"
                    + java.net.URLEncoder.encode(tid, "UTF-8"));
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) return "";
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            org.json.JSONObject j = new org.json.JSONObject(sb.toString());
            return j.optString("title", "");
        } catch (Exception e) {
            return "";
        }
    }

    // v3.7.3: stato del run per id (GET /api/inference/chat-runs/<id>):
    // "" se non leggibile. Serve al verdetto «finita» su prova positiva.
    private String fetchRunStatus(String base, String tok, String runId) {
        try {
            java.net.URL u = new java.net.URL(base + "/api/inference/chat-runs/"
                    + java.net.URLEncoder.encode(runId, "UTF-8"));
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) return "";
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            c.disconnect();
            return new org.json.JSONObject(sb.toString()).optString("status", "");
        } catch (Exception e) {
            App.log("SYNC: stato run per id errore " + e.getMessage());
            return "";
        }
    }

    private void genFinitaResync() {
        if (System.currentTimeMillis() - mGenResyncTs < 30 * 1000L) return;
        mGenResyncTs = System.currentTimeMillis();
        App.log("SYNC: generazione finita mentre eravamo via, resync dal server");
        autoResync("gen-finita-bg");
    }

    // Lettura dal server sul PC: con il token nei prefs interrogo
    // /chat-runs/active per il thread corrente. Se la generazione recente e'
    // finita mentre eravamo via (runs vuoto), ricarico la chat cosi telefono e
    // PC mostrano gli stessi messaggi; se e' ancora attiva, Studio si
    // riconnette da solo allo stream e salto.
    private void checkGenStatusAndResync(boolean entryViaNotification) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
                    String ip = p.getString("host", "");
                    String ddns = p.getString("ddns", "");
                    String port = p.getString("port", "8888");
                    String tok = p.getString("auth_access", "");
                    if ((ip.isEmpty() && ddns.isEmpty()) || tok.isEmpty()) {
                        App.log("SYNC: host o token assenti, salto");
                        return;
                    }
                    String base = App.baseUrl(App.resolveHost(MainActivity.this, ip, ddns, port), port);
                    final String tid = currentThreadId();
                    java.net.URL u = new java.net.URL(base + "/api/inference/chat-runs/active?threadId="
                            + java.net.URLEncoder.encode(tid, "UTF-8"));
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                    c.setRequestProperty("Authorization", "Bearer " + tok);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    int code = c.getResponseCode();
                    if (code != 200) {
                        App.log("SYNC: HTTP " + code + ", salto");
                        return;
                    }
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                    org.json.JSONObject j = new org.json.JSONObject(sb.toString());
                    org.json.JSONArray runs = j.optJSONArray("runs");
                    boolean active = runs != null && runs.length() > 0;
                    // v3.6.2: i run avviati dal desktop non hanno chat-run
                    // (/chat-runs/active e' vuoto): l'unica conferma che e'
                    // ancora attivo e' /api/inference/active-generations.
                    // Senza questo il check dichiarerebbe "finita" mentre il
                    // desktop sta generando: banner "risposta pronta" per errore.
                    if (!active) {
                        try {
                            java.net.URL gu = new java.net.URL(base + "/api/inference/active-generations");
                            java.net.HttpURLConnection gc = (java.net.HttpURLConnection) gu.openConnection();
                            gc.setRequestProperty("Authorization", "Bearer " + tok);
                            gc.setConnectTimeout(15000);
                            gc.setReadTimeout(20000);
                            if (gc.getResponseCode() == 200) {
                                java.io.BufferedReader gr = new java.io.BufferedReader(
                                        new java.io.InputStreamReader(gc.getInputStream(), "UTF-8"));
                                StringBuilder gsb = new StringBuilder();
                                String gl;
                                while ((gl = gr.readLine()) != null) gsb.append(gl);
                                org.json.JSONObject gj = new org.json.JSONObject(gsb.toString());
                                org.json.JSONArray gens = gj.optJSONArray("active");
                                if (gens != null) {
                                    for (int gi = 0; gi < gens.length(); gi++) {
                                        org.json.JSONObject g = gens.optJSONObject(gi);
                                        if (g == null) continue;
                                        String gt = g.optString("thread_id", "");
                                        if (!tid.isEmpty() && tid.equals(gt)) { active = true; break; }
                                    }
                                }
                                if (!active) {
                                    // Qualsiasi generazione attiva conta: il backend elenca ogni run (anche quelli avviati dal
                                    // desktop, in un altro thread). Senza questo, mentre la generazione e' in corso in un
                                    // altro thread, il check dichiarerebbe "finita" e posterebbe il banner "risposta pronta"
                                    // per errore.
                                    active = gj.optInt("count", 0) > 0;
                                }
                            }
                            gc.disconnect();
                        } catch (Exception e2) {
                            App.log("SYNC: active-generations errore " + e2.getMessage());
                        }
                    }
                    // v3.7.3: verdetto «finita» solo su prova positiva per il
                    // run di questo telefono: stato per id letto prima del
                    // verdetto (12/12 prova 2: rientro con il run ancora a
                    // ragionare — liste blippate -> notifica falsa sopra).
                    // Stato vivo -> attiva; terminale -> finita; non leggibile
                    // o non terminale -> rinvio (la completione vera la posta
                    // il service via SSE/FGS).
                    final boolean ownRunHere = mMyRunId != null && !mMyRunId.isEmpty()
                            && mMyRunThreadId != null && mMyRunThreadId.equals(tid);
                    final String ownStatus = ownRunHere ? fetchRunStatus(base, tok, mMyRunId) : "";
                    final boolean ownAlive = "queued".equals(ownStatus) || "running".equals(ownStatus)
                            || "cancelling".equals(ownStatus);
                    final boolean ownTerminal = "completed".equals(ownStatus) || "failed".equals(ownStatus)
                            || "cancelled".equals(ownStatus);
                    final boolean finalActive = active || ownAlive;
                    // v3.7.4: avvio recente (<10 s) — il run non e' ancora
                    // listabile; non dichiarare «finita» (12/12 e 12/13 13:13).
                    final boolean recentStart = mGenStartMs > 0
                            && System.currentTimeMillis() - mGenStartMs < 10000L;
                    // v3.1: se la generazione e' finita, leggo il titolo del
                    // thread cosi' la notifica "risposta pronta" mostra il nome
                    // della sessione (come fa GenService).
                    final String title = finalActive ? "" : fetchThreadTitle(base, tok, tid);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (finalActive) {
                                mSyncRetestDepth = 0;
                                App.log("SYNC: generazione ancora attiva, Studio si riconnette");
                            } else if (recentStart || (ownRunHere && !ownTerminal)) {
                                // v3.7.2/v3.7.3/v3.7.4: avvio recente, oppure il
                                // run di questo telefono non risulta terminale —
                                // non dichiarare «finita»: rinvio e retest dopo
                                // 12 s (12/13 13:13: rientro con la generazione
                                // in corso -> notifica falsa perche mGenStartMs
                                // era 0 e le liste blippavano).
                                App.log("SYNC: verdetto rinviato (avvio="
                                        + (recentStart ? "recente" : "no")
                                        + ", stato=\"" + ownStatus + "\", liste idle)");
                                if (mSyncRetestDepth < 3) {
                                    mSyncRetestDepth++;
                                    final int attempt = mSyncRetestDepth;
                                    new android.os.Handler(getMainLooper()).postDelayed(
                                            new Runnable() {
                                                @Override
                                                public void run() {
                                                    App.log("SYNC: retest dopo rinvio (tentativo "
                                                            + attempt + ")");
                                                    checkGenStatusAndResync(entryViaNotification);
                                                }
                                            }, 12000L);
                                }
                            } else {
                                mSyncRetestDepth = 0;
                                // Generazione finita mentre eravamo via e il service
                                // non l'ha mai segnata (non era partito): mando la
                                // notifica "risposta pronta" e ri-sincronizzo.
                                // v3.8: se il service ha gia' segnato la fine
                                // (gen_done_ts recente) la notifica e' passata:
                                // non si duplica (13/12 21:37: il retest riposto
                                // una notifica gia' inviata dal service).
                                SharedPreferences doneP = getSharedPreferences(PREFS, MODE_PRIVATE);
                                long doneTs = doneP.getLong("gen_done_ts", 0L);
                                boolean alreadyNotified = doneTs > 0
                                        && System.currentTimeMillis() - doneTs < 120000L;
                                if (alreadyNotified) {
                                    App.log("SYNC: service ha gia' segnalato la fine, notifica non duplicata");
                                } else {
                                    App.log("SYNC: generazione finita senza notifica, postResponseReady");
                                    GenService.postResponseReady(MainActivity.this, tid, title);
                                }
                                showResponseReadyBanner(tid, title);
                                if (!entryViaNotification) genFinitaResync();
                            }
                        }
                    });
                } catch (Exception e) {
                    App.log("SYNC: errore " + e.getMessage());
                }
            }
        }).start();
    }

    private void autoResync(String why) {
        // Cooldown generale: non ri-sincronizzare se l'ultimo resync
        // e' successo da pochissimo. Evita che trigger diversi in rapida
        // successione (schermo acceso + generazione finita + rientro)
        // fanno un reload subito dopo l'altro.
        long last = mLastResyncTs;
        if (System.currentTimeMillis() - last < RESYNC_COOLDOWN_MS) {
            App.log("RESYNC auto (" + why + "): cooldown, salto");
            return;
        }
        mLastResyncTs = System.currentTimeMillis();
        String pageUrl = webView.getUrl();
        if (pageUrl == null || !pageUrl.contains("chat")) {
            App.log("RESYNC auto (" + why + "): non su una chat, salto");
            return;
        }
        App.log("RESYNC auto (" + why + "): " + pageUrl);
        webView.clearCache(true);
        updateBar();
        String js = "(function(){" +
                "function finish(ok){try{location.reload();}catch(e){}}" +
                "if(!window.indexedDB||!indexedDB.deleteDatabase){finish(false);return;}" +
                "if(!indexedDB.databases){" +
                "var d2=indexedDB.deleteDatabase('unsloth-chat');" +
                "d2.onsuccess=function(){finish(true);};d2.onerror=function(){finish(false);};return;}" +
                "indexedDB.databases().then(function(list){" +
                "if(!list||list.length===0){finish(true);return;}" +
                "var names=list.map(function(d){return d.name;});" +
                "try{UnslothBridge.appLog('RESYNC db: '+names.join(', '));}catch(e){}" +
                "var pending=0,done=function(){if(--pending===0)finish(true);};for(var i=0;i<names.length;i++){" +
                "pending++;var del=indexedDB.deleteDatabase(names[i]);" +
                "del.onsuccess=done;del.onerror=function(e){done();};del.onblocked=function(){done();};" +
                "}}).catch(function(e){finish(false);});" +
                "})();";
        webView.evaluateJavascript(js, null);
    }

    // v1.5: polling nativo di /chat-runs/active?threadId=X (stesso endpoint e
    // stesso stile di checkGenStatusAndResync, ma continuo). Rileva i run del
    // thread corrente partiti da un ALTRO client: mostra il banner, blocca
    // l'invio e a runs vuoto ri-sincronizza la chat. I run avviati da questo
    // telefono (isRecentGen) non vengono bloccati: il UI di Studio li mostra
    // gia' in corso e l'input resta libero (coda messaggi come al solito).
    private void startRunPolling() {
        if (mPollRunning) return;
        mPollRunning = true;
        mRunPollThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (mPollRunning) {
                    try {
                        pollActiveRuns();
                    } catch (Exception e) {
                        App.log("RUN-POLL errore: " + e.getMessage());
                    }
                    try {
                        Thread.sleep(RUN_POLL_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "run-poll");
        mRunPollThread.start();
    }

    private void stopRunPolling() {
        mPollRunning = false;
        if (mRunPollThread != null) mRunPollThread.interrupt();
    }

    // 3.5: poll veloce (ogni 700 ms) che gira la JS di rilevamento approvazione.
    // Non aspetta il ciclo di 3 s del polling run (con le sue doppie HTTP 15 s/20 s).
    private void startApprovalPolling() {
        if (mApprovalPollRunning) return;
        mApprovalPollRunning = true;
        mApprovalPollThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (mApprovalPollRunning) {
                    try {
                        checkApprovalPending();
                    } catch (Exception e) {
                        App.log("APPROVAL: poll errore " + e.getMessage());
                    }
                    try {
                        Thread.sleep(APPROVAL_POLL_MS);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "approval-poll");
        mApprovalPollThread.start();
    }

    private void stopApprovalPolling() {
        mApprovalPollRunning = false;
        if (mApprovalPollThread != null) mApprovalPollThread.interrupt();
    }

    // Il run nell'array e' "mio" se contiene l'id catturato dal polling
    // eventi di questa app (mMyRunId): vale anche oltre la finestra di 10 min
    // di isRecentGen(), cosi un run lungo partito da qui non diventa
    // "cross-client" con banner e blocco invio.
    private boolean isMyRun(org.json.JSONArray runs) {
        String id = mMyRunId;
        if (id == null || id.isEmpty() || runs == null) return false;
        for (int i = 0; i < runs.length(); i++) {
            org.json.JSONObject o = runs.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return true;
        }
        return false;
    }

    private void pollActiveRuns() {
        // mPageUrl, non webView.getUrl(): questo gira su un thread di
        // background e gli accessi WebView fuori dal thread UI lancia.
        String url = mPageUrl;
        if (url == null || !url.contains("chat")) return;
        final String tid = currentThreadId();
        if (tid.isEmpty()) return;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        String ip = p.getString("host", "");
        String ddns = p.getString("ddns", "");
        String port = p.getString("port", "8888");
        String tok = p.getString("auth_access", "");
        if ((ip.isEmpty() && ddns.isEmpty()) || tok.isEmpty()) return;
        String base = App.baseUrl(App.resolveHost(this, ip, ddns, port), port);
        java.net.HttpURLConnection c = null;
        try {
            java.net.URL u = new java.net.URL(base + "/api/inference/chat-runs/active?threadId="
                    + java.net.URLEncoder.encode(tid, "UTF-8"));
            c = (java.net.HttpURLConnection) u.openConnection();
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            int code = c.getResponseCode();
            if (code == 401) {
                // Token scaduto: rinnovo (max una volta al minuto) e salto il giro.
                if (System.currentTimeMillis() - mLastAuthRefreshMs > 60 * 1000L) {
                    mLastAuthRefreshMs = System.currentTimeMillis();
                    refreshAuthTokens(base);
                }
                return;
            }
            if (code != 200) return;
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            org.json.JSONObject j = new org.json.JSONObject(sb.toString());
            org.json.JSONArray runs = j.optJSONArray("runs");
            final boolean chatActive = runs != null && runs.length() > 0;
            // v3.2: secondo segnale — /api/inference/active-generations.
            // L'app desktop fa l'inferenza via /v1/chat/completions e NON crea
            // chat-runs (/chat-runs/active non le mostra): questo endpoint le
            // mostra (entry: thread_id, run_id, kind, account_id).
            // - genForThread: entry del thread corrente -> run esterno
            // - anyGen: fallback count>0 (generazione attiva in questa installazione)
            // - myGen: run_id == mMyRunId -> run partito da questo telefono
            boolean genThreadMatch = false;
            boolean anyGen = false;
            boolean myGen = false;
            long threadStartMs = -1;
            // Thread reale del run attivo, letto dalle voci di
            // active-generations (thread_id): serve al banner "risposta
            // pronta" per targeting la chat giusta a completione.
            String runThread = "";
            java.net.HttpURLConnection gc = null;
            try {
                java.net.URL gu = new java.net.URL(base + "/api/inference/active-generations");
                gc = (java.net.HttpURLConnection) gu.openConnection();
                gc.setRequestProperty("Authorization", "Bearer " + tok);
                gc.setConnectTimeout(15000);
                gc.setReadTimeout(20000);
                int gcode = gc.getResponseCode();
                if (gcode == 200) {
                    java.io.BufferedReader gr = new java.io.BufferedReader(
                            new java.io.InputStreamReader(gc.getInputStream(), "UTF-8"));
                    StringBuilder gsb = new StringBuilder();
                    String gline;
                    while ((gline = gr.readLine()) != null) gsb.append(gline);
                    org.json.JSONObject gj = new org.json.JSONObject(gsb.toString());
                    org.json.JSONArray gens = gj.optJSONArray("active");
                    int gcount = gj.optInt("count", 0);
                    final String mId = mMyRunId;
                    if (gens != null) {
                        for (int i = 0; i < gens.length(); i++) {
                            org.json.JSONObject g = gens.optJSONObject(i);
                            if (g == null) continue;
                            String gt = g.optString("thread_id", "");
                            String grid = g.optString("run_id", "");
                            if (!tid.isEmpty() && tid.equals(gt)) {
                                genThreadMatch = true;
                                // v3.6.2: started_at (secondi) del run attivo in
                                // questo thread, per distinguere il run mio da
                                // uno avviato da un altro dispositivo.
                                threadStartMs = (long) (g.optDouble("started_at", 0.0) * 1000L);
                            }
                            if (!grid.isEmpty() && mId != null && mId.equals(grid)) myGen = true;
                            // Thread reale del run: si preferisce l'entry del
                            // run mio, altrimenti la prima entry in una chat
                            // diversa da quella aperta.
                            if (!gt.isEmpty()) {
                                if (!tid.equals(gt) && runThread.isEmpty()) runThread = gt;
                                if (mId != null && mId.equals(grid)) runThread = gt;
                            }
                        }
                    }
                    if (gcount > 0) anyGen = true;
                } else {
                    App.log("RUN-POLL: active-generations risponde " + gcode);
                }
            } catch (Exception e2) {
                App.log("RUN-POLL: active-generations errore " + e2.getMessage());
            } finally {
                if (gc != null) gc.disconnect();
            }
            // v3.6.3: stato del run MIO letto per id (GET /chat-runs/<id>).
            // /active e' thread-scoped e la sua assenza non prova niente:
            // il run visto solo dal thread di origine blippava, e il banner
            // «risposta pronta» usciva immediato (10/12, test 1) o mai
            // (test 2). Lo stato per id dice nero su bianco se il run e'
            // in corso ('queued','running','cancelling') o finito.
            boolean ownRunsActive = false;
            boolean ownRunTerminal = false;
            boolean ownStatusKnown = false;
            if (mMyRunId != null && !mMyRunId.isEmpty()) {
                java.net.HttpURLConnection oc = null;
                try {
                    java.net.URL ou = new java.net.URL(base + "/api/inference/chat-runs/"
                            + java.net.URLEncoder.encode(mMyRunId, "UTF-8"));
                    oc = (java.net.HttpURLConnection) ou.openConnection();
                    oc.setRequestProperty("Authorization", "Bearer " + tok);
                    oc.setConnectTimeout(15000);
                    oc.setReadTimeout(20000);
                    int ocode = oc.getResponseCode();
                    if (ocode == 200) {
                        java.io.BufferedReader obr = new java.io.BufferedReader(
                                new java.io.InputStreamReader(oc.getInputStream(), "UTF-8"));
                        StringBuilder osb = new StringBuilder();
                        String oline;
                        while ((oline = obr.readLine()) != null) osb.append(oline);
                        org.json.JSONObject oj = new org.json.JSONObject(osb.toString());
                        String status = oj.optString("status", "");
                        // v3.7.2: stati espliciti. Solo queued/running/cancelling
                        // tengono il run vivo; «finito» solo per completed/
                        // failed/cancelled (stesso set del resync). Un stato non
                        // riconosciuto non dichiara niente (12/12: il falso banner
                        // usciva 2-5 s dopo l'avvio del run).
                        ownRunsActive = "queued".equals(status) || "running".equals(status)
                                || "cancelling".equals(status);
                        ownRunTerminal = "completed".equals(status) || "failed".equals(status)
                                || "cancelled".equals(status);
                        ownStatusKnown = ownRunsActive || ownRunTerminal;
                        if (!ownStatusKnown) {
                            App.log("RUN-POLL: stato run mio non riconosciuto: " + status);
                        }
                    } else {
                        App.log("RUN-POLL: stato run mio risponde " + ocode);
                    }
                } catch (Exception e3) {
                    App.log("RUN-POLL: stato run mio errore " + e3.getMessage());
                } finally {
                    if (oc != null) oc.disconnect();
                }
            }
            final boolean active = chatActive || genThreadMatch || anyGen || ownRunsActive;
            if (active) {
                mIdleStreak = 0;
                // v3.6.2: il timestamp persistito (v3.5.1) e' solo un suggerimento.
                // Un run attivo in questo thread puo' essere nato da un altro
                // dispositivo (timestamp stale di un run mio appena finito): il
                // run e' "mio" solo se il server dice che e' nato entro 5 s
                // dall'avvio da questo telefono (oppure id == mMyRunId).
                // ownRunsActive: run di questo telefono visto solo dalla query
                // sul suo stesso thread -> ancora in corso, resta «mio».
                final boolean myById = isMyRun(runs) || myGen || ownRunsActive;
                final boolean myByTs = !myById && isRecentGen()
                        && mMyRunThreadId != null && mMyRunThreadId.equals(tid)
                        && threadStartMs > 0 && threadStartMs <= mGenStartMs + 5000L;
                if (myById || myByTs) {
                    // Run avviato da questo telefono (id == mMyRunId oppure
                    // partenza recente): il UI di Studio lo mostra gia' in
                    // corso, niente blocco: l'input resta libero e i messaggi
                    // si mettono in coda come al solito.
                    if (mRunActive) {
                        mRunActive = false;
                        mSawActiveThread = "";
                        mRunOtherThread = "";
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                setGenBanner(false);
                                lockComposer(false);
                                hideRetryBox(false);
                            }
                        });
                    }
                } else {
                    // Run partito da un altro client: banner + blocco invio.
                    mSawActiveThread = tid;
                    // Thread reale del run: "" quando il run e' davvero in
                    // questa chat (chat-run o thread match); altrimenti il
                    // thread_id letto da active-generations. Il banner di
                    // completione usa questo per la chat giusta.
                    mRunOtherThread = (chatActive || genThreadMatch) ? "" : runThread;
                    if (!mRunActive) {
                        mRunActive = true;
                        String segnale = chatActive ? "chat-run" : (genThreadMatch ? "thread match" : "fallback count>0");
                        App.log("RUN-POLL: run cross-client attivo nel thread " + tid + " [" + segnale + "]");
                    }
                    // v2.7: mirroring. Apri l'SSE nativo del run esterno:
                    // streamma i chunk nel banner e tiene il run vivo
                    // (follower "attento", stopWhenUnattended). Se e' un run
                    // diverso da quello gia' aperto, riparte da zero:
                    // cursore azzerato e testo azzerato. Solo per i run con
                    // id chat-run: i run visibili solo via active-generations
                    // (partiti dal desktop) non hanno id chat-run, il banner
                    // e il lock si fanno lo stesso.
                    String extId = "";
                    if (runs != null && runs.length() > 0) {
                        org.json.JSONObject first = runs.optJSONObject(0);
                        if (first != null) extId = first.optString("id", "");
                    }
                    if (!extId.isEmpty()) {
                        if (!extId.equals(mMirrorRunId)) {
                            mMirrorAfter = 0;
                            synchronized (mMirrorText) { mMirrorText.setLength(0); }
                            mMirrorRunId = extId;
                            App.log("MIRROR: SSE del run esterno " + extId);
                            startMirrorSse(base, extId);
                        }
                    } else {
                        // v3.6.2: run esterno senza chat-run (partito dal desktop):
                        // il thread non e' streammabile; scarto il mirror e leggo
                        // l'anteprima live dal thread per il banner (segno che il
                        // sistema sta ragionando).
                        if (mMirrorRunId != null) {
                            stopMirror();
                            App.log("MIRROR: rimosso (run senza chat-run)");
                        }
                        pollThreadMessagePreview(base, tok, tid);
                    }
                    // Banner e lock a ogni tick: setGenBanner riusa lo stesso
                    // elemento (geometria ricalibrata, testo solo se cambiato)
                    // e i tick successivi ripetono comunque la ripresa se la
                    // prima iniezione fallisce (pagina in caricamento, JS
                    // null) o Studio re-renderizza.
                    // hideRetryBox: finche' il run esterno e' attivo, nasconde
                    // il box errore "interrupted" della SPA (Retry inutile,
                    // darebbe 409 sul run in corso).
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setGenBanner(true);
                            lockComposer(true);
                            hideRetryBox(true);
                        }
                    });
                }
            } else {
                // v3.5.1: ripulita idempotente a ogni giro inattivo,
                // indipendentemente da mRunActive: se banner/lock/hideRetryBox
                // sono rimasti appiccicati (es. transizione non raggiunta o
                // banner mostrato da una iniezione precedente) la pulizia la
                // fa questo giro. Sette righe JS ogni 3 s in stato stazionario,
                // economiche: senza banner/lock il JS e' un no-op.
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setGenBanner(false);
                        lockComposer(false);
                        hideRetryBox(false);
                    }
                });

                // Nessun run attivo: pulisco anche il timestamp di avvio
                // (stale una volta che il run e' finito, altrimenti isRecentGen()
                // continuerebbe a mostrare il run come "mio" per 10 minuti).
                // v3.7.2: dentro la finestra di grazia (primi 10 s dall'avvio)
                // il timestamp RESTA, altrimenti inGrace di sotto leggerebbe
                // sempre zero.
                final boolean inGrace = mGenStartMs > 0
                        && System.currentTimeMillis() - mGenStartMs < 10000L;
                if (!inGrace) {
                    mGenStartMs = 0;
                    getSharedPreferences(PREFS, MODE_PRIVATE)
                            .edit().remove("gen_start_ms").apply();
                }
                mPreviewText = "";
                mPreviewThreadId = "";

                // Nessun run attivo. Il valore di "run mio" che arriva da una
                // sessione precedente (startup, prefs) non deve far scattare
                // il banner o riconoscere il run come mio: conta solo un run
                // avviato/catturato in QUESTO processo. Il run mio di questo
                // processo appena finito lo azzero comunque (conta solo
                // mentre e' ancora attivo, per riconoscerlo come mio nel poll
                // /active).
                final boolean wasMyRun = mRunStartedInThisProcess
                        && mMyRunId != null && !mMyRunId.isEmpty();
                final String myTid = wasMyRun ? mMyRunThreadId : null;
                // Run mio «dichiarato finito» dal server (stato per id), non
                // dall'assenza dalle liste: e' questo che apre il banner.
                // v3.7.3: solo prova positiva — «finito» solo se lo stato per id
                // dice completed/failed/cancelled. Stato non leggibile o
                // sconosciuto -> rinvio (la completione vera la posta il service
                // via SSE/FGS); meglio nessun banner che uno falso.
                final boolean myDone = wasMyRun && ownRunTerminal;
                if ((mMyRunId != null || mMyRunThreadId != null) && myDone) {
                    mMyRunId = null;
                    mMyRunThreadId = null;
                    getSharedPreferences(PREFS, MODE_PRIVATE)
                            .edit().remove("my_run_id").remove("my_run_thread").apply();
                }

                // v3.4: risposta pronta in primo piano -> banner in-app.
                // Solo a transizione (run appena finito), non al polling
                // in stato stazionario. Per un run in un altro thread
                // sbattuto da qui dentro (mSawActiveThread) il banner guarda
                // quel thread.
                // v3.7.2: nessun verdetto «finito» nei primi 10 s dall'avvio e
                // mai su un solo tick idle: due tick consecutivi (~6 s) prima
                // del banner — un blip delle liste non basta piu.
                mIdleStreak = inGrace ? 0 : mIdleStreak + 1;
                final boolean justFinished = !inGrace && mIdleStreak >= 2
                        && (myDone || mRunActive);
                if (justFinished) {
                    final String bannerTid = (wasMyRun && myTid != null
                            && !myTid.isEmpty())
                            ? myTid
                            : (mRunActive && !mRunOtherThread.isEmpty())
                                    ? mRunOtherThread
                                    : (mRunActive && !tid.equals(mSawActiveThread))
                                            ? mSawActiveThread : tid;
                    final String bannerTitle = (bannerTid == null || bannerTid.isEmpty())
                            ? "" : fetchThreadTitle(base, tok, bannerTid);
                    App.log("RUN-POLL: risposta pronta (thread " + bannerTid + ")");
                    runOnUiThread(() -> showResponseReadyBanner(bannerTid, bannerTitle));
                }
                if (mRunActive && !tid.equals(mSawActiveThread)) {
                    // Cambio di thread con un run attivo in un altro: azzero
                    // banner, lock e mirroring, senza resync (il run non
                    // riguarda questa chat).
                    mRunActive = false;
                    mSawActiveThread = "";
                    mRunOtherThread = "";
                    stopMirror();
                    mPreviewText = "";
                    mPreviewThreadId = "";
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setGenBanner(false);
                            lockComposer(false);
                            hideRetryBox(false);
                        }
                    });
                } else if (mRunActive) {
                    // Run finito nel thread corrente: sblocco. Se era un run
                    // MIO (partito da questa app) Studio ha gia' streamato la
                    // risposta in pagina: niente resync. Se era partito da un
                    // altro client (Studio non l'ha mai "visto"),
                    // ri-sincronizzo la chat dal server.
                    mRunActive = false;
                    mSawActiveThread = "";
                    mRunOtherThread = "";
                    stopMirror();
                    mPreviewText = "";
                    mPreviewThreadId = "";
                    if (wasMyRun) {
                        App.log("RUN-POLL: mio run finito, niente resync");
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                setGenBanner(false);
                                lockComposer(false);
                                hideRetryBox(false);
                            }
                        });
                    } else {
                        App.log("RUN-POLL: run finito, resync");
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                setGenBanner(false);
                                lockComposer(false);
                                hideRetryBox(false);
                                String u2 = webView.getUrl();
                                if (u2 != null && u2.contains(tid) && !isRecentGen()) genFinitaResync();
                            }
                        });
                    }
                }
            }
        } catch (Exception e) {
            App.log("RUN-POLL errore: " + e.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // Rinnova i token nei prefs via /api/auth/refresh (stesso flusso di
    // GenService): il refresh token e' single-use, quindi salvo quello nuovo.
    private void refreshAuthTokens(String base) {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String rt = p.getString("auth_refresh", "");
            // v2.8: la pagina potrebbe avere un refresh token piu' fresco
            // (ruotato dall'SPA dopo l'ultimo sync nei prefs): se c'e', uso
            // quello, altrimenti il refresh qui consumerebbe il token sbagliato.
            String pageTok = readPageTokensBlocking(5000L);
            if (!pageTok.isEmpty()) {
                String prt = pageTok.substring(pageTok.indexOf('|') + 1);
                if (!prt.equals(rt)) rt = prt;
            }
            if (rt.isEmpty()) return;
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(base + "/api/auth/refresh").openConnection();
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.getOutputStream().write(("{\"refresh_token\":\"" + rt + "\"}").getBytes("UTF-8"));
            if (c.getResponseCode() != 200) {
                App.log("RUN-POLL: refresh token fallito");
                return;
            }
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            org.json.JSONObject j = new org.json.JSONObject(sb.toString());
            String at = j.optString("access_token");
            String nrt = j.optString("refresh_token");
            if (at.isEmpty()) return;
            p.edit().putString("auth_access", at).putString("auth_refresh", nrt)
                    .putLong("auth_synced_ts", System.currentTimeMillis()).apply();
            // v2.8: riscrivo i token freschi nella pagina, altrimenti l'SPA
            // resterebbe con il refresh token appena consumato (401 al suo
            // prossimo refresh e caduta su /login).
            injectAuthTokensToPage(at, nrt);
            App.log("RUN-POLL: token rinnovato");
        } catch (Exception e) {
            App.log("RUN-POLL: refresh errore " + e.getMessage());
        }
    }

    // Banner "risposta in generazione": iniettato nel DOM di Studio come
    // figlio del box composer (.unsloth-composer-surface), stabile ai
    // re-render di Studio durante lo streaming (un antenato piu' alto viene
    // riconciliato da React e fa sparire il div). Larga uguale alla card
    // "2 runtime updates" di Studio: larghezza viewport meno 2rem, centrata
    // sulla viewport dei messaggi (.aui-thread-viewport); se assente, sul
    // documento. Offset left/right relativi al rect del composer: responsivo
    // per costruzione, ricalcolato a ogni tick. Copre tutta
    // l'area input (testo + tasto invio) con gradiente verde e spinner in
    // rotazione. pointer-events:none: non intercetta i tocchi, la chat resta
    // visibile e scorribile; il blocco dell'invio lo fa lockComposer via JS.
    // Essendo nel DOM resta sotto la sidebar di Studio e sotto i pannelli
    // nativi (drawer, Opzioni, Log, Credits). v3.5.1: non piu' reiniettato a
    // ogni tick: il banner resta un solo elemento riusato (si ricrea solo se
    // Studio lo ha eliminato con un re-render).
    private void setGenBanner(boolean show) {
        if (mBtnRetry != null) mBtnRetry.setEnabled(!show);
        try {
            String js;
            if (show) {
                String main = jsEsc(getString(R.string.gen_main));
                // v2.7: se il banner mostra il mirroring di un run esterno,
                // la riga sotto e' la preview del testo generato (ultimi 220
                // caratteri, ridotta a una riga), non "Attendi".
                String sub = jsEsc(getString(R.string.gen_wait));
                // v2.7: se il banner mostra il mirroring di un run esterno, la
                // riga sotto e' la preview del testo generato (ultimi 220 caratteri,
                // ridotta a una riga), non "Attendi".
                // v3.6.2: run esterno senza chat-run (desktop): l'anteprima arriva
                // dal thread (pollThreadMessagePreview), non dall'SSE.
                String preview = "";
                if (mMirrorRunId != null) {
                    synchronized (mMirrorText) {
                        int len = mMirrorText.length();
                        if (len > 0) preview = mMirrorText.substring(len > 220 ? len - 220 : 0, len);
                    }
                }
                if (preview.isEmpty() && mPreviewText != null && !mPreviewText.isEmpty()) {
                    preview = mPreviewText;
                }
                if (!preview.isEmpty()) {
                    preview = preview.replace("\n", " ").replace("\r", " ");
                    sub = jsEsc(preview);
                }
                js = "(function(){"
                        + "if(!window.__unslothGenStyle){"
                        + "var st=document.createElement('style');"
                        + "st.textContent='#unsloth-gen-banner{position:absolute;z-index:999999;"
                        + "display:flex;align-items:center;justify-content:center;gap:12px;"
                        + "border-radius:var(--radius-3xl,18px);"
                        + "background:linear-gradient(180deg,#00C98F,#00A371);"
                        + "border:1px solid rgba(255,255,255,.28);opacity:0;"
                        + "transition:opacity .2s ease;pointer-events:none}"
                        + "#unsloth-gen-banner.on{opacity:1}"
                        + "@keyframes unslothGenSpin{to{transform:rotate(360deg)}}"
                        + ".unsloth-gen-spin svg{animation:unslothGenSpin .9s linear infinite}"
                        + ".unsloth-gen-txt{display:flex;flex-direction:column}"
                        + ".unsloth-gen-main{color:#fff;font-weight:700;font-size:clamp(11px,3.4vw,17px);line-height:1.3;text-align:center}"
                        + ".unsloth-gen-sub{color:rgba(255,255,255,.85);font-size:clamp(10px,2.8vw,12px);margin-top:4px;text-align:center}';"
                        + "document.head.appendChild(st);window.__unslothGenStyle=true;}"
                        + "var c=document.querySelector('.unsloth-composer-surface');"
                        + "if(!c)c=document.querySelector('.unsloth-composer-editor');"
                        + "if(!c)c=document.querySelector('.aui-thread-viewport');"
                        + "if(!c)c=document.body;"
                        + "var cr=c.getBoundingClientRect();"
                        + "function rr(e){if(!e)return null;"
                        + "var q=e.getBoundingClientRect();"
                        + "return Math.round(q.left)+','+Math.round(q.top)+','+Math.round(q.right)+','+Math.round(q.bottom);}"
                        + "var vp=document.querySelector('.aui-thread-viewport');"
                        + "var vleft=0,vwidth=0;"
                        + "if(vp){var vqr=vp.getBoundingClientRect();"
                        + "vleft=vqr.left;vwidth=vqr.width;}"
                        + "var rem=parseFloat(getComputedStyle(document.documentElement).fontSize)||16;"
                        + "var vw=vwidth||document.documentElement.clientWidth||cr.right-cr.left;"
                        + "var bw=vw-2*rem;"
                        + "var bl=vwidth>0?vleft+(vwidth-bw)/2:(vw-bw)/2;"
                        + "var left=bl-cr.left,right=cr.right-(bl+bw);"
                        + "var main='" + main + "';"
                        + "var sub='" + sub + "';"
                        + "// v3.5.1: il banner diventa un solo elemento riusato: niente removeChild,"
                        + " niente restart dell'animazione spinner, niente fade opacity a ogni tick."
                        + " Ricreato solo se assente (Studio ha re-renderizzato). Il testo si"
                        + " aggiorna sui nodi esistenti via textContent (mai innerHTML), solo se"
                        + " cambiato; la geometria si ricalcola a ogni tick."
                        + "var b=document.getElementById('unsloth-gen-banner');"
                        + "var created=false;"
                        + "if(!b){"
                        + "b=document.createElement('div');b.id='unsloth-gen-banner';"
                        + "b.innerHTML='<div class=\"unsloth-gen-spin\"><svg width=\"30\" height=\"30\" viewBox=\"0 0 24 24\" fill=\"none\">"
                        + "<path d=\"M21,12 A9,9 0 1 1 12,3\" stroke=\"#fff\" stroke-width=\"2.5\" stroke-linecap=\"round\"/></svg></div>"
                        + "<div class=\"unsloth-gen-txt\"><div class=\"unsloth-gen-main\"></div><div class=\"unsloth-gen-sub\"></div></div>';"
                        + "c.appendChild(b);created=true;}"
                        + "var mEl=b.querySelector('.unsloth-gen-main');"
                        + "var sEl=b.querySelector('.unsloth-gen-sub');"
                        + "if(mEl&&mEl.textContent!==main)mEl.textContent=main;"
                        + "if(sEl&&sEl.textContent!==sub)sEl.textContent=sub;"
                        + "b.style.left=left+'px';"
                        + "b.style.right=right+'px';"
                        + "b.style.top='0px';"
                        + "b.style.height='100%';"
                        + "b.style.opacity='1';"
                        + "window.__unslothGenBannerInfo=rr(b)+'|op='+getComputedStyle(b).opacity+'|created='+created;"
                        + "return 'ok|info='+window.__unslothGenBannerInfo+'|c='+rr(c)+'|vp='+rr(vp)+'|rem='+Math.round(rem)+'|bw='+Math.round(bw)+'|lr='+Math.round(left)+','+Math.round(right);"
                        + "})();";
            } else {
                js = "(function(){"
                        + "var b=document.getElementById('unsloth-gen-banner');"
                        + "if(!b)return 'none';"
                        + "b.style.opacity='0';"
                        + "setTimeout(function(){if(b.parentNode)b.parentNode.removeChild(b);},260);"
                        + "return 'ok';"
                        + "})();";
            }
            webView.evaluateJavascript(js, new ValueCallback<String>() {
                @Override
                public void onReceiveValue(String value) {
                    App.log("BANNER js: " + value);
                }
            });
        } catch (Exception e) {
            App.log("BANNER errore: " + e.getMessage());
        }
    }

    // Escape per stringhe JS single-quoted (testi del banner).
    private static String jsEsc(String s) {
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }

    // Blocca il composer dentro la web view: send disabled, editor readonly.
    // I listener capture installati da injectComposerGuard bloccano anche il
    // click sul send e l'Enter finche' window.__unslothLock e' vero.
    private void lockComposer(boolean lock) {
        try {
            String js = "(function(){" +
                    "window.__unslothLock=" + lock + ";" +
                    "var s=document.querySelector('.aui-composer-send');" +
                    "if(!s)s=document.querySelector('button[aria-label=\"Send message\"]');" +
                    "if(s){s.disabled=" + lock + ";}" +
                    "var e=document.querySelector('.unsloth-composer-editor textarea,.unsloth-composer-editor [contenteditable=\"true\"],.unsloth-composer-editor [role=\"textbox\"]');" +
                    "if(e){e.readOnly=" + lock + ";" +
                    (lock ? "e.style.opacity='0.6';" : "e.style.opacity='';") + "}" +
                    "})();";
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            App.log("LOCK errore: " + e.getMessage());
        }
    }

    // Listener capture su document (una volta per pagina): finche' il lock e'
    // attivo bloccano il click sul pulsante send e l'Enter nell'editor.
    // Stanno su document, quindi sopravvivono ai re-render di React/Studio.
    private void injectComposerGuard() {
        try {
            String js = "(function(){" +
                    "if(window.__unslothGuard)return;" +
                    "window.__unslothGuard=true;window.__unslothLock=false;" +
                    "document.addEventListener('click',function(ev){" +
                    "if(!window.__unslothLock)return;" +
                    "var t=ev.target;if(!t||!t.closest)return;" +
                    "if(t.closest('.aui-composer-send')){ev.preventDefault();ev.stopPropagation();}" +
                    "},true);" +
                    "document.addEventListener('keydown',function(ev){" +
                    "if(!window.__unslothLock)return;" +
                    "var t=ev.target;if(!t||!t.closest)return;" +
                    "if(t.closest('.unsloth-composer-editor')&&ev.key==='Enter'&&!ev.shiftKey){" +
                    "ev.preventDefault();ev.stopPropagation();}" +
                    "},true);" +
                    "})();";
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            App.log("GUARD errore: " + e.getMessage());
        }
    }

    // v2.7: chiude il mirroring: ferma il thread SSE, azzera l'id del run
    // e svuota il testo. Idempotente: viene chiamato anche quando non c'e'
    // niente da chiudere (run "mio", cambio di thread), lascia stato pulito.
    // v3.6.2: anteprima live del ragionamento di un run esterno senza SSE
    // (partito dal desktop, senza chat-run): interroga
    // GET /api/chat/threads/<tid>/messages?limit=2 e mostra nel banner il
    // testo del ragionamento (o il testo) dell'ultimo messaggio assistant,
    // come segno che il sistema sta ragionando. Throttle: massimo una
    // fetch ogni 1.5 s. Reset al cambio di thread.
    private void pollThreadMessagePreview(final String base, final String tok, final String tid) {
        if (tid == null || tid.isEmpty()) return;
        if (mPreviewThreadId != null && !mPreviewThreadId.equals(tid)) {
            mPreviewText = "";
        }
        mPreviewThreadId = tid;
        long now = System.currentTimeMillis();
        // v3.8 (05/12): il run esterno senza chat-run (desktop) non ha SSE: la
        // preview arriva da GET /messages, quindi il fetch deve essere frequente
        // (non ci si arricchisce da niente se il polling e' lento). 600 ms.
        if (now - mPreviewFetchMs < 600L) return;
        mPreviewFetchMs = now;
        try {
            java.net.URL u = new java.net.URL(base + "/api/chat/threads/"
                    + java.net.URLEncoder.encode(tid, "UTF-8") + "/messages?limit=2");
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
            c.setRequestProperty("Authorization", "Bearer " + tok);
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            if (c.getResponseCode() != 200) { mPreviewText = ""; return; }
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            final org.json.JSONObject j = new org.json.JSONObject(sb.toString());
            final org.json.JSONArray msgs = j.optJSONArray("messages");
            if (msgs == null || msgs.length() == 0) { mPreviewText = ""; return; }
            final org.json.JSONObject m = msgs.optJSONObject(msgs.length() - 1);
            if (m == null) { mPreviewText = ""; return; }
            if (!"assistant".equals(m.optString("role", ""))) { mPreviewText = ""; return; }
            final Object content = m.opt("content");
            if (!(content instanceof org.json.JSONArray)) { mPreviewText = ""; return; }
            final org.json.JSONArray parts = (org.json.JSONArray) content;
            // v3.8 (05/12): il pezzo da mostrare e' l'ultimo del thread che ha
            // testo (reasoning o text, l'ordine di stream): cosi il banner mostra
            // sempre quello che sta scorrendo ORA, non il primo reasoning scritto
            // a inizio run.
            String src = "";
            for (int i = 0; i < parts.length(); i++) {
                final org.json.JSONObject pp = parts.optJSONObject(i);
                if (pp == null) continue;
                final String pType = pp.optString("type", "");
                final String pText = pp.optString("text", "");
                if (pText.isEmpty()) continue;
                if ("reasoning".equals(pType) || "thinking".equals(pType)
                        || "text".equals(pType) || "output_text".equals(pType)) {
                    src = pText;
                }
            }
            if (src.isEmpty()) { mPreviewText = ""; return; }
            src = src.replace("\n", " ").replace("\r", " ").trim();
            if (src.length() > 220) src = src.substring(src.length() - 220);
            mPreviewText = src;
        } catch (Exception e) {
            App.log("PREVIEW errore: " + e.getMessage());
            mPreviewText = "";
        }
    }
    private void stopMirror() {
        mMirrorStop = true;
        mMirrorRunId = null;
        synchronized (mMirrorText) { mMirrorText.setLength(0); }
        if (mMirrorThread != null) {
            mMirrorThread.interrupt();
            mMirrorThread = null;
        }
    }

    // v2.7: SSE nativo del run esterno (POST /chat-runs/<id>/events?after=N,
    // stesso pattern di GenService.openSse). Finche' e' aperto, Studio conta
    // l'app come follower "attento" e non ferma un run stopWhenUnattended.
    // I chunk vengono appesi a mMirrorText (solo preview: si tiene la coda,
    // tetto 200k caratteri) e updateMirrorPreview li sposta nella riga sotto
    // del banner ogni 400 ms.
    // Riaperture: 401 -> rinnovo token e riprovo; stream caduto -> riapero
    // dall'ultimo cursore (linee id: delle frame), niente replay dei chunk
    // gia' ricevuti; stream chiuso pulito -> il backend lo chiude solo
    // quando il run e' terminale (o l'id e' sparito): segno la fine qui, il
    // poller fa il resync e le notifiche come d'abitudine.
    private void startMirrorSse(final String base, final String runId) {
        if (mMirrorThread != null) {
            mMirrorStop = true;
            mMirrorThread.interrupt();
            mMirrorThread = null;
        }
        mMirrorStop = false;
        mMirrorAfter = 0;
        synchronized (mMirrorText) { mMirrorText.setLength(0); }
        mLastMirrorUiMs = 0;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!mMirrorStop && runId.equals(mMirrorRunId)) {
                    long after = mMirrorAfter;
                    java.net.HttpURLConnection conn = null;
                    boolean failed = false;
                    try {
                        String tok = getSharedPreferences(PREFS, MODE_PRIVATE).getString("auth_access", "");
                        if (tok.isEmpty()) {
                            App.log("MIRROR: token assente, attendo");
                            Thread.sleep(3000);
                            continue;
                        }
                        java.net.URL u = new java.net.URL(base
                                + "/api/inference/chat-runs/" + runId + "/events?after=" + after);
                        conn = (java.net.HttpURLConnection) u.openConnection();
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("Authorization", "Bearer " + tok);
                        conn.setRequestProperty("Accept", "text/event-stream");
                        conn.setRequestProperty("Content-Type", "application/json");
                        conn.setConnectTimeout(15000);
                        // Larga: i keep-alive del server arrivano ogni 15s anche
                        // a vuoto, ma un run lungo non deve farla morire.
                        conn.setReadTimeout(300000);
                        conn.setDoOutput(true);
                        conn.getOutputStream().write("{}".getBytes("UTF-8"));
                        int code = conn.getResponseCode();
                        if (code == 401) {
                            if (System.currentTimeMillis() - mLastAuthRefreshMs > 60 * 1000L) {
                                mLastAuthRefreshMs = System.currentTimeMillis();
                                refreshAuthTokens(base);
                            }
                            App.log("MIRROR: 401, rinnovo token e riprovo");
                            Thread.sleep(3000);
                            continue;
                        }
                        if (code != 200) {
                            App.log("MIRROR: SSE HTTP " + code + ", attendo");
                            Thread.sleep(3000);
                            continue;
                        }
                        App.log("MIRROR: SSE aperto per " + runId + " (after=" + after + ")");
                        java.io.BufferedReader r = new java.io.BufferedReader(
                                new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
                        String line;
                        while (!mMirrorStop && (line = r.readLine()) != null) {
                            if (line.startsWith("id:")) {
                                // Cursore della frame: su riapertura riparto da qui.
                                try {
                                    long seq = Long.parseLong(line.substring(3).trim());
                                    if (seq > mMirrorAfter) mMirrorAfter = seq;
                                } catch (Exception e) {
                                }
                            } else if (line.startsWith("data:")) {
                                try {
                                    org.json.JSONObject j = new org.json.JSONObject(line.substring(5).trim());
                                    String type = j.optString("type", "");
                                    if ("chunk".equals(type)) {
                                        org.json.JSONObject payload = j.optJSONObject("payload");
                                        if (payload != null) {
                                            org.json.JSONArray choices = payload.optJSONArray("choices");
                                            if (choices != null && choices.length() > 0) {
                                                org.json.JSONObject choice = choices.optJSONObject(0);
                                                if (choice != null) {
                                                    org.json.JSONObject delta = choice.optJSONObject("delta");
                                                    if (delta != null) {
                                                        // v3.8 (05/12): il delta puo' portare anche il ragionamento
                                                        // — o il markup <think>...</think> dentro content (anche a aperto, durante lo
                                                        // streaming), o reasoning_content / reasoning_details (stesso formato che
                                                        // l'SPA legge in Qa). Il testo fuori dai blocchi think e' il content vero.
                                                        String text = delta.optString("content", "");
                                                        if (text == null) text = "";
                                                        // Separa i blocchi think (aperti e chiusi) dal testo.
                                                        StringBuilder textBuf = new StringBuilder();
                                                        String reasoning = "";
                                                        while (true) {
                                                            int open = text.indexOf("<think>");
                                                            if (open == -1) { textBuf.append(text); break; }
                                                            int close = text.indexOf("</think>", open + 7);
                                                            textBuf.append(text.substring(0, open));
                                                            if (close == -1) { reasoning += text.substring(open + 7); break; }
                                                            reasoning += text.substring(open + 7, close);
                                                            text = text.substring(close + 8);
                                                        }
                                                        String content = textBuf.toString();
                                                        // + reasoning_content / reasoning_details (opzionali).
                                                        String extra = delta.optString("reasoning_content", "");
                                                        if (extra != null && !extra.isEmpty()) reasoning += extra;
                                                        org.json.JSONArray rd = delta.optJSONArray("reasoning_details");
                                                        if (rd != null) {
                                                            for (int i = 0; i < rd.length(); i++) {
                                                                org.json.JSONObject o = rd.optJSONObject(i);
                                                                if (o != null) {
                                                                    String t = o.optString("text", "");
                                                                    if (!t.isEmpty()) reasoning += t;
                                                                }
                                                            }
                                                        }
                                                        if (!reasoning.isEmpty()) {
                                                            synchronized (mMirrorText) {
                                                                mMirrorText.append(reasoning);
                                                                if (mMirrorText.length() > 200000) {
                                                                    mMirrorText.delete(0, mMirrorText.length() - 200000);
                                                                }
                                                            }
                                                            updateMirrorPreview();
                                                        }
                                                        if (content != null && !content.isEmpty()) {
                                                            synchronized (mMirrorText) {
                                                                mMirrorText.append(content);
                                                                if (mMirrorText.length() > 200000) {
                                                                    mMirrorText.delete(0, mMirrorText.length() - 200000);
                                                                }
                                                            }
                                                            updateMirrorPreview();
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        // Evento non chunk (done, error, ...): porta il run.
                                        org.json.JSONObject run = j.optJSONObject("run");
                                        if (run != null) {
                                            String status = run.optString("status", "");
                                            if (status.equals("completed") || status.equals("failed")
                                                    || status.equals("cancelled") || status.equals("cancelling")) {
                                                App.log("MIRROR: run " + runId + " terminale (" + status + ")");
                                                mMirrorStop = true;
                                                mMirrorRunId = null;
                                            }
                                        }
                                    }
                                } catch (Exception e) {
                                    // Frame malformata: ignoro
                                }
                            }
                            // Righe keep-alive (" : keep-alive ...") e vuote: niente.
                        }
                    } catch (Exception e) {
                        failed = true;
                        if (!mMirrorStop) App.log("MIRROR: SSE chiuso (" + e.getMessage() + ")");
                    } finally {
                        if (conn != null) {
                            try { conn.disconnect(); } catch (Exception e) {
                            }
                        }
                    }
                    if (mMirrorStop || !runId.equals(mMirrorRunId)) return;
                    if (!failed) {
                        // Chiusura pulita: il backend chiude lo stream solo
                        // quando il run e' terminale (o l'id non esiste piu'):
                        // segno la fine; il poller fa resync e notifica.
                        App.log("MIRROR: stream terminato, run chiuso");
                        mMirrorStop = true;
                        mMirrorRunId = null;
                        return;
                    }
                    // Caduta della connessione: riprovo dall'ultimo cursore.
                    try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
                }
                App.log("MIRROR: thread SSE chiuso (" + runId + ")");
            }
        }, "mirror-sse");
        t.start();
        mMirrorThread = t;
    }

    // v2.7: aggiorna la riga sotto del banner con la preview del testo
    // generato dal run esterno (ultimi ~200 caratteri, una sola riga).
    // Chiamata dal thread SSE, throttata a 400 ms; il banner viene
    // reiniettato a ogni tick da setGenBanner, che legge mMirrorText
    // direttamente, quindi la preview non si perde al re-render.
    private void updateMirrorPreview() {
        long now = System.currentTimeMillis();
        if (now - mLastMirrorUiMs < 400) return;
        mLastMirrorUiMs = now;
        final String preview;
        synchronized (mMirrorText) {
            int len = mMirrorText.length();
            if (len == 0) return;
            preview = mMirrorText.substring(len > 200 ? len - 200 : 0, len)
                    .replace("\n", " ").replace("\r", " ");
        }
        final String js = "(function(){"
                + "var b=document.getElementById('unsloth-gen-banner');"
                + "if(!b)return;"
                + "var s=b.querySelector('.unsloth-gen-sub');"
                + "if(s)s.textContent=" + jsEsc("'" + preview + "'") + ";"
                + "})();";
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    webView.evaluateJavascript(js, null);
                } catch (Exception e) {
                    App.log("MIRROR: preview errore " + e.getMessage());
                }
            }
        });
    }

    // v2.7: finche' il run esterno e' attivo, nasconde il box errore
    // "interrupted" della SPA (con il Retry inutile, che darebbe 409).
    // Stessa tecnica di iniezione del banner: uno stile iniettato una
    // volta, una classe su body che il poller toglie/mette a ogni tick
    // (idempotente). A run finito la classe viene rimossa e il resync
    // ricarica la pagina, quindi la pagina torna pulita.
    private void hideRetryBox(final boolean hide) {
        try {
            String js = "(function(){"
                    + "if(!window.__unslothRetryStyle){"
                    + "var st=document.createElement('style');"
                    + "st.id='unsloth-retry-hide-style';"
                    + "st.textContent='body.unsloth-mirror .aui-message-error-root{display:none !important}';"
                    + "document.head.appendChild(st);window.__unslothRetryStyle=true;}"
                    + "if(document.body)"
                    + (hide ? "document.body.classList.add('unsloth-mirror');"
                             : "document.body.classList.remove('unsloth-mirror');")
                    + "})();";
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            App.log("MIRROR: hideRetryBox errore " + e.getMessage());
        }
    }

    private void showLog() {
        try {
            File f = App.getLogFile();
            if (f == null || !f.exists()) {
                logText.setText(getString(R.string.no_log_yet));
            } else {
                FileReader fr = new FileReader(f);
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                int n;
                while ((n = fr.read(buf)) != -1) sb.append(buf, 0, n);
                fr.close();
                logText.setText(sb.length() == 0 ? getString(R.string.no_log_yet) : sb.toString());
            }
            webView.setVisibility(View.GONE);
            creditsPanel.setVisibility(View.GONE);
            optionsPanel.setVisibility(View.GONE);
            errorPanel.setVisibility(View.GONE);
            logPanel.setVisibility(View.VISIBLE);
            updateBar();
        } catch (Exception e) {
            App.log("showLog failed: " + e.getMessage());
        }
    }

    // v3.3: salva crash.log nella cartella Downloads del telefono, senza
    // il chooser ACTION_SEND della versione precedente (che dava un file
    // vuoto perche' leggeva il file mentre il logging poteva scrivere).
    // Prima sospende il logging (App.logEnabled = false, memorizza lo
    // stato precedente), legge il file, lo copia in Downloads, ripristina
    // il logging e mostra un Toast. Su API 29+ scrive via MediaStore
    // (niente permessi speciali); su API 24-28 scrive il path pubblico
    // legacy (puo' fallire senza WRITE_EXTERNAL_STORAGE: il Toast lo dice).
    private void saveLogToDownloads() {
        File f = App.getLogFile();
        if (f == null || !f.exists()) {
            Toast.makeText(this, getString(R.string.no_log_yet), Toast.LENGTH_LONG).show();
            return;
        }
        boolean wasEnabled = App.logEnabled;
        App.logEnabled = false;
        boolean ok = false;
        String msg = null;
        String fileName = null;
        try {
            fileName = "Unsloth-log-" +
                    new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.getDefault())
                            .format(new java.util.Date()) + ".log";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues vals = new ContentValues();
                vals.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                vals.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                vals.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                vals.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, vals);
                if (uri == null) throw new IOException("inserimento MediaStore fallito");
                try (OutputStream out = getContentResolver().openOutputStream(uri);
                     InputStream in = new FileInputStream(f)) {
                    if (out == null) throw new IOException("apertura dello stream fallita");
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, done, null, null);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) throw new IOException("cartella Download non disponibile");
                File out = new File(dir, fileName);
                try (InputStream in = new FileInputStream(f);
                     OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
            }
            ok = true;
        } catch (Exception e) {
            msg = e.getMessage();
            ok = false;
        } finally {
            App.logEnabled = wasEnabled;
        }
        if (ok) {
            App.log("LOG SAVED: " + (fileName == null ? "?" : fileName));
            Toast.makeText(this, getString(R.string.log_saved), Toast.LENGTH_LONG).show();
        } else {
            App.log("LOG SAVED FAILED: " + msg);
            Toast.makeText(this, getString(R.string.download_error, msg == null ? "unknown" : msg),
                    Toast.LENGTH_LONG).show();
        }
    }

    // v2.9: svuota crash.log. Truncatura (non delete): il crash handler
    // riapre il file in append a ogni riga, cosi l'inode resta valido e il
    // successivo App.log/crash ricrea le righe da zero. La conferma dello
    // svuotamento e' un toast (nessuna riga di marca nel file).
    private void clearLog() {
        try {
            File f = App.getLogFile();
            if (f == null || !f.exists()) {
                Toast.makeText(this, getString(R.string.no_log_yet), Toast.LENGTH_LONG).show();
                return;
            }
            java.io.FileWriter fw = new java.io.FileWriter(f, false);
            fw.close();
            Toast.makeText(this, getString(R.string.log_cleared), Toast.LENGTH_LONG).show();
            // Ricarica il pannello solo se e' aperto: da Options resto dove sono.
            if (logPanel.getVisibility() == View.VISIBLE) showLog();
        } catch (Exception e) {
            App.log("CLEAR LOG FAILED: " + e.getMessage());
        }
    }

    // v2: interroga l'API pubblica GitHub (releases/latest) e restituisce la
    // release più recente di APP_VERSION con asset Unsloth.apk (o error=true).
    // Senza token (repo pubblico); senza rete o su errore torna error=true. Il
    // pref update_api_base permette di puntare il check a un altro endpoint
    // (usato nel collaudo emulatore).
    private static class UpdateCheckResult {
        String version = "";   // nuova versione, se c'è
        String apkUrl = null;  // URL asset, se c'è
        boolean error = false;
    }

    private UpdateCheckResult fetchLatestRelease() {
        UpdateCheckResult r = new UpdateCheckResult();
        try {
            String base = getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString("update_api_base",
                            "https://api.github.com/repos/simplewebit/unsloth-android");
            HttpURLConnection conn = (HttpURLConnection) new URL(base + "/releases/latest").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "unsloth-android-" + APP_VERSION);
            int code = conn.getResponseCode();
            if (code != 200) {
                App.log("UPDATE-CHECK: HTTP " + code + ", salto");
                r.error = true;
                return r;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            String json = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            JSONObject rel = new JSONObject(json);
            String tag = rel.optString("tag_name", "");
            String ver = tag.startsWith("v") ? tag.substring(1) : tag;
            if (ver.isEmpty() || !isVersionNewer(ver, APP_VERSION)) {
                App.log("UPDATE-CHECK: ultima release " + tag + ", niente da fare");
                return r;
            }
            String apkUrl = null;
            JSONArray assets = rel.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if ("Unsloth.apk".equals(a.optString("name"))) {
                        apkUrl = a.optString("browser_download_url");
                        break;
                    }
                }
            }
            if (apkUrl == null || apkUrl.isEmpty()) {
                App.log("UPDATE-CHECK: release " + tag + " senza asset Unsloth.apk, salto");
                r.error = true;
                return r;
            }
            r.version = ver;
            r.apkUrl = apkUrl;
        } catch (Exception e) {
            App.log("UPDATE-CHECK FAILED: " + e.getMessage());
            r.error = true;
        }
        return r;
    }

    // v2: all'avvio (cold start): se c'è una release più recente mostra il
    // banner in-app.
    private void checkForNewVersion() {
        if (mUpdateChecking) return;
        mUpdateChecking = true;
        new Thread(() -> {
            try {
                UpdateCheckResult r = fetchLatestRelease();
                if (!r.error && r.apkUrl != null) {
                    mUpdateApkUrl = r.apkUrl;
                    mUpdateAvailable = true;
                    runOnUiThread(() -> {
                        updateText.setText(getString(R.string.update_available, r.version));
                        updateBar();
                    });
                    App.log("UPDATE-CHECK: nuova versione " + r.version + ", banner mostrato");
                }
            } finally {
                mUpdateChecking = false;
            }
        }).start();
    }

    // v2: pulsante "Controlla aggiornamenti" nella pagina Credits: check
    // manuale e, se c'è una release più recente, avvia subito download +
    // installazione. Il risultato si vede in update_status.
    private void manualUpdateCheck() {
        if (mUpdateChecking) return;
        mUpdateChecking = true;
        runOnUiThread(() -> {
            updateStatus.setTextColor(getResources().getColor(R.color.text_muted));
            updateStatus.setText(getString(R.string.update_checking));
            btnCheckUpdates.setEnabled(false);
        });
        new Thread(() -> {
            try {
                UpdateCheckResult r = fetchLatestRelease();
                runOnUiThread(() -> {
                    if (r.error) {
                        updateStatus.setTextColor(getResources().getColor(R.color.status_error));
                        updateStatus.setText(getString(R.string.update_check_failed));
                    } else if (r.apkUrl != null) {
                        mUpdateApkUrl = r.apkUrl;
                        updateStatus.setTextColor(getResources().getColor(R.color.status_ok));
                        updateStatus.setText(getString(R.string.update_available, r.version));
                        App.log("UPDATE-MANUAL: nuova versione " + r.version + ", avvio aggiornamento");
                        downloadAndInstall(r.apkUrl);
                    } else {
                        updateStatus.setTextColor(getResources().getColor(R.color.status_ok));
                        updateStatus.setText(getString(R.string.update_up_to_date));
                        App.log("UPDATE-MANUAL: sei aggiornato");
                    }
                });
            } finally {
                mUpdateChecking = false;
                runOnUiThread(() -> btnCheckUpdates.setEnabled(true));
            }
        }).start();
    }

    // Confronto numerico di versioni dotate ("2.1" > "2.0" > "1.8").
    private static boolean isVersionNewer(String a, String b) {
        int[] va = parseVersion(a);
        int[] vb = parseVersion(b);
        int len = Math.max(va.length, vb.length);
        for (int i = 0; i < len; i++) {
            int x = i < va.length ? va[i] : 0;
            int y = i < vb.length ? vb[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int[] parseVersion(String s) {
        String[] p = s.split("\\.");
        int[] out = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            try {
                out[i] = Integer.parseInt(p[i].trim());
            } catch (Exception e) {
                out[i] = 0;
            }
        }
        return out;
    }

    // v2: tap sul banner -> (se serve) permesso "installa app sconosciute",
    // poi download nativo dell'APK in getFilesDir()/update/ e intento di
    // installazione.
    private void startUpdate() {
        if (mUpdateApkUrl == null || mUpdateApkUrl.isEmpty()) return;
        // REQUEST_INSTALL_PACKAGES e' un tipo protetto: requestPermissions non
        // mostra alcun dialogo e torna DENIED subito (Android 11+). Il permesso
        // si concede tramite PackageInstaller quando parte l'intento di
        // installazione, quindi qui si va dritti al download.
        downloadAndInstall(mUpdateApkUrl);
    }

    private void downloadAndInstall(final String url) {
        if (mUpdateDownloading) return;
        mUpdateDownloading = true;
        runOnUiThread(() -> Toast.makeText(this, getString(R.string.update_downloading), Toast.LENGTH_LONG).show());
        new Thread(() -> {
            File out = null;
            try {
                File dir = new File(getFilesDir(), "update");
                if (!dir.exists() && !dir.mkdirs()) throw new IOException("crea cartella update");
                out = new File(dir, "Unsloth.apk");
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "unsloth-android-" + APP_VERSION);
                int code = conn.getResponseCode();
                if (code != 200) throw new IOException("HTTP " + code);
                InputStream in = conn.getInputStream();
                FileOutputStream fos = new FileOutputStream(out);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                fos.close();
                in.close();
                App.log("UPDATE: APK scaricato, " + out.length() + " byte");
                final File downloaded = out;
                runOnUiThread(() -> installApk(downloaded));
            } catch (Exception e) {
                App.log("UPDATE DOWNLOAD FAILED: " + e.getMessage());
                if (out != null) out.delete();
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.update_error, msg), Toast.LENGTH_LONG).show());
            } finally {
                mUpdateDownloading = false;
            }
        }).start();
    }

    // Intent di installazione: FileProvider (gia' nel manifest) + ACTION_VIEW
    // con tipo application/vnd.android.package-archive.
    private void installApk(File f) {
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    this, "it.mattia.unsloth.fileprovider", f);
            Intent inst = new Intent(Intent.ACTION_VIEW);
            inst.setDataAndType(uri, "application/vnd.android.package-archive");
            inst.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            App.log("UPDATE: intento installazione " + uri);
            startActivity(inst);
        } catch (Exception e) {
            App.log("UPDATE INSTALL FAILED: " + e.getMessage());
            Toast.makeText(this, getString(R.string.update_error, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Inietta un listener di click (fase capture) che intercetta gli anchor
     * con href blob: prima che Studio revochi l'objectURL: salva il Blob in
     * window.__unslothBlob e avvisa il bridge Java.
     */
    private void injectBlobInterceptor() {
        String js = "(function() {" +
                "if (window.__unslothHooked) return; window.__unslothHooked = true;" +
                "document.addEventListener('click', function(ev) {" +
                "var t = ev.target; while (t && t.tagName !== 'A') t = t.parentElement;" +
                "if (!t || !t.href || t.href.indexOf('blob:') !== 0) return;" +
                "ev.preventDefault(); ev.stopPropagation();" +
                "var name = t.download || ('download_' + Date.now() + '.bin');" +
                "fetch(t.href).then(function(r){ return r.blob(); }).then(function(b) {" +
                "b.arrayBuffer().then(function(ab) {" +
                "window.__unslothBlobBuf = new Uint8Array(ab);" +
                "UnslothBridge.startBlobDownload(name, ab.byteLength);" +
                "}).catch(function(e){ UnslothBridge.blobError(String(e)); });" +
                "}).catch(function(e){ UnslothBridge.blobError(String(e)); });" +
                "}, true);" +
                "})()";
        webView.evaluateJavascript(js, null);
    }

    class JsBridge {
        @JavascriptInterface
        public void startBlobDownload(String name, long size) {
            App.log("startBlobDownload: name=" + name + " size=" + size);
            runOnUiThread(() -> startBlobChunks(name, size));
        }

        @JavascriptInterface
        public void blobChunkResult(String b64) {
            runOnUiThread(() -> handleBlobChunk(b64));
        }

        @JavascriptInterface
        public void blobFetched(long size) {
            App.log("blobFetched: size=" + size);
            runOnUiThread(() -> {
                if (mBlobPendingName == null) return;
                String n = mBlobPendingName;
                mBlobPendingName = null;
                startBlobChunks(n, size);
            });
        }

        @JavascriptInterface
        public void blobError(String msg) {
            App.log("Blob download error: " + msg);
            runOnUiThread(() ->
                    Toast.makeText(MainActivity.this, getString(R.string.download_error, msg), Toast.LENGTH_LONG).show());
        }

        @JavascriptInterface
        public void appLog(String msg) {
            App.log(msg);
        }

        @JavascriptInterface
        public void reportUrl(String url) {
            App.log("URL: " + url);
            if (url != null && url.contains("thread=")) {
                int i = url.indexOf("thread=") + 7;
                int j = url.indexOf('&', i);
                String id = j > 0 ? url.substring(i, j) : url.substring(i);
                try {
                    id = java.net.URLDecoder.decode(id, "UTF-8");
                } catch (Exception ignored) {
                }
                mLastThread = id;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString("last_thread", id).apply();
            }
            // Navigazione SPA (pushState/replaceState) senza onPageFinished:
            // e' il caso del post-login di Studio. Salvo i token freschi nei
            // prefs e, se non ho ancora aperto il thread vivo, lo apro
            // (una volta per connessione).
            // Il bridge JS chiama reportUrl da un thread di background;
            // evaluateJavascript e i suoi callback scattano solo sul thread
            // UI (stesso motivo del flusso blob: startBlobDownload ->
            // runOnUiThread). Da li i token non venivano mai letti.
            if (url != null) {
                final String u = url;
                runOnUiThread(() -> {
                    mPageUrl = u;
                    App.log("REPORT-URL: sync su thread UI");
                    syncTokensFromPage();
                    // Banner in-app: se la SPA mi porta nella chat del thread,
                    // il banner sparisce.
                    if (!mResponseBannerThreadId.isEmpty() && mResponseBannerThreadId.equals(currentThreadId())) {
                        dismissResponseReadyBanner();
                    }
                    if (!mApprovalBannerThreadId.isEmpty() && mApprovalBannerThreadId.equals(currentThreadId())) {
                        dismissApprovalBanner();
                    }
                    if (!mLiveOpened && u.contains("chat") && !u.contains("/login")) {
                        healAndOpenLive();
                    }
                    if (u.contains("/login")) {
                        // Re-login: la prossima chat va riaperta dal thread vivo.
                        mLiveOpened = false;
                    }
                });
            }
        }

        // v2.5: l'SPA non mette l'id della chat nuova nell'URL (resta
        // ?new=<nonce>), quindi il hook su fetch nel bridge manda qui l'id
        // letto dalla risposta di POST /api/chat/threads: cosi "Torna alla
        // chat" riprende la chat nuova come ultima chat attiva.
        @JavascriptInterface
        // v3.8.2: il bridge passa anche il nonce `new=` dell'URL (Studio tiene
        // l'URL su ?new=<nonce> e l'id del thread non ci finisce mai): la
        // coppia nonce->thread serve al banner per riconoscere la stessa chat.
        public void reportNewThread(String id, String newId) {
            if (id == null || id.isEmpty()) return;
            App.log("NEW-THREAD: " + id);
            mLastThread = id;
            if (newId != null && !newId.isEmpty()) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString("last_thread", id)
                        .putString("newchat_uuid", newId)
                        .putString("newchat_tid", id).apply();
            } else {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                        .putString("last_thread", id).apply();
            }
        }
    }

    private void injectUrlReporter() {
        String js = "(function(){" +
                "if (window.__unslothUrl) return;" +
                "window.__unslothUrl = true;" +
                "var rp = function(){" +
                "  try { UnslothBridge.reportUrl(location.href); } catch(e){}" +
                "  try {" +
                "    var p = location.pathname + location.search + location.hash;" +
                "    if (p.indexOf('/chat') >= 0) {" +
                "      window.__userComposerFocus = false;" +
                "      window.__lastTapTarget = null;" +
                "      window.__lastTap = 0;" +
                "    }" +
                "  } catch(e){}" +
                "};" +
                "window.__userComposerFocus = false;" +
                "window.__lastTap = 0;" +
                "window.__lastTapTarget = null;" +
                "document.addEventListener('pointerdown', function(e2){" +
                "  try {" +
                "    var t = e2.target;" +
                "    if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || (t.getAttribute && t.getAttribute('contenteditable') && t.getAttribute('contenteditable') !== 'false'))) {" +
                "      window.__userComposerFocus = true;" +
                "      window.__lastTap = Date.now();" +
                "      window.__lastTapTarget = t;" +
                "    } else {" +
                "      window.__userComposerFocus = false;" +
                "      window.__lastTap = Date.now();" +
                "      window.__lastTapTarget = t;" +
                "    }" +
                "  } catch(e3) {}" +
                "}, true);" +
                "document.addEventListener('focusin', function(e){" +
                "  try {" +
                "    var t = e.target;" +
                "    if (!t) return;" +
                "    var tag = t.tagName;" +
                "    var ce = t.getAttribute && t.getAttribute('contenteditable');" +
                "    var isComposer = tag === 'INPUT' || tag === 'TEXTAREA' || (ce && ce !== 'false');" +
                "    if (!isComposer) return;" +
                "    if (window.__userComposerFocus) return;" +
                "    if (window.__lastTapTarget === t && (Date.now() - window.__lastTap) < 1500) {" +
                "      window.__userComposerFocus = true;" +
                "      return;" +
                "    }" +
                "    try { t.blur(); } catch(e2) {}" +
                "  } catch(e3) {}" +
                "}, true);" +
                "var op = history.pushState, orp = history.replaceState;" +
                "history.pushState = function(){ var r = op.apply(this, arguments); rp(); return r; };" +
                "history.replaceState = function(){ var r = orp.apply(this, arguments); rp(); return r; };" +
                "window.addEventListener('popstate', rp);" +
                // v2.5: l'SPA crea la chat nuova con POST /api/chat/threads e
                // l'URL resta ?new=<nonce> (l'id del thread non finisce mai
                // nell'URL). Hook su fetch: se la POST va a buon fine, leggo
                // l'id dalla risposta e lo passo al bridge, cosi mLastThread
                // segue la chat nuova anche senza ?thread= nell'URL.
                "var of = window.fetch;" +
                "if (typeof of === 'function') {" +
                "  window.fetch = function(u, o) {" +
                "    try {" +
                "      var s = typeof u === 'string' ? u : (u && u.url) || '';" +
                "      var q = s.indexOf('?');" +
                "      if (q >= 0) s = s.substring(0, q);" +
                "      var m = o && typeof o.method === 'string' ? o.method.toUpperCase() : 'GET';" +
                "      if (m === 'POST' && s.length >= 17 && s.substring(s.length - 17) === '/api/chat/threads') {" +
                "        var p = of.apply(this, arguments);" +
                "        p.then(function(r) {" +
                "          if (r && r.ok) {" +
                "            r.clone().json().then(function(d) {" +
                "              if (d && typeof d.id === 'string') {" +
                "                var mn = location.search.match(/[?&]new=([^&]+)/);" +
                "                var nn = mn ? decodeURIComponent(mn[1]) : '';" +
                "                try { UnslothBridge.reportNewThread(d.id, nn); } catch(e) {}" +
                "              }" +
                "            }).catch(function() {});" +
                "          }" +
                "        }).catch(function() {});" +
                "        return p;" +
                "      }" +
                "    } catch(e) {}" +
                "    return of.apply(this, arguments);" +
                "  };" +
                "}" +
                "})();";
        webView.evaluateJavascript(js, null);
    }

    // v3.0: applica l'aspetto scelto nelle opzioni alla pagina Studio:
    // tema (localStorage.theme) e palette (localStorage.palette). L'SPA li
    // legge in theme-boot.js al primo paint (classi dark/light e
    // data-palette su <html>); "system" fa seguire il telefono
    // (prefers-color-scheme del WebView). Qui sotto applico anche subito il
    // data-palette all'html aperto: il CSS usa selettori html[data-palette]
    // e la pagina si ricolora a caldo senza reload. Si reinietta a ogni
    // navigazione: clearCache(true) (refresh/Home) puo' azzerare il
    // localStorage del WebView.
    private void injectAppearanceJs() {
        if (webView == null) return;
        String t = (mTheme == null) ? "system" : mTheme;
        String p = (mPalette == null) ? "standard" : mPalette;
        // Le variabili vanno dichiarate come locali nel JS iniettato: un
        // identificatore nudo (p) fallisce con ReferenceError nel realm
        // post-commit, dove non esiste alcun globale p (errore inghiottito
        // dal catch, pagina mai ricolorata a caldo).
        String js = "(function(){" +
                "var t = '" + t + "';" +
                "var p = '" + p + "';" +
                "try {" +
                "  localStorage.setItem('theme', t);" +
                "  localStorage.setItem('palette', p);" +
                "  var r = document.documentElement;" +
                "  if (r) {" +
                "    if (p === 'standard') {" +
                "      r.removeAttribute('data-palette');" +
                "    } else {" +
                "      r.setAttribute('data-palette', p);" +
                "    }" +
                "    /* v3.7: applica anche dark/light + colorScheme -" +
                "       theme-boot.js li scrive solo al primo paint, quindi" +
                "       dopo un reload (cache azzerata) la pagina restava in" +
                "       tema di sistema anche con l'utente in Chiaro. */" +
                "    var dark = t === 'dark' ||" +
                "        (t !== 'light' && window.matchMedia('(prefers-color-scheme: dark)').matches);" +
                "    r.classList.toggle('dark', dark);" +
                "    r.classList.toggle('light', !dark);" +
                "    r.style.colorScheme = dark ? 'dark' : 'light';" +
                "  }" +
                "  UnslothBridge.appLog('THEME: ' + t + ' PALETTE: ' + p);" +
                "} catch(e) {" +
                "  try { UnslothBridge.appLog('INJECT ERRORE: ' + (e && e.message)); } catch(e2) {}" +
                "}" +
                "})()";
        webView.evaluateJavascript(js, null);
    }

    // Nasconde il toast "Model loaded with a warning" (toast sonner con
    // id logico model-load-warning) che l'SPA mostra a ogni load di modello
    // con memory_warning. L'elemento <li data-sonner-toast> nel DOM non
    // porta l'id (verificato nel bundle dist), quindi non basta un
    // selettore CSS puro: inietto un observer che riconosce il toast dal
    // testo del titolo e lo tiene display:none (inline !important,
    // riapplicato a ogni re-render di React che tocca style/class).
    private void injectWarningHider() {
        // L'observer va su document.documentElement, che esiste in
        // qualsiasi momento: niente attesa di readyState (in pratica
        // non si raggiungeva mai, il self-test tornava sempre
        // no-result). Se il documento viene sostituito l'observer
        // muore, ma reinietto su onPageStarted/onPageCommitVisible/
        // onPageFinished e la guardia window.__unslothToastGuard evita
        // i doppi nel stesso documento.
        // Attenzione: a onPageStarted/onPageCommitVisible il documento
        // esiste ma non ha ancora la radice <html>
        // (document.documentElement e' null): observe() getta
        // "parameter 1 is not of type 'Node'". La guardia
        // __unslothToastGuard si mette solo quando l'observer viene
        // installato davvero; se la radice non c'e' la reiniezione a
        // onPageFinished (documento completo) installa l'observer.
        String js = "(function(){" +
                "if (window.__unslothToastGuard) return 'guard';" +
                "try {" +
                "  UnslothBridge.appLog('TOAST-HIDER: probe ' + document.readyState + ' | ' + location.href.slice(0, 80));" +
                "var T = 'loaded with a warning';" +
                "function isTarget(el){" +
                "  if (!el || el.nodeType !== 1 || !el.querySelector) return false;" +
                "  var t = el.querySelector('[data-title]');" +
                "  return !!(t && t.textContent.toLowerCase().indexOf(T) !== -1);" +
                "}" +
                "function hide(el){" +
                "  el.style.setProperty('display', 'none', 'important');" +
                "  try { UnslothBridge.appLog('TOAST-HIDER: toast nascosto (display:none)'); } catch(e) {}" +
                "}" +
                "function scan(){" +
                "  var its = document.querySelectorAll('li[data-sonner-toast]');" +
                "  for (var i = 0; i < its.length; i++) if (isTarget(its[i])) hide(its[i]);" +
                "}" +
                "if (!document.documentElement) return;" +
                "new MutationObserver(function(ms){" +
                "  for (var i = 0; i < ms.length; i++) {" +
                "    var m = ms[i];" +
                "    if (m.type === 'childList') {" +
                "      var ns = m.addedNodes;" +
                "      for (var j = 0; j < ns.length; j++) {" +
                "        var el = ns[j];" +
                "        if (!el || el.nodeType !== 1) continue;" +
                "        if (el.matches && el.matches('li[data-sonner-toast]')) {" +
                "          if (isTarget(el)) hide(el);" +
                "        } else if (el.querySelectorAll) {" +
                "          var its = el.querySelectorAll('li[data-sonner-toast]');" +
                "          for (var k = 0; k < its.length; k++) if (isTarget(its[k])) hide(its[k]);" +
                "        }" +
                "      }" +
                "    } else if (m.type === 'attributes' && m.target && m.target.nodeType === 1" +
                "      && m.target.matches && m.target.matches('li[data-sonner-toast]')) {" +
                "      if (isTarget(m.target)) hide(m.target);" +
                "    }" +
                "  }" +
                "}).observe(document.documentElement, {childList: true, subtree: true," +
                "  attributes: true, attributeFilter: ['style', 'class']});" +
                "window.__unslothToastGuard = true;" +
                "scan();" +
                // Self-test sincrone: creo un toast finto con la stessa
                // struttura che genera sonner, lo passo a scan(), leggo
                // display e lo tolgo. Il risultato ('mo-ok | display=...')
                // resta in window.__hiderSelfTestResult: lo leggo in Java
                // dopo 3 s. Se il blocco getta un'eccezione, lo loggo
                // con il messaggio e metto 'errore: ...' nel result.
                // timer-ok verifica che i setTimeout JS scattino.
                "var fake = document.createElement('li');" +
                "fake.setAttribute('data-sonner-toast', '');" +
                "var dt = document.createElement('div');" +
                "dt.setAttribute('data-title', '');" +
                "dt.textContent = 'Model loaded with a warning';" +
                "fake.appendChild(dt);" +
                "document.documentElement.appendChild(fake);" +
                "scan();" +
                "var d = '';" +
                "try { d = getComputedStyle(fake).display; } catch(e) { d = 'err'; }" +
                "if (fake.parentNode) fake.parentNode.removeChild(fake);" +
                "try { window.__hiderSelfTestResult = 'mo-ok | display=' + d; } catch(e) {}" +
                "try { UnslothBridge.appLog('TOAST-HIDER: self-test ok display=' + d); } catch(e) {}" +
                "setTimeout(function(){" +
                "  try { UnslothBridge.appLog('TOAST-HIDER: timer-ok'); } catch(e) {}" +
                "}, 200);" +
                "} catch(e) {" +
                "  try { window.__hiderSelfTestResult = 'errore: ' + (e && e.message); } catch(e2) {}" +
                "  try { UnslothBridge.appLog('TOAST-HIDER: ERRORE ' + (e && e.message)); } catch(e2) {}" +
                "}" +
                "})();";
        webView.evaluateJavascript(js, value -> {
            if (value != null) App.log("TOAST-HIDER: iniettato (" + value + ")");
        });
        // Poll dopo 3 s: se la pagina e' ancora viva leggo l'esito del
        // self-test dalla window var e lo loggo (doppia sicurezza rispetto
        // al log da JS, che potrebbe andare perso con un ricaricamento).
        new android.os.Handler(getMainLooper()).postDelayed(() ->
                webView.evaluateJavascript(
                        "window.__hiderSelfTestResult || 'no-result (pagina ricaricata?)'",
                        value -> App.log("TOAST-HIDER: self-test result=" + value)),
                3000);
    }

    // v3.5.1: forza il picker delle versioni di una risposta a mostrare
    // la versione finale (la piu' recente) ogni volta che ne appare una
    // nuova (nuova versione di un prompt rigenerato, o apertura del thread).
    // La SPA mostra 'i/n' (indice corrente / totale) e i tasti Prev/Next
    // sono disabilitati durante un run. Un intervallo ogni 700 ms rileva
    // le versioni nuove dal counter; una volta raggiunta la versione
    // finale, Mattia puo' navigare liberamente e il forcing si ferma.
    // La guardia window.__unslothBranchGuard evita i doppi nel documento.
    private void injectBranchLatestJs() {
        try {
            String js = "(function(){" +
                    "if (window.__unslothBranchGuard) return 'guard';" +
                    "try {" +
                    "if (!document.documentElement) return;" +
                    "try { UnslothBridge.appLog('BRANCH-LATEST: installato su ' + location.href.slice(0, 80)); } catch (e) {}" +
                    "var weak = new WeakMap();" +
                    "function scan() {" +
                    "  var roots = document.querySelectorAll('.aui-branch-picker-root');" +
                    "  for (var i = 0; i < roots.length; i++) {" +
                    "    var root = roots[i];" +
                    "    var st = root.querySelector('.aui-branch-picker-state');" +
                    "    var txt = st ? st.textContent.trim() : '';" +
                    "    var parts = txt.split('/');" +
                    "    var cur = parseInt(parts[0], 10);" +
                    "    var total = parseInt(parts[1], 10);" +
                    "    if (isNaN(cur) || isNaN(total) || total <= 1) continue;" +
                    "    var s = weak.get(root);" +
                    "    if (!s) {" +
                    "      s = {n: total, force: true, clicks: 0};" +
                    "      weak.set(root, s);" +
                    "    } else if (total > s.n) {" +
                    "      s.n = total;" +
                    "      s.force = true;" +
                    "      s.clicks = 0;" +
                    "      weak.set(root, s);" +
                    "    }" +
                    "    if (!s.force) continue;" +
                    "    if (cur >= total) { s.force = false; weak.set(root, s); continue; }" +
                    "    var btn = null;" +
                    "    var btns = root.querySelectorAll('button');" +
                    "    for (var j = 0; j < btns.length; j++) {" +
                    "      if (btns[j].getAttribute('aria-label') === 'Next') { btn = btns[j]; break; }" +
                    "    }" +
                    "    if (btn && !btn.disabled && s.clicks < 12) {" +
                    "      btn.click();" +
                    "      s.clicks++;" +
                    "      weak.set(root, s);" +
                    "    }" +
                    "  }" +
                    "}" +
                    "var timer = setInterval(scan, 700);" +
                    "window.__unslothBranchGuard = true;" +
                    "window.__unslothBranchTimer = timer;" +
                    "scan();" +
                    "} catch (e) {" +
                    "  try { UnslothBridge.appLog('BRANCH-LATEST: errore ' + e.message); } catch (err) {}" +
                    "}" +
                    "})();";
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            App.log("BRANCH-LATEST errore: " + e.getMessage());
        }
    }

    private String nameFromDisposition(String disp) {
        if (disp == null) return null;
        Matcher m = Pattern.compile("filename\\*?=\"([^\"]+)\"").matcher(disp);
        if (m.find()) return m.group(1);
        m = Pattern.compile("filename=([^;]+)").matcher(disp);
        if (m.find()) {
            String n = m.group(1).trim();
            if (!n.isEmpty()) return n;
        }
        return null;
    }

    private void startHttpDownload(String url, String contentDisposition, String mimeType) {
        try {
            String title = nameFromDisposition(contentDisposition);
            if (title == null || title.isEmpty()) {
                Uri u = Uri.parse(url);
                String path = u.getLastPathSegment();
                if (path != null && !path.isEmpty()) {
                    title = URLDecoder.decode(path, "UTF-8");
                } else {
                    title = "download.bin";
                }
            }
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
                    .setTitle(title)
                    .setMimeType(mimeType != null ? mimeType : "application/octet-stream")
                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, title)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
            long dlId = dm.enqueue(req);
            mDownloadTitles.put(dlId, title);
            // Persisto il titolo anche su disco: se l'app si riavvia o l'activity viene
            // ricreata, la mappa in memoria è persa ma il receiver lo rilegge da qui.
            getSharedPreferences("downloads", MODE_PRIVATE).edit().putString("dl_" + dlId, title).commit();
            App.log("DownloadManager enqueue: " + title + " (id=" + dlId + ")");
            // Toast sempre (richiesto da Mattia) + notifica se il permesso è concesso
            Toast.makeText(this, getString(R.string.download_started, title), Toast.LENGTH_LONG).show();
            notifyDownload((int) dlId, title, getString(R.string.download_in_progress_notif), true, null);
        } catch (Exception e) {
            App.log("DownloadManager FAILED: " + e.getMessage());
            Toast.makeText(this, getString(R.string.download_error, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    // Id fisso per le notifiche del download blob (un solo blob alla volta)
    private static final int BLOB_NOTIF_ID = 9001;

    /** Notifica di download con il nome file sia nel titolo che nel testo. */
    /** Titolo persistito in SharedPreferences all'enqueue: sopravvive a restart e ricreazione
     *  dell'activity (la mappa mDownloadTitles è solo in memoria). */
    private String downloadTitleFromPrefs(long id) {
        try {
            SharedPreferences prefs = getSharedPreferences("downloads", MODE_PRIVATE);
            String t = prefs.getString("dl_" + id, null);
            if (t != null && !t.isEmpty()) {
                prefs.edit().remove("dl_" + id).commit();
                return t;
            }
        } catch (Exception e) {
            App.log("downloadTitleFromPrefs FAILED: " + e.getMessage());
        }
        return null;
    }

    /** Recupera il titolo del download dal DownloadManager (ripiego di riserva).
     *  La mappa mDownloadTitles è solo in memoria. */
    private String downloadTitleFromManager(long id) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) return null;
            DownloadManager.Query q = new DownloadManager.Query().setFilterById(id);
            android.database.Cursor c = dm.query(q);
            if (c == null) return null;
            try {
                if (c.moveToFirst()) {
                    int idx = c.getColumnIndex(DownloadManager.COLUMN_TITLE);
                    if (idx >= 0) {
                        String t = c.getString(idx);
                        if (t != null && !t.isEmpty()) return t;
                    }
                }
            } finally {
                c.close();
            }
        } catch (Exception e) {
            App.log("downloadTitleFromManager FAILED: " + e.getMessage());
        }
        return null;
    }

    private void notifyDownload(int id, String title, String status, boolean ongoing, PendingIntent contentIntent) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b = new Notification.Builder(this, "downloads")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle(title)
                .setContentText(status + ": " + title)
                .setOngoing(ongoing);
        if (contentIntent != null) b.setContentIntent(contentIntent);
        nm.notify(id, b.build());
    }

    // Autorita' del FileProvider per esporre i file scaricati come content://.
    private static final String FILE_PROVIDER_AUTHORITY = "it.mattia.unsloth.fileprovider";

    /** PendingIntent che apre il file scaricato al tap sulla notifica (ACTION_VIEW). */
    private PendingIntent openFilePendingIntent(Uri uri, String mime) {
        if (uri == null) return null;
        try {
            Uri shareUri = uri;
            // Android 7+ blocca i file:// passati in un Intent tra app: serve un content://.
            if ("file".equalsIgnoreCase(uri.getScheme())) {
                File f = new File(uri.getPath());
                Uri fp = androidx.core.content.FileProvider.getUriForFile(this, FILE_PROVIDER_AUTHORITY, f);
                if (fp != null) shareUri = fp;
                App.log("openFilePendingIntent: file:// -> " + shareUri.toString());
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(shareUri, (mime != null && !mime.isEmpty()) ? mime : "*/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getActivity(this, (int) System.currentTimeMillis(), i, flags);
        } catch (Exception e) {
            App.log("openFilePendingIntent FAILED: " + e.getMessage());
            return null;
        }
    }

    private void startBlobFromUrl(String url, String name, String mimeType) {
        if (mBlobOut != null) {
            Toast.makeText(this, getString(R.string.download_already), Toast.LENGTH_LONG).show();
            return;
        }
        mBlobPendingName = name;
        String js = "(async () => { try { const r = await fetch('" + url + "');"
                + " const b = await r.blob(); const ab = await b.arrayBuffer();"
                + " window.__unslothBlobBuf = new Uint8Array(ab);"
                + " UnslothBridge.blobFetched(ab.byteLength);"
                + " } catch (e) { UnslothBridge.blobError(String(e)); } })()";
        webView.evaluateJavascript(js, null);
    }

    private void startBlobChunks(String name, long size) {
        if (mBlobOut != null) {
            Toast.makeText(this, getString(R.string.download_already), Toast.LENGTH_LONG).show();
            return;
        }
        mBlobName = name;
        mBlobTotal = size;
        mBlobReceived = 0;
        mBlobChunkIndex = 0;
        mBlobChunkCount = (int) ((size + BLOB_CHUNK - 1) / BLOB_CHUNK);
        try {
            android.database.Cursor cur = getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME},
                    null, null, null);
            if (cur != null) {
                while (cur.moveToNext()) {
                    App.log("DB row: " + cur.getString(2) + " @ " + cur.getString(1));
                }
                cur.close();
            }
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            mBlobUri = uri;
            App.log("insert ok: " + uri);
            mBlobOut = getContentResolver().openOutputStream(uri);
            App.log("openOutputStream ok");
            notifyDownload(BLOB_NOTIF_ID, name, getString(R.string.download_in_progress_notif), true, null);
        } catch (Exception e) {
            App.log("MediaStore FAILED: " + e.getMessage());
            Toast.makeText(this, getString(R.string.write_error, e.getMessage()), Toast.LENGTH_LONG).show();
            return;
        }
        nextBlobChunk();
    }

    private void nextBlobChunk() {
        if (mBlobOut == null) return;
        if (mBlobChunkIndex >= mBlobChunkCount) {
            finishBlob();
            return;
        }
        final int i = mBlobChunkIndex;
        // Chunk sincrono sul buffer di byte (window.__unslothBlobBuf):
        // il Blob fetched si svuota dopo pochi ms, i byte no.
        String js = "(function(i) { var d = window.__unslothBlobBuf; if (!d) return 'DEAD';" +
                " var off = i * " + BLOB_CHUNK + "; var end = Math.min(off + " + BLOB_CHUNK + ", d.length);" +
                " var buf = d.subarray(off, end); var s = '';" +
                " for (var j = 0; j < buf.length; j += 32768)" +
                "   s += String.fromCharCode.apply(null, buf.subarray(j, j + 32768));" +
                " return btoa(s); })(i)";
        webView.evaluateJavascript(js, value -> {
            if (mBlobOut == null) return;
            if (value == null || !value.startsWith("\"") || value.equals("\"DEAD\"")) {
                App.log("Blob chunk FAILED at " + i);
                failBlob(getString(R.string.download_interrupted));
                return;
            }
            String v = value.substring(1, value.length() - 1);
            try {
                byte[] data = Base64.getDecoder().decode(v);
                mBlobOut.write(data);
                mBlobReceived += data.length;
            } catch (Exception e) {
                App.log("Blob write FAILED: " + e.getMessage());
                failBlob(getString(R.string.write_error_bare));
                return;
            }
            mBlobChunkIndex++;
            if (mBlobReceived >= mBlobTotal) finishBlob();
            else nextBlobChunk();
        });
    }

    /** Risultato di un chunk blob arrivato dal bridge JS. */
    private void handleBlobChunk(String b64) {
        if (mBlobOut == null) return;
        if (b64 == null || b64.equals("DEAD") || b64.startsWith("ERR:")) {
            App.log("Blob chunk FAILED at " + mBlobChunkIndex + (b64 != null ? ": " + b64 : ""));
            failBlob("Download interrotto");
            return;
        }
        try {
            byte[] data = Base64.getDecoder().decode(b64);
            mBlobOut.write(data);
            mBlobReceived += data.length;
        } catch (Exception e) {
            App.log("Blob write FAILED: " + e.getMessage());
            failBlob("Errore di scrittura");
            return;
        }
        mBlobChunkIndex++;
        if (mBlobReceived >= mBlobTotal) finishBlob();
        else nextBlobChunk();
    }

    private void finishBlob() {
        try {
            if (mBlobOut != null) mBlobOut.close();
        } catch (Exception ignored) {
        }
        mBlobOut = null;
        webView.evaluateJavascript("window.__unslothBlobBuf = null", null);
        App.log("Blob download OK: " + mBlobName + " (" + mBlobReceived + " bytes)");
        Toast.makeText(this, getString(R.string.download_done, mBlobName), Toast.LENGTH_LONG).show();
        notifyDownload(BLOB_NOTIF_ID, mBlobName, getString(R.string.download_done_notif), false, openFilePendingIntent(mBlobUri, "application/octet-stream"));
    }

    private void failBlob(String msg) {
        try {
            if (mBlobOut != null) mBlobOut.close();
        } catch (Exception ignored) {
        }
        mBlobOut = null;
        webView.evaluateJavascript("window.__unslothBlobBuf = null", null);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void hideLog() {
        logPanel.setVisibility(View.GONE);
        if (currentUrl != null) {
            webView.setVisibility(View.VISIBLE);
            updateBar();
        } else {
            openOptions();
        }
    }

    private void openCredits() {
        mErrorActive = false;
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.GONE);
        webView.setVisibility(View.GONE);
        creditsPanel.setVisibility(View.VISIBLE);
        updateBar();
    }

    private void hideCredits() {
        creditsPanel.setVisibility(View.GONE);
        if (currentUrl != null) {
            webView.setVisibility(View.VISIBLE);
            updateBar();
        } else {
            openOptions();
        }
    }

    // v3.0.1: pannello changelog (prima apertura di una versione nuova).
    private void openChangelog() {
        mErrorActive = false;
        errorPanel.setVisibility(View.GONE);
        logPanel.setVisibility(View.GONE);
        optionsPanel.setVisibility(View.GONE);
        webView.setVisibility(View.GONE);
        creditsPanel.setVisibility(View.GONE);
        changelogPanel.setVisibility(View.VISIBLE);
        updateBar();
    }

    private void hideChangelog() {
        changelogPanel.setVisibility(View.GONE);
        if (currentUrl != null) {
            webView.setVisibility(View.VISIBLE);
            updateBar();
        } else {
            openOptions();
        }
    }

    private static final int REQ_FILE_CHOOSER = 42;
    private ValueCallback<Uri[]> mFileCallback;

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_FILE_CHOOSER || mFileCallback == null) return;
        Uri result = null;
        if (resultCode == RESULT_OK && data != null) {
            android.content.ClipData clip = data.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                result = clip.getItemAt(0).getUri();
            } else if (data.getData() != null) {
                result = data.getData();
            }
        }
        App.log("FILE_CHOOSER: risultato " + (result == null ? "annullato" : result.toString()));
        if (result == null) {
            mFileCallback.onReceiveValue(new Uri[0]);
        } else {
            mFileCallback.onReceiveValue(new Uri[]{result});
        }
        mFileCallback = null;
    }

    @Override
    protected void onDestroy() {
        teardownNetworkCallback();
        cancelWiFiWatchdog();
        // v3.0: chiusura: stesso marker di onStop, cosi un eventuale
        // processo morente non viene riavviato dal crash guard.
        sActivityAlive = false;
        writeCrashGuardMarker("closed");
        stopRunPolling();
        // v3.8: l'hook se ne va con l'attivita'.
        GenService.bannerHook = null;
        stopApprovalPolling();
        stopMirror();
        if (mDownloadReceiver != null) {
            unregisterReceiver(mDownloadReceiver);
            mDownloadReceiver = null;
        }
        sWebView = null;
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
