package app.fckcensor.android;

import android.content.Context;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Date;

/**
 * Ключ, которым подписывается пропатченная ЯМ. Свой на каждом телефоне: создаётся при первом
 * запуске и не покидает приложение. Общий ключ LSPatch известен всем — с ним любое приложение
 * могло бы встать поверх ЯМ как «обновление» и получить её данные и аккаунт.
 *
 * Хранилище — тип по умолчанию (BKS на Android): так же его открывает LSPatch.
 */
final class Keys {
    static final String ALIAS = "fkc";
    private static final String FILE = "signing.keystore";
    private static final String PASS_FILE = "signing.pass";

    private Keys() {}

    static File keystore(Context ctx) {
        return new File(ctx.getFilesDir(), FILE);
    }

    /** Пароль хранилища: случайный, лежит рядом в закрытой папке приложения. */
    static synchronized String password(Context ctx) throws Exception {
        ensure(ctx);
        return new String(java.nio.file.Files.readAllBytes(new File(ctx.getFilesDir(), PASS_FILE).toPath()), "UTF-8");
    }

    static synchronized void ensure(Context ctx) throws Exception {
        File ks = keystore(ctx), pf = new File(ctx.getFilesDir(), PASS_FILE);
        if (ks.isFile() && pf.isFile()) return;

        byte[] rnd = new byte[18];
        new SecureRandom().nextBytes(rnd);
        String pass = android.util.Base64.encodeToString(rnd, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE);

        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        X500Name name = new X500Name("CN=F_ckCensor, O=F_ckCensor");
        Date from = new Date(System.currentTimeMillis() - 86400000L);
        Date to = new Date(System.currentTimeMillis() + 50L * 365 * 86400000L);
        X509v3CertificateBuilder b = new JcaX509v3CertificateBuilder(name, new BigInteger(64, new SecureRandom()), from, to, name, kp.getPublic());
        X509Certificate cert = new JcaX509CertificateConverter().getCertificate(
                b.build(new JcaContentSignerBuilder("SHA256withRSA").build(kp.getPrivate())));

        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setKeyEntry(ALIAS, kp.getPrivate(), pass.toCharArray(), new java.security.cert.Certificate[]{cert});
        File tmp = new File(ctx.getFilesDir(), FILE + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            store.store(out, pass.toCharArray());
        }
        try (FileOutputStream out = new FileOutputStream(pf)) {
            out.write(pass.getBytes("UTF-8"));
        }
        if (!tmp.renameTo(ks)) throw new IllegalStateException("не сохранился ключ подписи");
    }

    static KeyStore load(Context ctx) throws Exception {
        String pass = password(ctx);
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        try (FileInputStream in = new FileInputStream(keystore(ctx))) {
            store.load(in, pass.toCharArray());
        }
        return store;
    }

    static PrivateKey privateKey(Context ctx) throws Exception {
        return (PrivateKey) load(ctx).getKey(ALIAS, password(ctx).toCharArray());
    }

    static X509Certificate certificate(Context ctx) throws Exception {
        return (X509Certificate) load(ctx).getCertificate(ALIAS);
    }

    /** SHA-256 сертификата — чтобы сравнить с подписью установленной ЯМ. */
    static String certSha256(Context ctx) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(certificate(ctx).getEncoded()));
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
