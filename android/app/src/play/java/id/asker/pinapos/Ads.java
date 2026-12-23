/*
 * PinaPos — Copyright (c) 2026 ASKER. All rights reserved.
 * Versi Google Play: iklan AdMob.
 *  - Banner kecil di BAGIAN ATAS layar (di luar WebView), hanya bila halaman web memintanya
 *    lewat adsShow(true). Halaman web tidak meminta banner di layar Pembayaran/Struk/jendela lain,
 *    dan tidak sama sekali bila toko sudah membeli Sinkron atau sedang "bebas iklan 24 jam".
 *  - Iklan berhadiah (rewarded): hanya bila pengguna menekan tombol sendiri; hadiahnya bebas iklan 24 jam.
 *  - Formulir persetujuan Google (UMP) ditampilkan dulu bila diwajibkan (mis. pengguna di Eropa).
 * ID unit iklan diambil dari BuildConfig (diisi GitHub Secrets); bila kosong dipakai ID uji Google.
 */
package id.asker.pinapos;

import android.util.DisplayMetrics;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicBoolean;

final class Ads {
    private Ads() { }

    private static MainActivity act;
    private static FrameLayout slot;
    private static AdView banner;
    private static ConsentInformation consent;
    private static final AtomicBoolean started = new AtomicBoolean(false);
    private static boolean ready = false;      // SDK siap dan boleh meminta iklan
    private static boolean want = false;       // halaman web meminta banner tampil
    private static boolean rewardAsked = false; // pengguna menekan "Tonton video", tunggu iklan siap

    static void init(MainActivity a, FrameLayout adSlot) {
        act = a;
        slot = adSlot;
        consent = UserMessagingPlatform.getConsentInformation(a);
        consent.requestConsentInfoUpdate(a, new ConsentRequestParameters.Builder().build(),
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(a, err -> start()),
                err -> start());
        if (consent.canRequestAds()) { start(); }
    }

    private static void start() {
        if (act == null || consent == null || !consent.canRequestAds() || !started.compareAndSet(false, true)) { return; }
        new Thread(() -> MobileAds.initialize(act, status -> {
            if (act == null) { return; }
            act.runOnUiThread(() -> {
                ready = true;
                apply();
                if (rewardAsked) { loadReward(); }
            });
        })).start();
    }

    static void destroy() {
        if (banner != null) { banner.destroy(); }
        banner = null;
        slot = null;
        act = null;
        ready = false;
        started.set(false);
    }

    static void pause() { if (banner != null) { banner.pause(); } }

    static void resume() { if (banner != null) { banner.resume(); } }

    /** Dipanggil halaman web: tampilkan/sembunyikan banner atas. */
    static void show(final boolean on) {
        if (act == null) { return; }
        act.runOnUiThread(() -> { want = on; apply(); });
    }

    private static void apply() {
        if (slot == null) { return; }
        if (!want || !ready) {
            slot.setVisibility(View.GONE);
            if (banner != null) { banner.pause(); }
            return;
        }
        if (banner == null) {
            banner = new AdView(act);
            banner.setAdUnitId(BuildConfig.ADMOB_BANNER_ID);
            banner.setAdSize(bannerSize());
            banner.setAdListener(new AdListener() {
                @Override
                public void onAdFailedToLoad(@NonNull LoadAdError e) { if (slot != null) { slot.setVisibility(View.GONE); } }

                @Override
                public void onAdLoaded() { if (slot != null && want) { slot.setVisibility(View.VISIBLE); } }
            });
            slot.addView(banner, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER_HORIZONTAL));
            banner.loadAd(new AdRequest.Builder().build());
            return;
        }
        banner.resume();
        slot.setVisibility(View.VISIBLE);
    }

    private static AdSize bannerSize() {
        DisplayMetrics m = act.getResources().getDisplayMetrics();
        int w = (int) (m.widthPixels / m.density);
        return AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(act, w);
    }

    /** Dipanggil halaman web dari tombol "Tonton video": muat lalu tampilkan iklan berhadiah. */
    static void reward() {
        if (act == null) { return; }
        act.runOnUiThread(() -> {
            rewardAsked = true;
            if (consent != null && !consent.canRequestAds()) {
                // Persetujuan belum diberikan: tawarkan formulirnya lagi bila tersedia
                UserMessagingPlatform.showPrivacyOptionsForm(act, err -> start());
                send("fail", "Iklan belum dapat dimuat. Coba lagi sebentar.");
                rewardAsked = false;
                return;
            }
            send("loading", "");
            if (ready) { loadReward(); } else { start(); }
        });
    }

    private static void loadReward() {
        if (act == null) { return; }
        RewardedAd.load(act, BuildConfig.ADMOB_REWARDED_ID, new AdRequest.Builder().build(), new RewardedAdLoadCallback() {
            @Override
            public void onAdLoaded(@NonNull RewardedAd ad) {
                if (act == null || !rewardAsked) { return; }
                rewardAsked = false;
                final boolean[] earned = { false };
                ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                    @Override
                    public void onAdDismissedFullScreenContent() { send(earned[0] ? "ok" : "cancel", ""); }

                    @Override
                    public void onAdFailedToShowFullScreenContent(@NonNull com.google.android.gms.ads.AdError e) { send("fail", "Iklan tidak dapat ditampilkan."); }
                });
                ad.show(act, item -> earned[0] = true);
            }

            @Override
            public void onAdFailedToLoad(@NonNull LoadAdError e) {
                rewardAsked = false;
                send("fail", "Belum ada iklan yang tersedia. Coba lagi nanti.");
            }
        });
    }

    private static void send(String status, String msg) {
        if (act != null) { act.js("window.ksrReward && window.ksrReward(" + JSONObject.quote(status) + "," + JSONObject.quote(msg) + ")"); }
    }
}
