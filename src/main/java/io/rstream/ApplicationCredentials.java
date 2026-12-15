package io.rstream;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.KeyAgreement;

/** Server-held P-521 application identity. Construction validates a PKCS#8 private key. */
public final class ApplicationCredentials {
  private final String clientId;
  private final ECPrivateKey privateKey;

  public ApplicationCredentials(String clientId, String privateKeyHex) {
    this.clientId = EngineTokenGrant.reference(clientId);
    try {
      var key =
          KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der(privateKeyHex)));
      var params = AlgorithmParameters.getInstance("EC");
      params.init(new ECGenParameterSpec("secp521r1"));
      if (!(key instanceof ECPrivateKey ec)
          || !ec.getParams()
              .getOrder()
              .equals(params.getParameterSpec(ECParameterSpec.class).getOrder()))
        throw new InvalidKeyException("A P-521 application key is required.");
      privateKey = ec;
    } catch (GeneralSecurityException error) {
      throw new IllegalArgumentException("Invalid P-521 application private key.", error);
    }
  }

  public String signToken(EngineTokenGrant grant, Duration lifetime) {
    return sign(grant.claims(), lifetime);
  }

  String sign(Map<String, Object> claims, Duration ttl) {
    var now = Instant.now().getEpochSecond();
    var payload = new LinkedHashMap<>(claims);
    payload.put("iat", now);
    payload.put("exp", now + EngineTokenGrant.seconds(ttl));
    payload.put("clientId", clientId);
    payload.put("type", "app");
    var encoder = Base64.getUrlEncoder().withoutPadding();
    try {
      var header =
          encoder.encodeToString(
              "{\"alg\":\"ES512\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.US_ASCII));
      var input = header + "." + encoder.encodeToString(EngineJson.JSON.writeValueAsBytes(payload));
      var signature = Signature.getInstance("SHA512withECDSAinP1363Format");
      signature.initSign(privateKey);
      signature.update(input.getBytes(StandardCharsets.US_ASCII));
      return input + "." + encoder.encodeToString(signature.sign());
    } catch (GeneralSecurityException | java.io.IOException error) {
      throw new IllegalStateException("Could not sign application token.", error);
    }
  }

  String clientId() {
    return clientId;
  }

  byte[] sharedSecret(String publicKeyHex) {
    try {
      var key =
          KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der(publicKeyHex)));
      if (!(key instanceof ECPublicKey ec)
          || !ec.getParams().getOrder().equals(privateKey.getParams().getOrder()))
        throw new InvalidKeyException();
      var ecdh = KeyAgreement.getInstance("ECDH");
      ecdh.init(privateKey);
      ecdh.doPhase(key, true);
      return ecdh.generateSecret();
    } catch (GeneralSecurityException error) {
      throw new IllegalArgumentException("Invalid TURN public key.", error);
    }
  }

  private static byte[] der(String value) {
    if (value == null
        || value.length() > 8192
        || !value.matches("[0-9a-fA-F]+")
        || value.length() % 2 != 0)
      throw new IllegalArgumentException("Invalid hexadecimal key encoding.");
    return HexFormat.of().parseHex(value);
  }
}
