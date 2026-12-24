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
import org.json.JSONObject;

/**
 * Login Google bawaan Android (Credential Manager). Google memblokir login Google di dalam WebView,
 * jadi aplikasi meminta ID token di sini lalu mengirimnya ke halaman: window.ksrGoogle(token, error).
 * Token ditukar ke Firebase Authentication oleh halaman (REST). Tidak ada rahasia di aplikasi.
 */
final class GoogleAuth {
    private GoogleAuth() {}

    static void signIn(final MainActivity a, final String clientId) {
        try {
            CredentialManager cm = CredentialManager.create(a);
            GetSignInWithGoogleOption opt = new GetSignInWithGoogleOption.Builder(clientId).build();
            GetCredentialRequest req = new GetCredentialRequest.Builder().addCredentialOption(opt).build();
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
                        if (e instanceof GetCredentialCancellationException) { send(a, null, "cancel|" + e.getMessage()); return; }
                        if (e instanceof NoCredentialException) { send(a, null, "noaccount"); return; }
                        send(a, null, e.getClass().getSimpleName() + ": " + e.getMessage());
                    }
                });
        } catch (Exception e) {
            send(a, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void send(MainActivity a, String token, String err) {
        a.js("window.ksrGoogle && window.ksrGoogle(" + (token == null ? "null" : JSONObject.quote(token)) + "," + JSONObject.quote(err == null ? "" : err) + ")");
    }
}
