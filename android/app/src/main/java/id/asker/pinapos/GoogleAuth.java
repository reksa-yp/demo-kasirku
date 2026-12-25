package id.asker.pinapos;

import androidx.core.content.ContextCompat;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import android.content.Intent;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import org.json.JSONObject;

/**
 * Login Google bawaan Android (Credential Manager). Google memblokir login Google di dalam WebView,
 * jadi aplikasi meminta ID token di sini lalu mengirimnya ke halaman: window.ksrGoogle(token, error).
 * Token ditukar ke Firebase Authentication oleh halaman (REST). Tidak ada rahasia di aplikasi.
 */
final class GoogleAuth {
    private GoogleAuth() {}

    static final int REQ_LEGACY = 7402;

    /** Urutan: 1) tombol Sign in with Google, 2) GetGoogleIdOption, 3) Google Sign-In klasik (cadangan untuk HP yang
     *  menolak Credential Manager, mis. error "[16] Account reauth failed" di sebagian HP Xiaomi/Android tertentu). */
    static void signIn(final MainActivity a, final String clientId) { attempt(a, clientId, 1); }

    private static void attempt(final MainActivity a, final String clientId, final int stage) {
        if (stage >= 3) { legacy(a, clientId); return; }
        try {
            CredentialManager cm = CredentialManager.create(a);
            GetCredentialRequest req = stage == 1
                ? new GetCredentialRequest.Builder().addCredentialOption(new GetSignInWithGoogleOption.Builder(clientId).build()).build()
                : new GetCredentialRequest.Builder().addCredentialOption(new GetGoogleIdOption.Builder()
                    .setServerClientId(clientId).setFilterByAuthorizedAccounts(false).setAutoSelectEnabled(false).build()).build();
            cm.getCredentialAsync(a, req, null, ContextCompat.getMainExecutor(a),
                new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                    @Override
                    public void onResult(GetCredentialResponse r) {
                        Credential c = r.getCredential();
                        if (c instanceof CustomCredential && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(c.getType())) {
                            try {
                                GoogleIdTokenCredential g = GoogleIdTokenCredential.createFrom(((CustomCredential) c).getData());
                                send(a, g.getIdToken(), "");
                            } catch (Exception e) {
                                send(a, null, "token: " + e.getMessage());
                            }
                        } else {
                            send(a, null, "jenis kredensial tidak dikenal");
                        }
                    }

                    @Override
                    public void onError(GetCredentialException e) {
                        String m = String.valueOf(e.getMessage());
                        boolean userCancel = e instanceof GetCredentialCancellationException && !m.contains("[16]") && !m.toLowerCase().contains("reauth");
                        if (userCancel) { send(a, null, "cancel|" + m); return; }
                        // gagal bukan karena pengguna menutup: coba cara berikutnya
                        attempt(a, clientId, stage + 1);
                    }
                });
        } catch (Exception e) {
            attempt(a, clientId, stage + 1);
        }
    }

    private static void legacy(final MainActivity a, final String clientId) {
        try {
            GoogleSignInOptions gso = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(clientId).requestEmail().requestProfile().build();
            final GoogleSignInClient c = GoogleSignIn.getClient(a, gso);
            // keluar dulu agar daftar akun selalu muncul
            c.signOut().addOnCompleteListener(t -> a.startActivityForResult(c.getSignInIntent(), REQ_LEGACY));
        } catch (Exception e) {
            send(a, null, "legacy: " + e.getMessage());
        }
    }

    /** Dipanggil dari MainActivity.onActivityResult. */
    static void onLegacyResult(MainActivity a, Intent data) {
        try {
            GoogleSignInAccount acc = GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException.class);
            String tok = acc != null ? acc.getIdToken() : null;
            if (tok != null) { send(a, tok, ""); } else { send(a, null, "legacy: token kosong"); }
        } catch (ApiException e) {
            if (e.getStatusCode() == 12501) { send(a, null, "cancel|"); }       // pengguna menutup
            else if (e.getStatusCode() == 10) { send(a, null, "DEVELOPER_ERROR 10"); }
            else { send(a, null, "legacy " + e.getStatusCode() + ": " + e.getMessage()); }
        } catch (Exception e) {
            send(a, null, "legacy: " + e.getMessage());
        }
    }

    static String signSha1(MainActivity a) {
        try {
            android.content.pm.Signature[] sigs;
            android.content.pm.PackageManager pm = a.getPackageManager();
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.content.pm.SigningInfo si = pm.getPackageInfo(a.getPackageName(), android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES).signingInfo;
                sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            } else {
                sigs = pm.getPackageInfo(a.getPackageName(), android.content.pm.PackageManager.GET_SIGNATURES).signatures;
            }
            StringBuilder out = new StringBuilder();
            for (android.content.pm.Signature sg : sigs) {
                byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(sg.toByteArray());
                if (out.length() > 0) { out.append(" , "); }
                for (int i = 0; i < d.length; i++) { out.append(String.format("%02X", d[i])); if (i < d.length - 1) { out.append(':'); } }
            }
            return out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static void send(MainActivity a, String token, String err) {
        a.js("window.ksrGoogle && window.ksrGoogle(" + (token == null ? "null" : JSONObject.quote(token)) + "," + JSONObject.quote(err == null ? "" : err) + ")");
    }
}
