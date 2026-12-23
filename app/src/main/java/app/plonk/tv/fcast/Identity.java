package app.plonk.tv.fcast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * This receiver's TLS key and self-signed certificate. Senders recognise the TV by the
 * fingerprint of its public key, so the key is made once and kept.
 */
public final class Identity {
  private final PrivateKey key;
  private final X509Certificate cert;

  private Identity(PrivateKey key, X509Certificate cert) {
    this.key = key;
    this.cert = cert;
  }

  /** Loads the identity kept in {@code dir}, or makes one. */
  public static Identity in(File dir) throws GeneralSecurityException, IOException {
    File keyFile = new File(dir, "tls.key"), certFile = new File(dir, "tls.crt");
    if (keyFile.exists() && certFile.exists()) {
      try {
        PrivateKey key = KeyFactory.getInstance("EC")
            .generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
        return new Identity(key, parse(Files.readAllBytes(certFile.toPath())));
      } catch (GeneralSecurityException damaged) {
        // Fall through and make a new one.
      }
    }
    KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
    g.initialize(new ECGenParameterSpec("secp256r1"));
    KeyPair pair = g.generateKeyPair();
    byte[] der = selfSigned(pair);
    X509Certificate cert = parse(der);
    Files.write(keyFile.toPath(), pair.getPrivate().getEncoded());
    Files.write(certFile.toPath(), der);
    return new Identity(pair.getPrivate(), cert);
  }

  /** The `fp` value FCast senders pin: base64 of the SHA-256 of the certificate's public key info. */
  public String fingerprint() throws GeneralSecurityException {
    byte[] spki = cert.getPublicKey().getEncoded();
    return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(spki));
  }

  /** @param provider the TLS implementation to use, or null for the platform's */
  public SSLContext context(Provider provider) throws GeneralSecurityException, IOException {
    KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
    store.load(null, null);
    store.setKeyEntry("tls", key, new char[0], new X509Certificate[] {cert});
    KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keys.init(store, new char[0]);
    SSLContext c = provider == null ? SSLContext.getInstance("TLS") : SSLContext.getInstance("TLS", provider);
    c.init(keys.getKeyManagers(), null, null);
    return c;
  }

  private static X509Certificate parse(byte[] der) throws GeneralSecurityException {
    return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
  }

  // Android has no public API for making a certificate outside its keystore, so this writes the DER itself.

  private static byte[] selfSigned(KeyPair pair) throws GeneralSecurityException {
    byte[] ecdsaSha256 = seq(new byte[] {6, 8, 0x2a, (byte) 0x86, 0x48, (byte) 0xce, 0x3d, 4, 3, 2});
    byte[] name = seq(tlv(0x31, seq(new byte[] {6, 3, 0x55, 4, 3}, tlv(0x0c, "Plonk".getBytes(StandardCharsets.US_ASCII)))));
    // A TV's clock can be years off, so the certificate doesn't depend on it.
    byte[] validity = seq(utc("200101000000Z"), utc("491231235959Z"));
    byte[] serial = new BigInteger(120, new SecureRandom()).add(BigInteger.ONE).toByteArray();
    byte[] tbs = seq(tlv(0xa0, tlv(2, new byte[] {2})), tlv(2, serial), ecdsaSha256, name, validity, name, pair.getPublic().getEncoded());
    Signature s = Signature.getInstance("SHA256withECDSA");
    s.initSign(pair.getPrivate());
    s.update(tbs);
    byte[] signature = s.sign();
    byte[] bits = new byte[signature.length + 1];
    System.arraycopy(signature, 0, bits, 1, signature.length);
    return seq(tbs, ecdsaSha256, tlv(3, bits));
  }

  private static byte[] utc(String s) { return tlv(0x17, s.getBytes(StandardCharsets.US_ASCII)); }

  private static byte[] seq(byte[]... parts) { return tlv(0x30, parts); }

  private static byte[] tlv(int tag, byte[]... parts) {
    int n = 0;
    for (byte[] p : parts) n += p.length;
    ByteArrayOutputStream out = new ByteArrayOutputStream(n + 4);
    out.write(tag);
    if (n >= 0x100) {
      out.write(0x82);
      out.write(n >> 8);
    } else if (n >= 0x80) {
      out.write(0x81);
    }
    out.write(n);
    for (byte[] p : parts) out.write(p, 0, p.length);
    return out.toByteArray();
  }
}
