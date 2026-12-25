/*
 * PinaPos — Copyright (c) 2026 ASKER. All rights reserved.
 * Versi Google Play: tanpa update APK (diperbarui lewat Google Play),
 * dukungan developer lewat Google Play Billing (produk sekali beli, langsung di-consume agar bisa dibeli lagi).
 */
package id.asker.pinapos;

import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.AcknowledgePurchaseParams;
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
    /** Produk sekali beli permanen (TIDAK di-consume): membuka Sinkron & Link Pesan untuk satu toko. */
    static final String SYNC_ID = "sinkron_toko";
    /** Produk sekali beli yang bisa dibeli berulang: tiap pembelian = 1 jatah cabang (dicatat di data toko, lalu di-consume). */
    static final String BRANCH_ID = "cabang_tambahan";
    private static final Map<String, Purchase> BRANCH_WAIT = new HashMap<>();
    private static boolean buyingBranch = false;

    private static BillingClient client;
    private static MainActivity act;
    private static final Map<String, ProductDetails> DETAILS = new HashMap<>();

    static void init(MainActivity a) {
        act = a;
        client = BillingClient.newBuilder(a)
                .setListener(Store::onPurchases)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .build();
        connect(() -> checkPurchases(false));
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
            buyingSync = false;
            BillingResult r = client.launchBillingFlow(a, p);
            if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) { result("fail", "Google Play menolak: " + r.getDebugMessage()); }
        }));
    }

    private static boolean isSync(Purchase p) { return p.getProducts().contains(SYNC_ID); }
    private static boolean isBranch(Purchase p) { return p.getProducts().contains(BRANCH_ID); }
    private static String orderOf(Purchase p) { return p.getOrderId() == null || p.getOrderId().isEmpty() ? p.getPurchaseToken() : p.getOrderId(); }

    /** Catat dulu di halaman (window.ksrBranchGrant), consume setelah halaman memanggil branchConsume(order). */
    private static void grantBranch(Purchase p) {
        String order = orderOf(p);
        BRANCH_WAIT.put(order, p);
        if (act != null) { act.js("window.ksrBranchGrant && window.ksrBranchGrant(" + JSONObject.quote(order) + ")"); }
    }

    static void branchConsume(MainActivity a, String order) {
        final Purchase p = BRANCH_WAIT.remove(order);
        if (p == null || client == null) { return; }
        client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), (r, token) -> { });
    }

    private static void branchResult(String status, String msg) {
        if (act != null) { act.js("window.ksrBranch && window.ksrBranch(" + JSONObject.quote(status) + "," + JSONObject.quote(msg) + ")"); }
    }

    static void branchInfo(MainActivity a) {
        details(BRANCH_ID, pd -> {
            ProductDetails.OneTimePurchaseOfferDetails o = pd == null ? null : pd.getOneTimePurchaseOfferDetails();
            if (o == null || act == null) { return; }
            try { act.js("window.ksrBranchInfo && window.ksrBranchInfo(" + new JSONObject().put("price", o.getFormattedPrice()) + ")"); } catch (Exception ignored) { }
        });
    }

    static void buyBranch(final MainActivity a) {
        details(BRANCH_ID, pd -> {
            if (pd == null) { branchResult("fail", "Produk cabang belum tersedia di Google Play. Coba lagi nanti."); return; }
            a.runOnUiThread(() -> {
                buyingBranch = true;
                BillingFlowParams p = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(Collections.singletonList(
                                BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build()))
                        .build();
                BillingResult r = client.launchBillingFlow(a, p);
                if (r.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) { buyingBranch = false; checkPurchases(false); branchResult("fail", "Pembelian sebelumnya belum selesai diproses. Tunggu sebentar lalu coba lagi."); }
                else if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) { buyingBranch = false; branchResult("fail", "Google Play menolak: " + r.getDebugMessage()); }
            });
        });
    }

    private static void onPurchases(BillingResult r, List<Purchase> purchases) {
        int code = r.getResponseCode();
        boolean sync = buyingSync, branch = buyingBranch;
        buyingSync = false; buyingBranch = false;
        if (branch) {
            if (code == BillingClient.BillingResponseCode.USER_CANCELED) { branchResult("cancel", ""); return; }
            if (code != BillingClient.BillingResponseCode.OK || purchases == null) { branchResult("fail", "Pembayaran tidak berhasil (" + r.getDebugMessage() + ")."); return; }
        }
        if (code == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED && sync) { unlock("owned", ""); return; }
        if (code == BillingClient.BillingResponseCode.USER_CANCELED) { if (sync) { unlock("cancel", ""); } else { result("cancel", ""); } return; }
        if (code != BillingClient.BillingResponseCode.OK || purchases == null) {
            String m = "Pembayaran tidak berhasil (" + r.getDebugMessage() + ").";
            if (sync) { unlock("fail", m); } else { result("fail", m); }
            return;
        }
        for (Purchase p : purchases) {
            boolean s = isSync(p);
            if (isBranch(p)) {
                if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) { grantBranch(p); branchResult("ok", ""); }
                else if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) { branchResult("pending", ""); }
                continue;
            }
            if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) {
                if (s) { acknowledge(p); unlock("ok", ""); } else { consume(p, true); }
            } else if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) {
                if (s) { unlock("pending", ""); } else { result("pending", ""); }
            }
        }
    }

    /**
     * Cek pembelian di akun Google ini: donasi yang belum selesai di-consume, dan status "sinkron_toko".
     * @param manual true = dari tombol "Pulihkan pembelian" (tampilkan pesan bila tidak ada)
     */
    private static void checkPurchases(final boolean manual) {
        if (client == null) { return; }
        client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(), (r, list) -> {
            if (r.getResponseCode() != BillingClient.BillingResponseCode.OK || list == null) {
                if (manual) { unlock("fail", "Tidak dapat memeriksa pembelian (" + r.getDebugMessage() + ")."); }
                return;
            }
            boolean owned = false, pending = false;
            for (Purchase p : list) {
                if (isBranch(p)) {
                    if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) { grantBranch(p); }   // belum di-consume: catat lagi (halaman tidak mencatat dobel)
                } else if (isSync(p)) {
                    if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) { owned = true; acknowledge(p); }
                    else if (p.getPurchaseState() == Purchase.PurchaseState.PENDING) { pending = true; }
                } else if (p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) {
                    consume(p, false);
                }
            }
            if (owned) { unlock("owned", ""); }
            else if (pending) { unlock("pending", ""); }
            else { unlock("none", manual ? "restore" : ""); }
        });
    }

    /** Pembelian permanen wajib di-acknowledge (maks. 3 hari) agar tidak dikembalikan otomatis oleh Google. */
    private static void acknowledge(Purchase p) {
        if (client == null || p.isAcknowledged()) { return; }
        client.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), br -> { });
    }

    private static boolean buyingSync = false;

    /** Harga "Buka Sinkron" untuk ditampilkan. Hasil lewat window.ksrUnlockInfo({price}). */
    static void unlockInfo(MainActivity a) {
        syncDetails(pd -> {
            ProductDetails.OneTimePurchaseOfferDetails o = pd == null ? null : pd.getOneTimePurchaseOfferDetails();
            if (o == null || act == null) { return; }
            try { act.js("window.ksrUnlockInfo && window.ksrUnlockInfo(" + new JSONObject().put("price", o.getFormattedPrice()) + ")"); } catch (Exception ignored) { }
        });
    }

    static void buyUnlock(final MainActivity a) {
        syncDetails(pd -> {
            if (pd == null) { unlock("fail", "Produk belum tersedia di Google Play. Coba lagi nanti."); return; }
            a.runOnUiThread(() -> {
                buyingSync = true;
                BillingFlowParams p = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(Collections.singletonList(
                                BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build()))
                        .build();
                BillingResult r = client.launchBillingFlow(a, p);
                if (r.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) { buyingSync = false; checkPurchases(true); }
                else if (r.getResponseCode() != BillingClient.BillingResponseCode.OK) { buyingSync = false; unlock("fail", "Google Play menolak: " + r.getDebugMessage()); }
            });
        });
    }

    static void restorePurchases(MainActivity a) { connect(() -> checkPurchases(true)); }

    static void checkUnlock(MainActivity a) { connect(() -> checkPurchases(false)); }

    private interface WithDetails { void run(ProductDetails pd); }

    private static void syncDetails(final WithDetails then) { details(SYNC_ID, then); }

    private static void details(final String id, final WithDetails then) {
        ProductDetails have = DETAILS.get(id);
        if (have != null) { then.run(have); return; }
        connect(() -> {
            List<QueryProductDetailsParams.Product> products = Collections.singletonList(
                    QueryProductDetailsParams.Product.newBuilder().setProductId(id).setProductType(BillingClient.ProductType.INAPP).build());
            client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(products).build(), (r, res) -> {
                ProductDetails pd = null;
                if (r.getResponseCode() == BillingClient.BillingResponseCode.OK) {
                    for (ProductDetails d : res.getProductDetailsList()) { if (id.equals(d.getProductId())) { pd = d; } }
                }
                if (pd != null) { DETAILS.put(id, pd); }
                then.run(pd);
            });
        });
    }

    private static void unlock(String status, String msg) {
        if (act != null) { act.js("window.ksrUnlock && window.ksrUnlock(" + JSONObject.quote(status) + "," + JSONObject.quote(msg) + ")"); }
    }

    private static void consume(Purchase p, final boolean notify) {
        if (client == null) { return; }
        final String pid = p.getProducts().isEmpty() ? "" : p.getProducts().get(0);
        client.consumeAsync(ConsumeParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(), (r, token) -> {
            // Dukungan tertentu memberi bonus bebas iklan (diatur halaman web per ID produk)
            if (r.getResponseCode() == BillingClient.BillingResponseCode.OK && act != null) {
                act.js("window.ksrDonateGrant && window.ksrDonateGrant(" + JSONObject.quote(pid) + "," + JSONObject.quote(p.getOrderId() == null ? p.getPurchaseToken() : p.getOrderId()) + ")");
            }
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
