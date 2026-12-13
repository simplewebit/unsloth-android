package it.mattia.unsloth;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;

// Service in primo piano che mantiene la generazione di chat viva anche con
// l'app in background e schermo spento. Fa tre cose:
// 1) tiene aperta una connessione SSE nativa su /chat-runs/<id>/events?after=0:
//    cosi c'e' sempre un client "attento" al run e Studio non lo interrompe
//    quando lo stream della web view muore in background.
// 2) fa polling di /chat-runs/active?threadId=X ogni 5 s: quando runs diventa
//    vuoto la generazione e' finita.
// 3) a fine genera una notifica "Risposta pronta" (toccabile, apre l'app) e
//    si ferma da solo. In caso di 401 rinnova il token via /api/auth/refresh
//    (stesso flusso di KeepAliveService).
public class GenService extends Service {

    // v3.8: hook che MainActivity installa — a run finito il service
    // consegna tid/title anche al banner in-app (unico segnale visibile
    // in primo piano: la notifica id 2 e' soppressa li'). 13/12 22:17:
    // run su thread diverso -> il poll non scatta e non si vede nulla.
    public interface DoneBannerHook {
        void onDone(String threadId, String title, int mode);
    }

    public static volatile DoneBannerHook bannerHook = null;

    // Channel della notifica ongoing "generazione in corso".
    private static final String CHAN = "gen_keepalive";
    // Channel della notifica "risposta pronta": id nuovo a IMPORTANCE_HIGH.
    // L'importance della channel gen_done gia' creata non si alza (si cambia
    // solo verso il basso, e la cancellazione+ricreazione ripristina lo stato
    // precedente mOriginalImp), quindi id nuovo = channel fresco con la nuova
    // importance. Alta: banner heads-up + suono sopra le altre app.
    private static final String CHAN_DONE = "gen_done_v2";
    // Channel legacy (DEFAULT, pre-v3.4): si cancella a ogni ensure cosi'
    // nei settings resta un solo channel da mostrare.
    private static final String CHAN_DONE_LEGACY = "gen_done";
    // 3.5: Channel della notifica "conferma utente" richiesta dalla
    // chat (tool call in attesa di approvazione): IMPORTANCE_HIGH.
    private static final String CHAN_APPROVAL = "gen_approval_v1";
    private static final long MAX_MS = 2 * 60 * 60 * 1000L;
    private static final long POLL_MS = 5000;
    // Cicli di polling consecutivi falliti prima di arrendersi: non tolleriamo
    // 2 ore di notifica "generazione in corso" che non si controlla (rete giu'
    // / token invalido); tolleriamo qualche errore transitorio (1-2 cicli).
    private static final int MAX_POLL_ERRORS = 12;

    private volatile boolean mHadRun = false;
    private String mHost = "", mToken = "", mThreadId = "";
    // Titolo della chat per le notifiche (letto da /api/chat/threads/<id>).
    private String mThreadTitle = "";
    // v3.1: stati errore/riprova letti dall'evento SSE run.failed.
    // mHadError: il run corrente o precedente e' fallito (solo in questa istanza).
    // mErrorRetried: dopo un errore e' comparso un run nuovo (retry di Studio).
    // mErrTs: errore (set in onRunFailed e persistito in prefs gen_err_ts):
    // il service si riavvia dopo ogni run, quindi senza persistenza il retry
    // non verrebbe mai riconosciuto come "riprova dopo errore".
    private volatile long mErrTs = 0;
    private volatile boolean mHadError = false;
    private volatile boolean mErrorRetried = false;
    private static final long ERR_WINDOW_MS = 10 * 60 * 1000L;

    private volatile boolean mStop = false;
    private Thread mWorker;

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        createChannel();
        mHadError = false;
        mErrorRetried = false;
        // v3.1: riprendo l'errore persistito, se e' ancora recente: il primo
        // run nuovo in questa istanza e' quindi una "riprova dopo errore".
        try {
            long ets = getSharedPreferences("unsloth", MODE_PRIVATE).getLong("gen_err_ts", 0);
            if (ets > 0 && System.currentTimeMillis() - ets < ERR_WINDOW_MS) {
                mErrTs = ets;
            }
        } catch (Exception ignored) {
        }
        // v3.1: sempre una sola notifica: se e' rimasta una "risposta pronta"
        // della generazione precedente (non ancora toccata), la tolgo e
        // resta solo la ongoing "generazione in corso".
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(2);
        } catch (Exception ignored) {
        }
        startForeground(1, buildOngoing());
        App.log("GEN: keep-alive avviato");
        if (mWorker != null && mWorker.isAlive()) {
            return START_STICKY;
        }
        final String host = extraOr(intent, "host", prefsHost());
        final String token0 = extraOr(intent, "token", prefsToken());
        final String threadId = extraOr(intent, "threadId", "");
        if (host.isEmpty() || token0.isEmpty()) {
            App.log("GEN: host o token assente, stop");
            stopSelf();
            return START_NOT_STICKY;
        }
        mStop = false;
        mHadRun = false;
        mHost = host; mToken = token0; mThreadId = threadId;
        mWorker = new Thread(new Runnable() {
            @Override
            public void run() {
                loop(host, threadId);
            }
        });
        mWorker.start();
        return START_STICKY;
    }

    private void loop(final String host, final String threadId) {
        // Legge il titolo della chat per le notifiche (una sola volta; se
        // fallisce resta il testo generico).
        if (threadId != null && !threadId.isEmpty()) {
            try {
                JSONObject t = getJson(host + "/api/chat/threads/"
                        + java.net.URLEncoder.encode(threadId, "UTF-8"));
                mThreadTitle = t.optString("title", "");
                App.log("GEN: titolo thread letto " + (mThreadTitle.isEmpty() ? "(assente)" : mThreadTitle));
            } catch (Exception e) {
                App.log("GEN: titolo non letto (" + e.getMessage() + ")");
            }
        }
        if (!mThreadTitle.isEmpty()) updateOngoing();
        long start = System.currentTimeMillis();
        boolean hadRun = false;
        int emptyStreak = 0;
        int pollErrors = 0;
        String sseRunId = null;
        while (!mStop && System.currentTimeMillis() - start < MAX_MS) {
            try {
                JSONObject active = getJson(host + "/api/inference/chat-runs/active?threadId="
                        + java.net.URLEncoder.encode(threadId, "UTF-8"));
                pollErrors = 0;
                if (active != null) {
                    JSONArray runs = active.optJSONArray("runs");
                    if (runs != null && runs.length() > 0) {
                        hadRun = true;
                        mHadRun = true;
                        emptyStreak = 0;
                        String rid = runs.getJSONObject(0).optString("id", "");
                        if (!rid.equals(sseRunId)) {
                            sseRunId = rid;
                            // v3.1: l'errore appartiene al run precedente: il
                            // run nuovo non e' ancora fallito, cosi' al
                            // completamento la notifica dice "finito dopo
                            // riprova" (mode 1) e non "errore" (mode 2).
                            mHadError = false;
                            if ((mHadError || mErrTs > 0) && !mErrorRetried) {
                                // v3.1: dopo l'errore (questa istanza o la
                                // precedente, persistita) Studio ha riprovato
                                // (run nuovo): la notifica lo dice.
                                mErrorRetried = true;
                                App.log("GEN: retry dopo errore, run nuovo " + rid);
                                try {
                                    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                                    if (nm != null) nm.notify(1, buildOngoing());
                                } catch (Exception ignored) {
                                }
                            }
                            openSse(host, mToken, rid);
                        }
                    } else if (hadRun) {
                        App.log("GEN: run completato, notifica e stop");
                        postDone();
                        mStop = true;
                        break;
                    } else {
                        emptyStreak++;
                        if (emptyStreak >= 3) {
                            App.log("GEN: nessuna generazione attiva, stop");
                            mStop = true;
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                App.log("GEN: polling errore " + e.getMessage());
                pollErrors++;
                if (pollErrors >= MAX_POLL_ERRORS) {
                    App.log("GEN: polling fallito per " + pollErrors + " cicli, stop");
                    mStop = true;
                    break;
                }
            }
            try {
                Thread.sleep(POLL_MS);
            } catch (InterruptedException e) {
                mStop = true;
                break;
            }
        }
        if (!mStop) {
            App.log("GEN: timeout max, stop");
        }
        stopGenAndNotify();
    }

    // Ferma il monitor e cancella la notifica ongoing "generazione in corso":
    // chiamata da tutti i percorsi di uscita del loop. stopForeground(true) +
    // cancel(1) espliciti: la notifica ongoing non deve restare appesa anche
    // se il service si ferma da solo o viene interrotto.
    private void stopGenAndNotify() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(1);
        } catch (Exception ignored) {
        }
        try {
            stopForeground(true);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    // Apre l'SSE nativo in un thread dedicato e lo tiene aperto: e' questo che
    // mantiene il run vivo. Se la connessione muore, al prossimo polling viene
    // riaperta (stesso runId finche' il run esiste).
    private void openSse(final String host, final String token, final String runId) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    java.net.URL u = new java.net.URL(host + "/api/inference/chat-runs/" + runId + "/events?after=0");
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) u.openConnection();
                    c.setRequestMethod("POST");
                    c.setRequestProperty("Authorization", "Bearer " + token);
                    c.setRequestProperty("Accept", "text/event-stream");
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(600000);
                    c.setDoOutput(true);
                    c.getOutputStream().write("{}".getBytes("UTF-8"));
                    int code = c.getResponseCode();
                    App.log("GEN: SSE aperto " + code);
                    if (code != 200) return;
                    java.io.BufferedReader r = new java.io.BufferedReader(
                            new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
                    String line;
                    int n = 0;
                    String lastEvent = "";
                    while ((line = r.readLine()) != null) {
                        if (line.startsWith("event:")) {
                            n++;
                            lastEvent = line.substring(6).trim();
                            if (n <= 5) App.log("GEN: SSE event " + lastEvent);
                        } else if (line.startsWith("data:") && "run.failed".equals(lastEvent)) {
                            // v3.1: il run e' fallito (payload con "error"):
                            // segnalo errore/retry nella notifica ongoing.
                            onRunFailed(line.substring(5).trim());
                        }
                    }
                } catch (Exception e) {
                    App.log("GEN: SSE chiuso (" + e.getMessage() + ")");
                }
            }
        });
        t.start();
    }

    // v3.1: evento SSE run.failed del backend (payload {"status":"failed",
    // "error": "..."}, vedi studio/backend/storage/chat_generation_runs_db.py).
    // Segnalo l'errore e aggiorno subito la notifica ongoing; se poi il
    // polling trova un run nuovo (retry di Studio) il loop mette
    // mErrorRetried e la notifica cambia in "riprova in corso".
    private void onRunFailed(String dataJson) {
        try {
            JSONObject j = new JSONObject(dataJson);
            App.log("GEN: run.failed " + j.optString("error", "(senza dettaglio)"));
        } catch (Exception e) {
            App.log("GEN: run.failed (payload non letto)");
        }
        mHadError = true;
        mErrTs = System.currentTimeMillis();
        // Persistito: al riavvio del service (dopo il retry) il nuovo run
        // viene riconosciuto come riprova dopo errore.
        try {
            getSharedPreferences("unsloth", MODE_PRIVATE).edit()
                    .putLong("gen_err_ts", System.currentTimeMillis()).apply();
        } catch (Exception e) {
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(1, buildOngoing());
        } catch (Exception e) {
        }
    }

    // Usa mToken (campo, non parametro): dopo un 401 refreshToken() aggiorna
    // mToken e i polling successivi riprendono col token nuovo. Prima il loop
    // passava sempre il token0 originale: un rinnovo riuscito non veniva mai
    // usato e ogni ciclo rifaceva 401 + refresh fallito (bug del 8/11).
    private JSONObject getJson(String url) throws Exception {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setRequestProperty("Authorization", "Bearer " + mToken);
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        int code = c.getResponseCode();
        if (code == 401) {
            String t2 = refreshToken();
            if (t2 == null || t2.isEmpty()) throw new Exception("token scaduto e refresh fallito");
            return getJson(url);
        }
        if (code != 200) throw new Exception("HTTP " + code);
        java.io.BufferedReader r = new java.io.BufferedReader(
                new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        return new JSONObject(sb.toString());
    }

    private String refreshToken() {
        try {
            SharedPreferences p = getSharedPreferences("unsloth", MODE_PRIVATE);
            String rt = p.getString("auth_refresh", "");
            // v2.8: se la pagina e viva, il suo refresh token e la fonte fresca
            // (l'SPA pu averlo ruotato dopo l'ultimo sync nei prefs): uso quello.
            String pageTok = MainActivity.readPageTokensBlocking(5000L);
            if (!pageTok.isEmpty()) {
                String prt = pageTok.substring(pageTok.indexOf('|') + 1);
                if (!prt.equals(rt)) rt = prt;
            }
            if (rt.isEmpty()) return "";
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(prefsHost() + "/api/auth/refresh").openConnection();
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.getOutputStream().write(("{\"refresh_token\":\"" + rt + "\"}").getBytes("UTF-8"));
            if (c.getResponseCode() != 200) return "";
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            JSONObject j = new JSONObject(sb.toString());
            String at = j.optString("access_token");
            String nrt = j.optString("refresh_token");
            if (at.isEmpty()) return "";
            // Il refresh token e' single-use: il backend lo consuma e ne emette uno
            // nuovo. Se non lo salvo qui, al prossimo 401 riprovare con quello
            // vecchio nei prefs fallisce per sempre (stesso bug gia' visto il
            // 8/11: dopo un rinnovo ok il polling e' rimasto senza token valido).
            p.edit().putString("auth_access", at).putString("auth_refresh", nrt)
                    .putLong("auth_synced_ts", System.currentTimeMillis()).apply();
            // v2.8: riscrivo i token freschi nella pagina, altrimenti l'SPA
            // resterebbe con il refresh token appena consumato.
            MainActivity.injectAuthTokensToPage(at, nrt);
            mToken = at;
            App.log("GEN: token rinnovato");
            return at;
        } catch (Exception e) {
            App.log("GEN: refresh errore " + e.getMessage());
            return "";
        }
    }

    private String extraOr(Intent i, String k, String d) {
        try {
            return i != null && i.hasExtra(k) ? i.getStringExtra(k) : d;
        } catch (Exception e) {
            return d;
        }
    }

    private String prefsHost() {
        try {
            SharedPreferences p = getSharedPreferences("unsloth", MODE_PRIVATE);
            String h = p.getString("host", "");
            String d = p.getString("ddns", "");
            String port = p.getString("port", "8888");
            if (h.isEmpty() && d.isEmpty()) return "";
            // v3.3 (26/11): mobile -> DDNS prima (se non risponde, non si prova l'IP); altrimenti IP prima, DDNS come fallback.
            return App.baseUrl(App.resolveHost(this, h, d, port), port);
        } catch (Exception e) {
            return "";
        }
    }

    private String prefsToken() {
        try {
            return getSharedPreferences("unsloth", MODE_PRIVATE).getString("auth_access", "");
        } catch (Exception e) {
            return "";
        }
    }

    private void postDone() {
        // Segno il completamento: al rientro in primo piano MainActivity
        // confronta gen_done_ts con il timestamp del suspend e, se la
        // generazione e' finita mentre eravamo via, ri-sincronizza la chat
        // dal server (telefono e PC vedono gli stessi messaggi).
        try {
            getSharedPreferences("unsloth", MODE_PRIVATE).edit()
                    .putLong("gen_done_ts", System.currentTimeMillis()).apply();
        } catch (Exception e) {
        }
        // v3.1: sempre una sola notifica: tolgo la ongoing "generazione in
        // corso" (id 1) prima di pubblicare "risposta pronta" (id 2).
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(1);
        } catch (Exception e) {
        }
        // mode: 0 ok, 1 finito dopo errore+retry, 2 finito con errore (no retry).
        // Se il run e' fallito (mHadError) il modo e' 2 anche se era un retry:
        // il retry stesso e' finito in errore.
        int mode = mHadError ? 2 : (mErrorRetried ? 1 : 0);
        postResponseReady(this, mThreadId, mThreadTitle, mode);
        // v3.8: il banner in primo piano pure — vedi DoneBannerHook.
        DoneBannerHook hook = bannerHook;
        if (hook != null) {
            try {
                hook.onDone(mThreadId, mThreadTitle, mode);
            } catch (Exception e) {
                App.log("GEN: bannerHook fallito: " + e);
            }
        }
        // A run completato l'errore non conta piu': tolgo la persistenza cosi'
        // la generazione successiva riparte pulita (solo un errore recente
        // dentro ERR_WINDOW_MS vale ancora come "premise di retry").
        if (mode != 2) {
            try {
                getSharedPreferences("unsloth", MODE_PRIVATE).edit()
                        .putLong("gen_err_ts", 0L).apply();
            } catch (Exception e) {
            }
        }
    }

    // Notifica "risposta pronta" (toccabile). E' static perche' la manda anche
    // MainActivity quando rileva una generazione finita in background che il
    // service non ha mai segnato (non era partito). threadId e title sono
    // opzionali: con il tap si apre la chat corrispondente e il testo mostra
    // il titolo della chat; se assenti si apre l'app normale.
    public static void postResponseReady(Context ctx, String threadId, String title) {
        postResponseReady(ctx, threadId, title, 0);
    }

    // v3.1: mode 0 = completamento normale; 1 = completato dopo errore+retry;
    // 2 = terminato con errore (nessun retry): il testo lo dice.
    public static void postResponseReady(Context ctx, String threadId, String title, int mode) {
        try {
            ensureChannels(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent open = new Intent(ctx, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            // 3.5: distinzione notifica (risposta pronta): il tap NON ricarica la
            // pagina. Le altre notifiche (conferma, ongoing, restart) non hanno
            // questo extra: il tap ricarica la pagina.
            open.putExtra("notifType", "done");
            if (threadId != null && !threadId.isEmpty()) open.putExtra("threadId", threadId);
            PendingIntent pi = PendingIntent.getActivity(ctx, 0, open,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                b = new Notification.Builder(ctx, CHAN_DONE);
            } else {
                b = new Notification.Builder(ctx, "Unsloth");
            }
            String nt;
            String txt;
            if (mode == 2) {
                nt = ctx.getString(R.string.notif_ready_title_error);
                txt = (title == null || title.isEmpty())
                        ? ctx.getString(R.string.notif_ready_text_error_default)
                        : "\u00AB" + title + "\u00BB" + ctx.getString(R.string.notif_ready_suffix_error);
            } else if (mode == 1) {
                nt = ctx.getString(R.string.notif_ready_title);
                txt = (title == null || title.isEmpty())
                        ? ctx.getString(R.string.notif_ready_text_default)
                        : "\u00AB" + title + "\u00BB" + ctx.getString(R.string.notif_ready_suffix_retry);
            } else {
                nt = ctx.getString(R.string.notif_ready_title);
                txt = (title == null || title.isEmpty())
                        ? ctx.getString(R.string.notif_ready_text_default)
                        : "\u00AB" + title + "\u00BB" + ctx.getString(R.string.notif_ready_suffix);
            }
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(nt)
                    .setContentText(txt)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            // Se l'app e' in primo piano, la "risposta pronta" la mostra solo
            // il banner in-app (MainActivity): non si pubblica la heads-up
            // Android (toglierebbe il duplo, e all'interno l'unico segnale
            // visibile sarebbe comunque il banner).
            boolean foreground = ctx.getSharedPreferences("unsloth", Context.MODE_PRIVATE)
                    .getBoolean("app_foreground", false);
            if (!foreground) {
                nm.notify(2, b.build());
            }
            // v3.5: "accendi schermo" sull'evento risposta-pronta (opzione
            // "wake_screen", default on). Se lo schermo e' spento, si accende
            // per pochi secondi. Se e' gia' acceso resta acceso come di
            // solito (nessun lock e' fatto).
            wakeScreen(ctx);
        } catch (Exception e) {
            App.log("GEN: notifica errore " + e.getMessage());
        }
    }

    // v3.5: "accendi schermo" se l'opzione "wake_screen" e' attiva (default
    // on). Se lo schermo e' spento, si accende per pochi secondi. Se e' gia'
    // acceso resta acceso (nessun lock e' fatto). Agganciata da
    // postResponseReady e postApprovalPending.
    private static void wakeScreen(Context ctx) {
        try {
            boolean wake = ctx.getSharedPreferences("unsloth", Context.MODE_PRIVATE)
                    .getBoolean("wake_screen", true);
            if (!wake) return;
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            boolean interactive = Build.VERSION.SDK_INT >= 20
                    ? pm.isInteractive()
                    : pm.isScreenOn();
            if (interactive) return;
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.FULL_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "Unsloth::ScreenWake");
            wl.acquire(2500L);
            wl.release();
        } catch (Exception ignored) {
        }
    }

    // 3.5: notifica "conferma utente" richiesta dalla chat. E' static perche'
    // la manda anche MainActivity quando rileva la richiesta di permesso di
    // un tool call nel DOM della pagina (i bottoni Allow/Always allow/Deny/
    // Full Access). Il tap apre la chat del thread; se assenti threadId e title
    // si apre l'app normale. Comportamento di foreground come la risposta
    // pronta: in primo piano la notifica e' il banner in-app (MainActivity),
    // l'heads-up Android resta solo in background.
    public static void postApprovalPending(Context ctx, String threadId, String title) {
        try {
            ensureChannels(ctx);
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent open = new Intent(ctx, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            // 3.5: notifica "conferma utente": il tap ricarica la pagina.
            open.putExtra("notifType", "approval");
            if (threadId != null && !threadId.isEmpty()) open.putExtra("threadId", threadId);
            PendingIntent pi = PendingIntent.getActivity(ctx, 1, open,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                b = new Notification.Builder(ctx, CHAN_APPROVAL);
            } else {
                b = new Notification.Builder(ctx, "Unsloth");
            }
            String nt = ctx.getString(R.string.notif_approval_title);
            String txt = (title == null || title.isEmpty())
                    ? ctx.getString(R.string.notif_approval_text_default)
                    : "\u00AB" + title + "\u00BB" + ctx.getString(R.string.notif_approval_suffix);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(nt)
                    .setContentText(txt)
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            // Come la risposta pronta: in primo piano il segnale e' il banner
            // in-app, non l'heads-up Android.
            boolean foreground = ctx.getSharedPreferences("unsloth", Context.MODE_PRIVATE)
                    .getBoolean("app_foreground", false);
            if (!foreground) {
                // id 3: nuovo canale/id per la conferma, da non collidere
                // con la risposta pronta (2) e l'ongoing (1).
                nm.notify(3, b.build());
            }
            // 3.5: accendi schermo anche sull'evento conferma (opzione
            // "wake_screen", default on).
            wakeScreen(ctx);
        } catch (Exception e) {
            App.log("GEN: notifica conferma errore " + e.getMessage());
        }
    }

    private void createChannel() {
        ensureChannels(this);
    }

    // Crea i channel notifiche. gen_keepalive resta DEFAULT: serve solo alla
    // notifica ongoing "generazione in corso", cosi' e' sempre visibile nella
    // barra di stato. gen_done_v2 nasce IMPORTANCE_HIGH: la "risposta pronta"
    // cosi' fa heads-up banner + suono sopra le altre app. Il channel legacy
    // gen_done si cancella (la importance di una channel esistente non si alza).
    public static void ensureChannels(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHAN, ctx.getString(R.string.channel_gen), NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription(ctx.getString(R.string.channel_gen_desc));
            nm.createNotificationChannel(ch);
            NotificationChannel ch2 = new NotificationChannel(CHAN_DONE, ctx.getString(R.string.channel_done), NotificationManager.IMPORTANCE_HIGH);
            ch2.setDescription(ctx.getString(R.string.channel_done_desc));
            nm.createNotificationChannel(ch2);
            // 3.5: channel "conferma utente" richiesta dalla chat (HIGH,
            // heads-up come il channel di risposta-pronta).
            NotificationChannel ch3 = new NotificationChannel(CHAN_APPROVAL, ctx.getString(R.string.channel_approval), NotificationManager.IMPORTANCE_HIGH);
            ch3.setDescription(ctx.getString(R.string.channel_approval_desc));
            nm.createNotificationChannel(ch3);
            try { nm.deleteNotificationChannel(CHAN_DONE_LEGACY); } catch (Exception ignored) {}
        } catch (Exception e) {
            App.log("GEN: createChannel errore " + e.getMessage());
        }
    }

    private Notification buildOngoing() {
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                b = new Notification.Builder(this, CHAN);
            } else {
                b = new Notification.Builder(this, "Unsloth");
            }
            // Al tap apre la chat del thread in generazione (extra "threadId");
            // il testo mostra il titolo della chat quando e' stato letto.
            // v3.1: dopo un errore (evento SSE run.failed) il titolo cambia:
            // "generazione fallita" finche' non parte il retry di Studio,
            // "riprova dopo errore" quando il run nuovo e' attivo.
            String nt;
            if (mErrorRetried) {
                nt = getString(R.string.notif_gen_title_retry);
            } else if (mHadError) {
                nt = getString(R.string.notif_gen_title_failed);
            } else {
                nt = getString(R.string.notif_gen_title);
            }
            String suffix;
            if (mErrorRetried) {
                suffix = getString(R.string.notif_gen_suffix_retry);
            } else if (mHadError) {
                suffix = getString(R.string.notif_gen_suffix_failed);
            } else {
                suffix = getString(R.string.notif_gen_suffix);
            }
            return b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(nt)
                    .setContentText(mThreadTitle.isEmpty()
                            ? getString(R.string.notif_gen_text_default)
                            : "\u00AB" + mThreadTitle + "\u00BB" + suffix)
                    .setContentIntent(openChatIntent())
                    .setOngoing(true)
                    .build();
        } catch (Exception e) {
            return new Notification.Builder(this, "Unsloth").build();
        }
    }

    // PendingIntent che apre l'app sulla chat giusta: al tap sulla notifica
    // MainActivity riceve l'extra "threadId" e naviga la WebView alla chat.
    private PendingIntent openChatIntent() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        // 3.5: notifica "generazione in corso": il tap ricarica la pagina.
        open.putExtra("notifType", "ongoing");
        if (mThreadId != null && !mThreadId.isEmpty()) open.putExtra("threadId", mThreadId);
        return PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
    }

    // Ri-publica la notifica ongoing (stesso id 1) dopo aver letto il titolo,
    // cosi nella shade compare il nome della chat.
    private void updateOngoing() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(1, buildOngoing());
        } catch (Exception e) {
        }
    }

    @Override
    public void onDestroy() {
        mStop = true;
        if (mWorker != null) mWorker.interrupt();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(1);
        } catch (Exception ignored) {
        }
        try {
            stopForeground(true);
        } catch (Exception e) {
        }
        App.log("GEN: keep-alive fermato");
        // Se abbiamo visto un run, controlliamo una ultima volta se e' finito:
        // cosi la notifica "risposta pronta" parte anche quando il service viene
        // fermato da onResume appena dopo il completamento (race).
        if (mHadRun && mHost != null && !mHost.isEmpty()) {
            final String h = mHost, tid = (mThreadId == null ? "" : mThreadId);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject active = getJson(h + "/api/inference/chat-runs/active?threadId="
                                + java.net.URLEncoder.encode(tid, "UTF-8"));
                        JSONArray runs = (active != null) ? active.optJSONArray("runs") : null;
                        if (runs == null || runs.length() == 0) {
                            App.log("GEN: completato rilevato allo stop, notifica risposta pronta");
                            postDone();
                        }
                    } catch (Exception e) {
                        App.log("GEN: check finale errore " + e.getMessage());
                    }
                }
            }).start();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
