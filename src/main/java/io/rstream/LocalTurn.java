package io.rstream;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class LocalTurn {
  private LocalTurn() {}

  private static boolean hasAllocationHint(String header) {
    if (header.length() > 4096) return false;
    try {
      var decoded = EngineJson.parse(Base64.getUrlDecoder().decode(header));
      if (decoded == null) return false;
      var hint = decoded.path("rstream_turn_relay_allocate");
      return hint.isBoolean() && hint.booleanValue();
    } catch (RuntimeException err) {
      return false;
    }
  }

  static TurnCredentials personal(
      String token, String project, TurnRelay relay, Duration ttl, long now) {
    var parts = token.split("\\.", -1);
    if (parts.length != 3 || parts[1].length() > 32768) return null;
    com.fasterxml.jackson.databind.JsonNode claims;
    try {
      claims = EngineJson.parse(Base64.getUrlDecoder().decode(parts[1]));
    } catch (RuntimeException err) {
      return null;
    }
    if (claims == null || !"pat".equals(claims.path("type").textValue())) return null;
    var expiry = claims.path("exp");
    if (!expiry.isIntegralNumber() || !expiry.canConvertToLong()) return null;
    if (expiry.longValue() <= now)
      throw new IllegalArgumentException("The personal access token has expired.");
    var ref = claims.path("token_endpoint").textValue();
    var alias = claims.path("tokendpoint").textValue();
    if (ref != null && alias != null && !ref.equals(alias))
      throw new IllegalArgumentException("Conflicting PAT token endpoints.");
    if (ref == null) ref = alias;
    if (ref == null) return null;
    var rights = claims.get("permissions");
    if (rights == null) {
      if (!hasAllocationHint(parts[0])) return null;
    } else if (!rights.isNull()) {
      if (!rights.isArray()) return null;
      boolean allocate = false;
      for (var entry : rights) if ("turn.relay.allocate".equals(entry.textValue())) allocate = true;
      if (!allocate) return null;
    }
    try {
      return derive(
          MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)),
          "pat",
          ref,
          project,
          relay,
          Duration.ofSeconds(Math.min(EngineTokenGrant.seconds(ttl), expiry.longValue() - now)),
          now);
    } catch (GeneralSecurityException err) {
      throw new IllegalStateException(err);
    }
  }

  static TurnCredentials application(
      ApplicationCredentials app,
      String project,
      TurnRelay relay,
      Duration ttl,
      String publicKey,
      long now) {
    return derive(app.sharedSecret(publicKey), "app", app.clientId(), project, relay, ttl, now);
  }

  private static byte[] mac(byte[] secret, byte[] message) throws GeneralSecurityException {
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret, "HmacSHA256"));
    return mac.doFinal(message);
  }

  private static TurnCredentials derive(
      byte[] secret,
      String kind,
      String ref,
      String project,
      TurnRelay relay,
      Duration ttl,
      long now) {
    var user =
        "v1:"
            + (now + EngineTokenGrant.seconds(ttl))
            + ":"
            + kind
            + ":"
            + EngineTokenGrant.reference(project)
            + ":"
            + EngineTokenGrant.reference(ref);
    try {
      var prk = mac(relay.realm().getBytes(StandardCharsets.UTF_8), secret);
      var info = ("turn-" + kind + "-v1").getBytes(StandardCharsets.US_ASCII);
      var block = Arrays.copyOf(info, info.length + 1);
      block[info.length] = 1;
      var key = mac(prk, block);
      return new TurnCredentials(
          user,
          Base64.getEncoder().encodeToString(mac(key, user.getBytes(StandardCharsets.UTF_8))),
          relay.urls(),
          ttl);
    } catch (GeneralSecurityException err) {
      throw new IllegalStateException(err);
    } finally {
      Arrays.fill(secret, (byte) 0);
    }
  }
}
