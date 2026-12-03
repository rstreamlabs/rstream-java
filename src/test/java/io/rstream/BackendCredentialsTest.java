package io.rstream;

import static org.assertj.core.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

final class BackendCredentialsTest {
  @Test
  void matchesPublicInteroperabilityVectorsForPatAndApp() throws Exception {
    try (var input = getClass().getResourceAsStream("/local-turn-v1.json")) {
      var v = EngineJson.parse(input.readAllBytes());
      var relay = new TurnRelay(v.get("domain").textValue(), v.get("realm").textValue());
      var ttl = Duration.ofSeconds(v.get("ttl").longValue());
      var now = v.get("now").longValue();
      var endpoint = v.get("projectEndpoint").textValue();
      var app = v.get("app");
      var pat = v.get("pat");
      var personal = LocalTurn.personal(pat.get("token").textValue(), endpoint, relay, ttl, now);
      assertThat(personal.username()).isEqualTo(pat.get("username").textValue());
      assertThat(personal.credential()).isEqualTo(pat.get("credential").textValue());
      var identity =
          new ApplicationCredentials(
              app.get("clientId").textValue(), app.get("clientSecret").textValue());
      var local =
          LocalTurn.application(
              identity, endpoint, relay, ttl, app.get("serverPublicKeyHex").textValue(), now);
      assertThat(local.username()).isEqualTo(app.get("username").textValue());
      assertThat(local.credential()).isEqualTo(app.get("credential").textValue());
      assertThat(local.toString()).doesNotContain(local.credential(), local.username());
      assertThatThrownBy(
              () ->
                  LocalTurn.personal(
                      pat.get("token").textValue(), endpoint, relay, ttl, 2_000_000_001))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Test
  void signsExplicitGrantWithStandardJoseSignature() throws Exception {
    var generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(new ECGenParameterSpec("secp521r1"));
    var pair = generator.generateKeyPair();
    var app =
        new ApplicationCredentials(
            "identity", HexFormat.of().formatHex(pair.getPrivate().getEncoded()));
    var grant = EngineTokenGrant.forProject("project-id").listTunnels("id", "name").build();
    var parts = app.signToken(grant, Duration.ofMinutes(1)).split("\\.");
    var signature = Signature.getInstance("SHA512withECDSAinP1363Format");
    signature.initVerify(pair.getPublic());
    signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
    assertThat(signature.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    var claims = EngineJson.parse(Base64.getUrlDecoder().decode(parts[1]));
    assertThat(claims.path("type").textValue()).isEqualTo("app");
    assertThat(claims.path("exp").longValue() - claims.path("iat").longValue()).isEqualTo(60);
    assertThat(claims.at("/resources/tunnels/projects/0").textValue()).isEqualTo("project-id");
    assertThat(claims.at("/resources/tunnels/scopes/clients/list").booleanValue()).isFalse();
    assertThat(claims.at("/resources/tunnels/scopes/tunnels/list/select/name").booleanValue())
        .isTrue();
    assertThat(claims.get("permissions")).hasSize(1);
    assertThatThrownBy(() -> EngineTokenGrant.forProject("p").build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> EngineTokenGrant.forProject("p").listClients("unknown"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
