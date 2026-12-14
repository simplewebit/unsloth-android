# Regole di deploy — app Android Unsloth

Regole fisse che valgono **ogni volta che arriva una versione nuova** (date da Mattia il 11/11).
Ordine dei passi: 1 → 2 → (attendo l'ok di Mattia) → 3. Non salto nessun passo.

## 1. Numero di versione dappertutto nel codice
Quando cambio versione, la metto in questi punti (nessuno escluso):
- `app/src/AndroidManifest.xml`: `android:versionName="X.Y"` e `android:versionCode` incrementato di 1.
- `app/src/it/mattia/unsloth/MainActivity.java`: `APP_VERSION = "X.Y"`.
- `app/src/res/values/strings.xml` e `app/src/res/values-it/strings.xml`: `changelog_current` (EN con `\"` per gli apici, IT con `\'` per gli apostrofi).
- `CHANGELOG.md`: nuova sezione in cima (in inglese da v3.7).
- Pagina Credits: il testo versione e' dinamico — `creditVersion.setText("v" + APP_VERSION)` in `MainActivity.java`; nel layout non ci sono versioni hardcoded da toccare.

Dopo la build verifico sempre: `aapt2 dump xmltree <apk> --file AndroidManifest.xml` (deve mostrare versionName/versionCode giusti) e SHA-256 dell'APK.

## 2. Faccio testare a Mattia prima di pubblicare
- Compilo con `build.sh` (marker di successo `== done ==`).
- Collaudo sull'emulatore i comportamenti che la versione cambia (es. cold start / warm resume).
- Metto l'APK sul server :8000 e lo faccio testare a Mattia sul suo telefono.
- **Non pubblico su GitHub finché non mi dà l'ok.** Il test sul telefono è di lui, non mio.

## 3. Con l'ok: carico tutto su GitHub
- Push del sorgente su `main` (ramo locale `publish`, token da `secret_tmp\.credenziali.json` chiave `github_token`, mai stampato; PowerShell può dare exit 1 per stderr, verifico sempre via API il sha di main).
- Creo la **release GitHub** con tag `vX.Y`: **changelog completo** (in inglese, stesso formato delle release precedenti) + **APK pronto** come asset (`Unsloth.apk`). Nome e body della release sempre in **inglese** (Mattia 14/12: «su github scrivi tutto in inglese sempre»).
- Verifico la release via API (id, asset presente, URL download, dimensione/hash).
- Aggiorno `STATO-LAVORO.md` e la `NOTE.md` della cartella task.
- **Aggiorno il grafo graphify** (dal 07/12): dopo il commit/push della nuova versione, eseguo `graphify update .` in `2026-11-08-app-android-unsloth` così il grafo (graphify-out/graph.json, GRAPH_REPORT.md, graph.html) riflette il codice della release — la run successiva lo trova già aggiornato. Se il grafo non esiste o è stato cancellato, lo ricostruisco da zero (`graphify .`). Il grafo non va committato (gitignore).

## Note operative
- Stesso keystore: l'APK nuovo aggiorna in posto quello installato.
- Server APK: task `unsloth_apk_server` (pythonw http.server 8000 in `out/`); la build svuota e ricostruisce `out/`, quindi serve sempre l'ultimo APK.
- Upload asset via API: `POST /repos/simplewebit/unsloth-android/releases/{id}/assets?name=Unsloth.apk` con il binario nel body (curl `--data-binary`).
