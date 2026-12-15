package io.rstream;

import static org.assertj.core.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class BackendCredentialsTest {
  @Test
  void usesTheAllocationHintOnlyWhenPermissionsAreAbsent() {
    var relay = new TurnRelay("relay.example.test", "realm.example.test");
    var ttl = Duration.ofMinutes(1);
    var hint = "{\"rstream_turn_relay_allocate\":true}";
    var token = personalToken(hint, "");
    var derived = LocalTurn.personal(token, "project", relay, ttl, 1000);
    assertThat(derived).isNotNull();
    assertThat(derived.username()).isEqualTo("v1:1030:pat:project:token-1");
    for (String invalid :
        new String[] {
          personalToken("{\"rstream_turn_relay_allocate\":false}", ""),
          personalToken("{\"rstream_turn_relay_allocate\":\"true\"}", ""),
          personalToken("{}", ",\"turn_relay_allocate\":true"),
          personalToken(hint, ",\"permissions\":[]"),
          personalToken("invalid", "")
        }) {
      assertThat(LocalTurn.personal(invalid, "project", relay, ttl, 1000)).isNull();
    }
  }

  private static String personalToken(String header, String extraClaims) {
    var payload =
        """
        {"type":"pat","token_endpoint":"token-1","exp":1030%s}
        """
            .formatted(extraClaims);
    var encoder = Base64.getUrlEncoder().withoutPadding();
    return encoder.encodeToString(header.getBytes(StandardCharsets.UTF_8))
        + "."
        + encoder.encodeToString(payload.getBytes(StandardCharsets.UTF_8))
        + ".proof";
  }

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
    var env =
        Map.of(
            "RSTREAM_CLIENT_ID",
            "identity",
            "RSTREAM_CLIENT_SECRET",
            HexFormat.of().formatHex(pair.getPrivate().getEncoded()),
            "RSTREAM_API_URL",
            "offline");
    var issuer = ConfigResolver.tokenIssuer(env);
    var parts = issuer.createToken(grant, Duration.ofMinutes(1)).split("\\.");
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

  @Test
  void rejectsAmbiguousOrUnboundEngineCredentials(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) {
    assertThatThrownBy(() -> ConfigResolver.tokenIssuer(Map.of("RSTREAM_CLIENT_ID", "id")))
        .isInstanceOf(ConfigurationException.class);
    assertThatThrownBy(
            () ->
                ConfigResolver.tokenIssuer(
                    Map.of(
                        "RSTREAM_CLIENT_ID",
                        "id",
                        "RSTREAM_CLIENT_SECRET",
                        "bad",
                        "RSTREAM_AUTHENTICATION_TOKEN",
                        "device")))
        .isInstanceOf(ConfigurationException.class);
    assertThatThrownBy(
            () ->
                ConfigResolver.tokenIssuer(
                    Map.of(
                        "RSTREAM_CONFIG",
                        temp.resolve("missing.yaml").toString(),
                        "RSTREAM_ENGINE",
                        "edge.example:443",
                        "RSTREAM_AUTHENTICATION_TOKEN",
                        "device")))
        .isInstanceOf(ConfigurationException.class)
        .hasMessageContaining("RSTREAM_API_URL");
  }

  @Test
  void requiresLinkedContextForDelegation(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)
      throws Exception {
    var file = temp.resolve("config.yaml");
    var env = Map.of("RSTREAM_CONFIG", file.toString());
    var config =
        """
        defaults:
          context:
            name: device
        contexts:
          - name: device
            engine: p.example.test:443
            projectEndpoint: p
            auth:
              token:
                storage:
                  kind: inline
                  value: device
        """;
    java.nio.file.Files.writeString(file, config);
    assertThatThrownBy(() -> ConfigResolver.tokenIssuer(env))
        .hasMessageContaining("RSTREAM_API_URL");
    java.nio.file.Files.writeString(file, config + "    apiUrl: https://managed.example.test\n");
    assertThat(ConfigResolver.tokenIssuer(env)).isNotNull();
  }

  @Test
  void bearerOverrideDoesNotInheritTheSavedTurnAuthority(
      @org.junit.jupiter.api.io.TempDir java.nio.file.Path directory) throws Exception {
    var file = directory.resolve("config.yaml");
    java.nio.file.Files.writeString(
        file,
        """
        defaults:
          context:
            name: saved
        contexts:
          - name: saved
            projectEndpoint: device
            apiUrl: https://127.0.0.1:1
        """);
    var scheduler = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    try {
      for (boolean fromEnv : new boolean[] {false, true}) {
        var config =
            ConfigResolver.resolve(
                ClientOptions.builder()
                    .configPath(file.toString())
                    .token(fromEnv ? null : "device")
                    .build(),
                fromEnv ? Map.of("RSTREAM_AUTHENTICATION_TOKEN", "device") : Map.of());
        assertThat(config.apiUrl()).isEqualTo("https://127.0.0.1:1");
        assertThat(config.managedIdentity()).isFalse();
        try (var service = new TurnService(config, scheduler, () -> fail("unexpected discovery"))) {
          assertThatThrownBy(() -> service.create(TurnOptions.builder().build(), null))
              .isInstanceOf(IllegalArgumentException.class)
              .hasMessageContaining("Engine address");
        }
      }
    } finally {
      scheduler.shutdownNow();
    }
  }

  @Test
  void localTurnNeverFetchesKeysOrIssuesRemotely() throws Exception {
    try (var input = getClass().getResourceAsStream("/local-turn-v1.json");
        var client =
            new RstreamClient(
                ClientOptions.builder()
                    .readConfigFile(false)
                    .apiUrl("https://127.0.0.1:1")
                    .projectEndpoint("project")
                    .noToken(true)
                    .build())) {
      var vector = EngineJson.parse(input.readAllBytes());
      var app = vector.get("app");
      var options =
          TurnOptions.builder()
              .mode(TurnOptions.Mode.LOCAL)
              .application(
                  new ApplicationCredentials(
                      app.get("clientId").textValue(), app.get("clientSecret").textValue()))
              .relay(
                  new TurnRelay(vector.get("domain").textValue(), vector.get("realm").textValue()));
      assertThatThrownBy(() -> client.createTurnCredentials(options.build()))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Local TURN");
      var result =
          client.createTurnCredentials(
              options.serverPublicKeyHex(app.get("serverPublicKeyHex").textValue()).build());
      assertThat(result.username()).contains(":app:project:");
    }
  }
}
