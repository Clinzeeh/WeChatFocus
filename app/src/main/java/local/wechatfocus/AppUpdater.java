package local.wechatfocus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

final class AppUpdater {
    private static final String REPO = "Clinzeeh/WeChatFocus";
    private static final String MANIFEST =
            "https://raw.githubusercontent.com/" + REPO + "/main/update.json";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String DOWNLOAD = "https://github.com/" + REPO + "/releases/download/";
    private static final long CHECK_INTERVAL = 24 * 60 * 60 * 1000L;
    private static final long APK_LIMIT = 30 * 1024 * 1024L;
    private static final Pattern VERSION = Pattern.compile("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");

    private final Activity activity;
    private final SharedPreferences settings;
    private boolean busy;
    private boolean waitingForInstallPermission;

    AppUpdater(Activity activity) {
        this.activity = activity;
        settings = activity.getSharedPreferences("app_update", Activity.MODE_PRIVATE);
    }

    void check(boolean manual) {
        if (busy) return;
        long now = System.currentTimeMillis();
        if (!manual && now - settings.getLong("last_check", 0) < CHECK_INTERVAL) return;
        busy = true;
        settings.edit().putLong("last_check", now).apply();
        new Thread(() -> {
            try {
                PackageInfo installed = activity.getPackageManager()
                        .getPackageInfo(activity.getPackageName(), 0);
                Release release = checkLatestRelease();
                boolean newer = compareVersions(release.version, installed.versionName) > 0;
                onUi(() -> {
                    busy = false;
                    if (newer && (manual || !release.version.equals(settings.getString("skip", "")))) {
                        offer(release);
                    } else if (manual) {
                        toast("当前已是最新版本");
                    }
                });
            } catch (Exception error) {
                android.util.Log.w("WeChatFocusUpdate", "Update check failed", error);
                onUi(() -> {
                    busy = false;
                    if (manual) toast("更新服务器暂时无法访问，请稍后重试");
                });
            }
        }, "release-check").start();
    }

    private Release checkLatestRelease() throws Exception {
        try {
            JSONObject manifest = readJson(MANIFEST);
            return releaseFrom(manifest.getString("version"), manifest.getString("url"),
                    manifest.getString("digest"), manifest.getLong("size"));
        } catch (Exception manifestError) {
            try {
                return releaseFromApi();
            } catch (Exception apiError) {
                apiError.addSuppressed(manifestError);
                throw apiError;
            }
        }
    }

    private Release releaseFromApi() throws Exception {
        JSONObject json = readJson(API);
        String tag = json.getString("tag_name");
        if (!tag.startsWith("v")) throw new IOException("Invalid release tag");
        String version = tag.substring(1);
        JSONArray assets = json.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if (("WeChatFocus-" + version + ".apk").equals(asset.optString("name"))) {
                return releaseFrom(version, asset.getString("browser_download_url"),
                        asset.getString("digest"), asset.getLong("size"));
            }
        }
        throw new IOException("APK missing");
    }

    private static Release releaseFrom(String version, String url, String digest, long size)
            throws IOException {
        if (!VERSION.matcher(version).matches()
                || !url.equals(DOWNLOAD + "v" + version + "/WeChatFocus-" + version + ".apk")
                || !digest.matches("sha256:[0-9a-f]{64}") || size <= 0 || size > APK_LIMIT) {
            throw new IOException("Invalid APK metadata");
        }
        return new Release(version, url, digest.substring(7), size);
    }

    private static JSONObject readJson(String url) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream stream = open(url, "application/json")) {
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) {
                if (bytes.size() + count > 1024 * 1024) throw new IOException("Release too large");
                bytes.write(buffer, 0, count);
            }
        }
        return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
    }

    private void offer(Release release) {
        new AlertDialog.Builder(activity)
                .setTitle("发现新版本 " + release.version)
                .setMessage("安装后会保留你的白名单和设置。")
                .setPositiveButton("下载并安装", (dialog, button) -> download(release))
                .setNegativeButton("取消", null)
                .setNeutralButton("不再提醒此版本", (dialog, button) ->
                        settings.edit().putString("skip", release.version).apply())
                .show();
    }

    private void download(Release release) {
        if (busy) return;
        busy = true;
        toast("正在下载安装包");
        new Thread(() -> {
            File pending = null;
            try {
                pending = File.createTempFile("update-", ".apk", activity.getCacheDir());
                MessageDigest hash = MessageDigest.getInstance("SHA-256");
                long total = 0;
                try (InputStream stream = open(release.url, "application/octet-stream");
                     FileOutputStream file = new FileOutputStream(pending)) {
                    byte[] buffer = new byte[32 * 1024];
                    for (int count; (count = stream.read(buffer)) != -1;) {
                        total += count;
                        if (total > release.size) throw new IOException("Unexpected APK size");
                        hash.update(buffer, 0, count);
                        file.write(buffer, 0, count);
                    }
                }
                StringBuilder digest = new StringBuilder();
                for (byte value : hash.digest()) digest.append(String.format("%02x", value & 255));
                PackageInfo archive = activity.getPackageManager().getPackageArchiveInfo(pending.getPath(), 0);
                if (total != release.size || !release.sha256.contentEquals(digest)
                        || archive == null || !activity.getPackageName().equals(archive.packageName)
                        || !release.version.equals(archive.versionName)) {
                    throw new IOException("APK verification failed");
                }
                File ready = new File(activity.getCacheDir(), "update.apk");
                if (!pending.renameTo(ready)) throw new IOException("Cannot prepare APK");
                onUi(() -> { busy = false; install(); });
            } catch (Exception error) {
                onUi(() -> { busy = false; toast("更新下载失败，请稍后重试"); });
            } finally {
                if (pending != null) pending.delete();
            }
        }, "release-download").start();
    }

    void onResume() {
        if (waitingForInstallPermission) {
            waitingForInstallPermission = false;
            if (activity.getPackageManager().canRequestPackageInstalls()) install();
        }
    }

    private void install() {
        try {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                waitingForInstallPermission = true;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
                return;
            }
            activity.startActivity(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(UpdateFileProvider.URI, UpdateFileProvider.APK_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException error) {
            waitingForInstallPermission = false;
            toast("无法打开系统安装界面");
        }
    }

    private static InputStream open(String url, String accept) throws IOException {
        HttpsURLConnection connection = (HttpsURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", "WeChatFocus-Android");
        try {
            InputStream stream = connection.getInputStream();
            return new java.io.FilterInputStream(stream) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.disconnect(); }
                }
            };
        } catch (IOException error) {
            connection.disconnect();
            throw error;
        }
    }

    private static int compareVersions(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        for (int i = 0; i < 3; i++) {
            int difference = Integer.compare(Integer.parseInt(a[i]), Integer.parseInt(b[i]));
            if (difference != 0) return difference;
        }
        return 0;
    }

    private void onUi(Runnable task) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) task.run();
        });
    }

    private void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    private static final class Release {
        final String version, url, sha256;
        final long size;
        Release(String version, String url, String sha256, long size) {
            this.version = version;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
        }
    }
}
