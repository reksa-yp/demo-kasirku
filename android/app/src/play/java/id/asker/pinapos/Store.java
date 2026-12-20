/*
 * PinaPos — Copyright (c) 2026 ASKER. All rights reserved.
 * Versi Google Play: tanpa update APK (diperbarui lewat Google Play),
 * dukungan developer lewat Google Play Billing (produk sekali beli, langsung di-consume agar bisa dibeli lagi).
 */
package id.asker.pinapos;

import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.ConsumeParams;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Store {
    private Store() { }

    /** ID produk sekali beli yang dibuat di Play Console → Monetisasi → Produk dalam aplikasi. */
    private static final String[] PRODUCT_IDS = { "dukung_10000", "dukung_25000", "dukung_50000", "dukung_100000" };

    private static BillingClient client;
    private static MainActivity act;
    private static final Map<String, ProductDetails> DETAILS = new HashMap<>();

    static void init(MainActivity a) {
        act = a;
        client = BillingClient.newBuilder(a)
                .setListener(Store::onPurchases)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .build();
        connect(Store::consumeLeftovers);
    }

    static void destroy() {
        if (client != null) { client.endConnection(); }
        client = null;
        act = null;
    }

    /** Versi Play tidak boleh memasang APK sendiri. */
    static void installApk(MainActivity a, String url, String name) {
        a.apkMsg("fail", "Perbarui PinaPos lewat Google Play.");
    }

    private interface Then { void run(); }

    private static void connect(final Then then) {
        if (client == null) { return; }
        if (client.isReady()) { then.run(); return; }
        client.startConnection(new BillingClientStateListener() {
            @Override
            public void onBillingSetupFinished(BillingResult r) {
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) { then.run(); }
                else { result("fail", "Google Play Billing tidak tersedia (" + r.getDebugMessage() + ")."); list(new JSONArray()); }
            }

            @Override
            public void onBillingServiceDisconnected() { }
        });
    }

    static void donationList(MainActivity a) {
        connect(() -> {
            List<QueryProductDetailsParams.Product> products = new ArrayList<>();
            for (String id : PRODUCT_IDS) {
                products.add(QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(BillingClient.ProductType.INAPP).build());
            }
            client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build(), (r, res) -> {
                JSONArray out = new JSONArray();
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                    List<ProductDetails> found = new ArrayList<>(res.getProductDetailsList());
                    Collections.sort(found, (x, y) -> Long.compare(micros(x), micros(y)));
                    for (ProductDetails pd : found) {
                        ProductDetails.OneTimePurchaseOfferDetails o = pd.getOneTimePurchaseOfferDetails();
                        if (o == null) { continue; }
                        DETAILS.put(pd.getProductId(), pd);
                        try { out.put(new JSONObject().put("id", pd.getProductId()).put("price", o.getFormattedPrice()).put("title", pd.getName())); } catch (Exception ignored) { }
                    }
                }
                list(out);
            });
        });
    }

    private static long micros(ProductDetails pd) {
        ProductDetails.OneTimePurchaseOfferDetails o = pd.getOneTimePurchaseOfferDetails();
        return o == null ? Long.MAX_VALUE : o.getPriceAmountMicros();
    }

    static void donate(final MainActivity a, final String productId) {
        final ProductDetails pd = DETAILS.get(productId);
        if (pd == null) { result("fail", "Pilihan dukungan belum dimuat. Coba lagi."); return; }
        connect(() -> a.runOnUiThread(() -> {
            BillingFlowParams p = BillingFlowParams.newBuilder()
                    .setProductDetailsParamsList(Collections.singletonList(
                            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build()))
                    .build();
            BillingResult r = client.launchBillingFlow(a, p);
            if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) { result("fail", "Google Play menolak: " + r.getDebugMessage()); }
        }));
    }

    private static void onPurchases(BillingResult r, List<Purchase> purchases) {
        int code = r.getResponseCode();
        if (code == BillingClient.BillingResponseCode.USER_CANCELED) { result("cancel", ""); return; }
        if (code != BillingClient.BillingResponseCode.OK || purchases == null) { result("fail", "Pembayaran tidak berhasil (" + r.getDebugMessage() + ")."); return; }
        for (Purchase p : purchases) {
            if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) { consume(p, true); }
            else if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) { result("pending", ""); }
        }
    }

    /** Pembelian yang belum di-consume (mis. aplikasi tertutup saat membayar) diselesaikan saat aplikasi dibuka. */
    private static void consumeLeftovers() {
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(), (r, list) -> {
            if (r.getResponseCode() != BillingClient.BillingResponseCode.OK || list == null) { return; }
            for (Purchase p : list) { if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) { consume(p, false); } }
        });
    }

    private static void consume(Purchase p, final boolean notify) {
        if (client == null) { return; }
        client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), (r, token) -> {
            if (notify) {
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) { result("ok", ""); }
                else { result("fail", "Pembayaran diterima, tetapi belum selesai diproses. Buka ulang aplikasi."); }
            }
        });
    }

    private static void list(JSONArray a) {
        if (act != null) { act.js("window.ksrDonateList && window.ksrDonateList(" + a.toString() + ")"); }
    }

    private static void result(String status, String msg) {
        if (act != null) { act.js("window.ksrDonate && window.ksrDonate(" + JSONObject.quote(status) + "," + JSONObject.quote(msg) + ")"); }
    }
}
