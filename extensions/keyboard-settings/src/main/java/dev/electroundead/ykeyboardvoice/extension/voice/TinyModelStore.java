/*
 * Copyright 2026 ElectroUndead.
 *
 * YKeyboard Voice: Morphe patches for Yandex Keyboard.
 * Licensed under the GNU General Public License v3.0; see LICENSE.
 */

package dev.electroundead.ykeyboardvoice.extension.voice;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * TinyASR model storage: the Russian-English-Ukrainian INT4 pack by alesha-pro
 * (Apache-2.0, a finetune of TelegramMessenger/TinyASR for Russian speech with
 * English tech terms), plus the stock Silero VAD and TinyLID companions.
 *
 * <p>The model is no longer bundled into the patch APK. It is downloaded once
 * from Hugging Face into the app's private files dir and gunzipped in place;
 * older spike builds that still ship the gz assets in the APK are unpacked
 * from there as a fallback so existing installs keep working offline.
 */
public final class TinyModelStore {

    private static final String TAG = "YK-TINYASR";

    static final long MIN_MODEL_BYTES = 10_000_000L;
    static final long MIN_VAD_BYTES = 500_000L;
    static final long MIN_LID_BYTES = 500_000L;

    private static final String MODEL_NAME = "en-ru-uk.tzf";
    private static final String VAD_NAME = "silero_vad.onnx";
    private static final String LID_NAME = "tinylid.bin";

    // Each file is tried against several hosts in order: huggingface.co
    // sometimes fails to resolve for apps behind DNS-filtering proxies, so
    // hf-mirror.com (identical mirrors of the same HF files) and finally
    // raw.githubusercontent.com (stock upstream packs) act as fallbacks.
    private static final String[] MODEL_URLS = {
            "https://huggingface.co/alesha-pro/TinyASR-RU-IT/resolve/main/en-ru-uk.tzf.gz",
            "https://hf-mirror.com/alesha-pro/TinyASR-RU-IT/resolve/main/en-ru-uk.tzf.gz",
            "https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/en-ru-uk.tzf.gz",
    };
    private static final String[] VAD_URLS = {
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/silero_vad.onnx.gz",
            "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models/silero_vad.onnx.gz",
            "https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/silero_vad.onnx.gz",
    };
    private static final String[] LID_URLS = {
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/tinylid.bin.gz",
            "https://hf-mirror.com/TelegramMessenger/TinyASR/resolve/main/models/tinylid.bin.gz",
            "https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/tinylid.bin.gz",
    };

    /** Progress callback posted from the download thread. */
    public interface Progress {
        /** @param percent 0..100 for the current file, or -1 when unknown. */
        void onProgress(String fileLabel, int percent);
    }

    private static volatile File modelFile;
    private static volatile File vadFile;
    private static volatile File lidFile;
    private static volatile boolean downloading;

    private TinyModelStore() {
    }

    public static File modelFile() {
        return modelFile;
    }

    public static File vadFile() {
        return vadFile;
    }

    public static File lidFile() {
        return lidFile;
    }

    public static boolean isDownloading() {
        return downloading;
    }

    private static File dir(Context context) {
        return new File(context.getFilesDir(), "tinyasr");
    }

    private static boolean usable(File file, long minBytes) {
        return file != null && file.isFile() && file.length() >= minBytes;
    }

    private static void bind(Context context) {
        File base = dir(context);
        modelFile = new File(base, MODEL_NAME);
        vadFile = new File(base, VAD_NAME);
        lidFile = new File(base, LID_NAME);
    }

    /**
     * Makes sure the model files exist locally: unpacks legacy bundled assets
     * when present. Returns true when model+VAD are ready; never downloads.
     */
    public static synchronized boolean ensure(Context context) {
        try {
            File base = dir(context);
            if (!base.isDirectory() && !base.mkdirs()) {
                return false;
            }
            bind(context);
            if (!usable(modelFile, MIN_MODEL_BYTES)) {
                unpackAssetIfPresent(context, MODEL_NAME + ".gz", modelFile);
            }
            if (!usable(vadFile, MIN_VAD_BYTES)) {
                unpackAssetIfPresent(context, VAD_NAME + ".gz", vadFile);
            }
            if (!usable(lidFile, MIN_LID_BYTES)) {
                unpackAssetIfPresent(context, LID_NAME + ".gz", lidFile);
            }
            return isReady();
        } catch (Exception e) {
            Log.w(TAG, "ensure() failed", e);
            return false;
        }
    }

    /** True when a downloaded/unpacked model and VAD are usable right now. */
    public static boolean isReady() {
        return usable(modelFile, MIN_MODEL_BYTES) && usable(vadFile, MIN_VAD_BYTES);
    }

    /** Fast bind + stat check for already-downloaded files without touching APK assets. */
    public static boolean isReadyOnDisk(Context context) {
        if (context == null) {
            return false;
        }
        bind(context);
        return isReady();
    }

    /** True when a usable TinyLID companion is present (for auto language). */
    public static boolean hasLid() {
        return usable(lidFile, MIN_LID_BYTES);
    }

    /** Total on-disk size of the downloaded pack, or 0 when absent. */
    public static long totalBytes(Context context) {
        bind(context);
        long total = 0;
        if (modelFile.isFile()) total += modelFile.length();
        if (vadFile.isFile()) total += vadFile.length();
        if (lidFile.isFile()) total += lidFile.length();
        return total;
    }

    /** Deletes the downloaded pack (settings "delete model"). */
    public static synchronized boolean deleteModel(Context context) {
        bind(context);
        boolean ok = true;
        File[] files = {modelFile, vadFile, lidFile};
        for (File file : files) {
            if (file.isFile() && !file.delete()) {
                ok = false;
            }
        }
        return ok;
    }

    /**
     * Downloads and gunzips every missing file on a background thread.
     * Calls {@code progress} from that thread; {@code done} runs on the same
     * thread when finished (post to the main thread yourself if needed).
     */
    public static void downloadAsync(final Context context, final Progress progress,
                                     final Runnable done) {
        synchronized (TinyModelStore.class) {
            if (downloading) {
                return;
            }
            downloading = true;
        }
        new Thread(() -> {
            boolean ok = false;
            try {
                File base = dir(context);
                if (!base.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    base.mkdirs();
                }
                bind(context);
                // Legacy spike builds may still carry the gz assets in the APK.
                ensure(context);
                if (!usable(modelFile, MIN_MODEL_BYTES)) {
                    downloadGzipped(MODEL_URLS, modelFile, "модель", progress);
                }
                if (!usable(vadFile, MIN_VAD_BYTES)) {
                    downloadGzipped(VAD_URLS, vadFile, "VAD", progress);
                }
                if (!usable(lidFile, MIN_LID_BYTES)) {
                    try {
                        downloadGzipped(LID_URLS, lidFile, "определение языка", progress);
                    } catch (Exception lidError) {
                        // TinyLID is optional: auto language falls back to Russian.
                        Log.w(TAG, "TinyLID download skipped", lidError);
                    }
                }
                ok = isReady();
            } catch (Exception e) {
                // Class + message in the message itself: filtered logcat pulls
                // (brief format + grep) drop the bare stack-trace lines.
                Log.e(TAG, "Model download failed: " + e.getClass().getName()
                        + ": " + e.getMessage(), e);
            } finally {
                downloading = false;
                if (progress != null) {
                    progress.onProgress(ok ? "готово" : "ошибка загрузки", ok ? 100 : -1);
                }
                if (done != null) {
                    done.run();
                }
            }
        }, "yk-tinyasr-download").start();
    }

    /**
     * Tries each mirror in order until one delivers the file; the last
     * failure is rethrown when every host failed. The final URL in each chain
     * (raw.githubusercontent.com) serves the stock upstream packs, so when it
     * is the one that worked for the model the user gets the stock model
     * instead of the RU-IT fine-tune — visible in the log.
     */
    private static void downloadGzipped(String[] urls, File target, String label,
                                        Progress progress) throws Exception {
        Exception lastError = null;
        for (int i = 0; i < urls.length; i++) {
            try {
                downloadOnce(urls[i], target, label, progress);
                if (i > 0) {
                    Log.i(TAG, "Download " + label + " succeeded via fallback #" + i
                            + ": " + urls[i]);
                }
                return;
            } catch (Exception e) {
                lastError = e;
                Log.w(TAG, "Download " + label + " failed via " + urls[i] + ": "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        throw lastError != null ? lastError : new IllegalStateException("No download URLs");
    }

    private static void downloadOnce(String url, File target, String label,
                                     Progress progress) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        Log.i(TAG, "Download start: " + label + " <- " + url);
        try {
            downloadToTmp(new URL(url), null, tmp, label, progress);
        } catch (UnknownHostException dnsFailure) {
            // Some devices sit behind DNS-filtering proxies that return no
            // address at all to apps. Retry resolving every host (including
            // redirect targets) through DNS-over-HTTPS and connect by IP
            // with the real hostname kept in TLS SNI.
            Log.w(TAG, "System DNS failed for " + url + ", retrying via DoH", dnsFailure);
            downloadToTmp(new URL(url), new HashMap<>(), tmp, label, progress);
        }
        if (!tmp.renameTo(target)) {
            try (InputStream in = new java.io.FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        target.setReadable(true, false);
        if (progress != null) {
            progress.onProgress(label, 100);
        }
    }

    /**
     * Downloads {@code start} (following redirects manually so the DoH IP map
     * applies to every hop) and gunzips it into {@code tmp}. A {@code null}
     * {@code ipByHost} means plain system-DNS connections; otherwise each host
     * is resolved via DoH once and connected by IP.
     */
    private static void downloadToTmp(URL start, Map<String, String> ipByHost, File tmp,
                                      String label, Progress progress) throws Exception {
        URL current = start;
        for (int hop = 0; hop < 8; hop++) {
            HttpsURLConnection connection = (HttpsURLConnection) current.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(30_000);
            connection.setReadTimeout(60_000);
            connection.setRequestProperty("User-Agent", "YKeyboardVoice/1.0");
            if (ipByHost != null) {
                String host = current.getHost();
                String ip = ipByHost.get(host);
                if (ip == null) {
                    ip = resolveViaDoh(host);
                    ipByHost.put(host, ip);
                }
                connection.setSSLSocketFactory(new IpSocketFactory(host, ip));
                connection.setHostnameVerifier((hostname, session) -> hostname.equals(host));
            }
            try {
                int code = connection.getResponseCode();
                Log.i(TAG, "Download " + label + " <- " + current + " HTTP " + code
                        + " len=" + connection.getContentLengthLong());
                if (code >= 300 && code < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) {
                        throw new IllegalStateException("HTTP " + code + " without Location");
                    }
                    current = new URL(current, location);
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("HTTP " + code + " for " + label);
                }
                final long total = connection.getContentLengthLong();
                // Count compressed bytes off the wire so progress tracks the download,
                // not the (larger) gunzipped output.
                InputStream raw = new java.io.FilterInputStream(connection.getInputStream()) {
                    private long seen;

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        int read = super.read(b, off, len);
                        if (read > 0) {
                            seen += read;
                            if (progress != null && total > 0) {
                                int percent = (int) Math.min(99, seen * 100L / total);
                                progress.onProgress(label, percent);
                            }
                        }
                        return read;
                    }
                };
                try (InputStream in = new GZIPInputStream(raw);
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                return;
            } finally {
                connection.disconnect();
            }
        }
        throw new IllegalStateException("Too many redirects for " + label);
    }

    private static final String[] DOH_ENDPOINTS = {
            "https://1.1.1.1/dns-query?name=%s&type=A",
            "https://8.8.8.8/resolve?name=%s&type=A",
    };

    /** Resolves a hostname through Cloudflare / Google DNS-over-HTTPS at IP literals. */
    private static String resolveViaDoh(String host) throws Exception {
        Exception lastError = null;
        String encoded = URLEncoder.encode(host, "UTF-8");
        for (String template : DOH_ENDPOINTS) {
            HttpsURLConnection connection = null;
            try {
                URL url = new URL(String.format(template, encoded));
                connection = (HttpsURLConnection) url.openConnection();
                connection.setConnectTimeout(5_000);
                connection.setReadTimeout(5_000);
                connection.setRequestProperty("Accept", "application/dns-json");
                int code = connection.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("DoH HTTP " + code);
                }
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                try (InputStream in = connection.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        body.write(buffer, 0, read);
                    }
                }
                String json = body.toString("UTF-8");
                String ip = extractFirstIpv4Answer(json);
                if (ip != null) {
                    Log.i(TAG, "DoH resolved " + host + " -> " + ip);
                    return ip;
                }
                throw new UnknownHostException("DoH gave no A record for " + host);
            } catch (Exception e) {
                lastError = e;
                Log.w(TAG, "DoH failed via " + template + ": " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        throw lastError != null ? lastError : new UnknownHostException("DoH failed for " + host);
    }

    /** Extracts the first IPv4 A record ("type":1) from a DNS-JSON Answer array. */
    private static String extractFirstIpv4Answer(String json) {
        int pos = json.indexOf("\"Answer\"");
        if (pos < 0) {
            return null;
        }
        while (true) {
            int dataIdx = json.indexOf("\"data\":", pos);
            if (dataIdx < 0) {
                return null;
            }
            int quoteStart = json.indexOf('"', dataIdx + 7);
            if (quoteStart < 0) {
                return null;
            }
            int quoteEnd = json.indexOf('"', quoteStart + 1);
            if (quoteEnd < 0) {
                return null;
            }
            String candidate = json.substring(quoteStart + 1, quoteEnd).trim();
            if (isIpv4Literal(candidate)) {
                return candidate;
            }
            pos = quoteEnd + 1;
        }
    }

    private static boolean isIpv4Literal(String value) {
        String[] parts = value.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            int num = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') {
                    return false;
                }
                num = num * 10 + (c - '0');
            }
            if (num > 255) {
                return false;
            }
        }
        return true;
    }

    /** Connects to a resolved IP while keeping TLS SNI and peer host as the real hostname. */
    private static final class IpSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate =
                (SSLSocketFactory) SSLSocketFactory.getDefault();
        private final String host;
        private final String ip;

        IpSocketFactory(String host, String ip) {
            this.host = host;
            this.ip = ip;
        }

        @Override
        public String[] getDefaultCipherSuites() {
            return delegate.getDefaultCipherSuites();
        }

        @Override
        public String[] getSupportedCipherSuites() {
            return delegate.getSupportedCipherSuites();
        }

        @Override
        public Socket createSocket() throws IOException {
            return delegate.createSocket();
        }

        @Override
        public Socket createSocket(Socket socket, String peerHost, int port,
                                   boolean autoClose) throws IOException {
            return delegate.createSocket(socket, peerHost, port, autoClose);
        }

        @Override
        public Socket createSocket(String hostname, int port) throws IOException {
            Socket tcp = new Socket();
            tcp.connect(new InetSocketAddress(ip, port), 30_000);
            SSLSocket socket = (SSLSocket) delegate.createSocket(tcp, host, port, true);
            SSLParameters params = socket.getSSLParameters();
            params.setServerNames(Collections.singletonList(new SNIHostName(host)));
            socket.setSSLParameters(params);
            socket.startHandshake();
            return socket;
        }

        @Override
        public Socket createSocket(String hostname, int port, InetAddress localHost,
                                   int localPort) throws IOException {
            return delegate.createSocket(hostname, port, localHost, localPort);
        }

        @Override
        public Socket createSocket(InetAddress address, int port) throws IOException {
            return delegate.createSocket(address, port);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localHost,
                                   int localPort) throws IOException {
            return delegate.createSocket(address, port, localHost, localPort);
        }
    }

    private static boolean unpackAssetIfPresent(Context context, String assetName, File target)
            throws Exception {
        InputStream raw;
        try {
            raw = context.getAssets().open("tinyasr/" + assetName);
        } catch (java.io.FileNotFoundException absent) {
            return false;
        }
        File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
        try (InputStream in = new GZIPInputStream(raw);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        if (!tmp.renameTo(target)) {
            try (InputStream in = new java.io.FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
        //noinspection ResultOfMethodCallIgnored
        target.setReadable(true, false);
        return true;
    }
}
