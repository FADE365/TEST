package com.fade365.storymirrorcontrol;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecurePrefs {
    private static final String PREFS = "storymirror_settings";
    private static final String KEY_ALIAS = "storymirror_password_key_v1";
    private static final String PASS_CT = "password_ct";
    private static final String PASS_IV = "password_iv";
    private final SharedPreferences prefs;

    SecurePrefs(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String getHost() { return prefs.getString("host", ""); }
    String getUser() { return prefs.getString("user", ""); }
    int getPort() { return prefs.getInt("port", 22); }

    void saveConnection(String host, int port, String user, String password) throws Exception {
        prefs.edit().putString("host", host).putInt("port", port).putString("user", user).apply();
        if (password != null && !password.isEmpty()) savePassword(password);
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) {
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null)).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    void savePassword(String password) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] ct = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
        prefs.edit()
                .putString(PASS_CT, Base64.encodeToString(ct, Base64.NO_WRAP))
                .putString(PASS_IV, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                .apply();
    }

    String getPassword() {
        try {
            String ctB64 = prefs.getString(PASS_CT, null);
            String ivB64 = prefs.getString(PASS_IV, null);
            if (ctB64 == null || ivB64 == null) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(),
                    new GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)));
            byte[] plain = cipher.doFinal(Base64.decode(ctB64, Base64.NO_WRAP));
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    void clearPassword() {
        prefs.edit().remove(PASS_CT).remove(PASS_IV).apply();
    }
}
