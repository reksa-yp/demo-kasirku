/*
 * PinaPos — Copyright (c) 2026 ASKER. All rights reserved.
 * Versi GitHub (APK langsung): update APK dari GitHub Releases, tanpa Google Play Billing.
 */
package id.asker.pinapos;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class Store {
    private Store() { }

    static void init(MainActivity a) { }

    static void destroy() { }

    static void installApk(final MainActivity a, final String url, final String name) {
            if (url == null || !url.startsWith("https://github.com/reksa-yp/demo-kasirku/releases/download/")) {
                a.apkMsg("fail", "Alamat unduhan tidak dikenali.");
                return;
            }
            if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
                a.runOnUiThread(() -> {
                    try {
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName())));
                    } catch (Exception ignored) { }
                });
                a.apkMsg("perm", "");
                return;
            }
            new Thread(() -> {
                try {
                    File dir = new File(a.getCacheDir(), "apk");
                    if (!dir.exists()) { dir.mkdirs(); }
                    File[] old = dir.listFiles();
                    if (old != null) { for (File f : old) { f.delete(); } }
                    File out = new File(dir, "update.apk");
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(30000);
                    c.setInstanceFollowRedirects(true);
                    if (c.getResponseCode() != 200) {
                        throw new IllegalStateException("HTTP " + c.getResponseCode());
                    }
                    try (InputStream in = c.getInputStream(); FileOutputStream os = new FileOutputStream(out)) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = in.read(buf)) > 0) { os.write(buf, 0, n); }
                    }
                    c.disconnect();
                    final Uri uri = FileProvider.getUriForFile(a, a.getPackageName() + ".fileprovider", out);
                    a.runOnUiThread(() -> {
                        try {
                            Intent i = new Intent(Intent.ACTION_VIEW);
                            i.setDataAndType(uri, "application/vnd.android.package-archive");
                            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                            a.startActivity(i);
                        } catch (Exception e) {
                            a.apkMsg("fail", "Tidak dapat membuka pemasang: " + e.getMessage());
                        }
                    });
                    a.apkMsg("ready", "");
                } catch (Exception e) {
                    a.apkMsg("fail", "Gagal mengunduh pembaruan: " + e.getMessage());
                }
            }).start();
    }

    /** Versi GitHub memakai Saweria di halaman web, bukan Google Play Billing. */
    static void donationList(MainActivity a) {
        a.js("window.ksrDonateList && window.ksrDonateList([])");
    }

    static void unlockInfo(MainActivity a) { }

    static void buyUnlock(MainActivity a) {
        a.js("window.ksrUnlock && window.ksrUnlock('fail','Tidak tersedia di versi ini.')");
    }

    static void restorePurchases(MainActivity a) { buyUnlock(a); }

    static void checkUnlock(MainActivity a) { }

    static void donate(MainActivity a, String productId) {
        a.js("window.ksrDonate && window.ksrDonate('fail','Tidak tersedia di versi ini.')");
    }

    static void branchInfo(MainActivity a) { }

    static void buyBranch(MainActivity a) {
        a.js("window.ksrBranch && window.ksrBranch('fail','Pembelian cabang tersedia di versi Google Play.')");
    }

    static void branchConsume(MainActivity a, String order) { }
}
