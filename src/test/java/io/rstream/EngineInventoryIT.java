package io.rstream;

import static org.assertj.core.api.Assertions.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsExchange;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.ExtendedSSLSession;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class EngineInventoryIT {
  @TempDir Path temp;
  HttpsServer server;
  SSLContext context;

  @BeforeEach
  void start() throws Exception {
    context = TestTls.serverContext(temp);
    server = server(false);
  }

  HttpsServer server(boolean mutual) throws Exception {
    var listener = HttpsServer.create(new InetSocketAddress("localhost", 0), 0);
    listener.setHttpsConfigurator(
        new HttpsConfigurator(context) {
          public void configure(HttpsParameters parameters) {
            var tls = getSSLContext().getDefaultSSLParameters();
            if (mutual) tls.setNeedClientAuth(true);
            else tls.setWantClientAuth(true);
            parameters.setSSLParameters(tls);
          }
        });
    listener.start();
    return listener;
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  ClientOptions.Builder options() {
    return ClientOptions.builder()
        .readConfigFile(false)
        .engine("localhost:" + server.getAddress().getPort())
        .apiUrl("http://127.0.0.1:1")
        .tls(TlsOptions.builder().caFile(temp.resolve("server.crt").toString()).build());
  }

  static void json(HttpExchange x, int status, String value) throws java.io.IOException {
    try (x) {
      x.getResponseHeaders().set("Content-Type", "application/json");
      var body = value.getBytes(StandardCharsets.UTF_8);
      x.sendResponseHeaders(status, body.length);
      x.getResponseBody().write(body);
    }
  }

  static String frame(String type, String body) {
    return "data: {\"type\":\"" + type + "\",\"object\":" + body + "}\n\n";
  }

  static String snapshot(String clients, String tunnels) {
    return frame(
        "state.initial",
        "{\"snapshot_at\":\"2026-01-01T00:00:00Z\",\"clients\":"
            + clients
            + ",\"tunnels\":"
            + tunnels
            + "}");
  }

  @Test
  void inventoryNegotiatesHttpAndNamesTheEngineDuringTls() throws Exception {
    try (var socket =
        (SSLServerSocket)
            context
                .getServerSocketFactory()
                .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
      var params = socket.getSSLParameters();
      params.setApplicationProtocols(new String[] {"http/1.1"});
      socket.setSSLParameters(params);
      var accepted =
          CompletableFuture.runAsync(
              () -> {
                try (var client = (SSLSocket) socket.accept()) {
                  client.setSoTimeout(3000);
                  client.startHandshake();
                  assertThat(client.getApplicationProtocol()).isEqualTo("http/1.1");
                  assertThat(((ExtendedSSLSession) client.getSession()).getRequestedServerNames())
                      .contains(new SNIHostName("localhost"));
                  var input =
                      new java.io.BufferedReader(
                          new java.io.InputStreamReader(
                              client.getInputStream(), StandardCharsets.US_ASCII));
                  String line;
                  do {
                    line = input.readLine();
                  } while (line != null && !line.isEmpty());
                  client
                      .getOutputStream()
                      .write(
                          "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n[]"
                              .getBytes(StandardCharsets.US_ASCII));
                } catch (java.io.IOException e) {
                  throw new java.io.UncheckedIOException(e);
                }
              });
      var tls =
          TlsOptions.builder()
              .serverName("localhost")
              .caFile(temp.resolve("server.crt").toString())
              .build();
      try (var client =
          new RstreamClient(
              options()
                  .engine("127.0.0.1:" + socket.getLocalPort())
                  .tls(tls)
                  .token("test")
                  .build())) {
        assertThat(client.inventory().listTunnels(TunnelFilter.online(), 1)).isEmpty();
      } finally {
        accepted.get(5, TimeUnit.SECONDS);
      }
    }
  }

  @Test
  void reconnectReplacesStateAndKeepsProjectedRowsAndArrivalOrder() throws Exception {
    var connections = new AtomicInteger();
    var release = new CountDownLatch(1);
    server.createContext(
        "/api/sse",
        x -> {
          try (x) {
            if (!"Bearer test".equals(x.getRequestHeaders().getFirst("Authorization"))
                || !x.getRequestURI().getQuery().contains("\"status\":\"online\"")) {
              x.sendResponseHeaders(403, -1);
              return;
            }
            x.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            x.sendResponseHeaders(200, 0);
            var body = x.getResponseBody();
            int n = connections.incrementAndGet();
            var data =
                n == 1
                    ? snapshot("[{\"id\":\"other\"}]", "[{\"id\":\"a\",\"status\":\"online\"}]")
                        + frame("client.updated", "{\"id\":\"other\"}")
                        + frame("tunnel.updated", "{\"id\":\"a\",\"name\":\"new\"}")
                        + frame("tunnel.created", "{\"id\":\"b\"}")
                        + frame("tunnel.deleted", "{\"id\":\"a\"}")
                    : snapshot("[]", "[{\"name\":\"same\"},{\"name\":\"same\"}]");
            body.write(data.getBytes(StandardCharsets.UTF_8));
            body.flush();
            if (n > 1)
              try {
                release.await(10, TimeUnit.SECONDS);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
          }
        });
    var rows = new LinkedBlockingQueue<InventorySnapshot>();
    try (var client = new RstreamClient(options().token("test").build())) {
      var watch =
          client.inventory().watch(InventoryFilter.tunnels(TunnelFilter.online()), rows::add);
      var first = rows.poll(6, TimeUnit.SECONDS);
      assertThat(first).isNotNull();
      assertThat(first.clients()).isEmpty();
      assertThat(first.tunnels()).extracting(ListedTunnel::id).containsExactly("a");
      assertThat(rows.poll(3, TimeUnit.SECONDS).tunnels().get(0).name()).isEqualTo("new");
      assertThat(rows.poll(3, TimeUnit.SECONDS).tunnels()).hasSize(2);
      assertThat(rows.poll(3, TimeUnit.SECONDS).tunnels())
          .extracting(ListedTunnel::id)
          .containsExactly("b");
      assertThat(rows.poll(3, TimeUnit.SECONDS).stale()).isTrue();
      var after = rows.poll(3, TimeUnit.SECONDS);
      assertThat(after.stale()).isFalse();
      assertThat(after.tunnels()).extracting(ListedTunnel::name).containsExactly("same", "same");
      watch.close();
      watch.done().get(2, TimeUnit.SECONDS);
      assertThat(connections.get()).isEqualTo(2);
    } finally {
      release.countDown();
    }
  }

  @Test
  void listsAndErrorsUseTheSelectedEngine() throws Exception {
    var calls = new AtomicInteger();
    server.createContext(
        "/api/clients",
        x -> {
          calls.incrementAndGet();
          json(x, 200, "[{\"id\":\"c\",\"status\":\"online\",\"labels\":{\"k\":\"v\"}}]");
        });
    server.createContext(
        "/api/tunnels",
        x ->
            json(
                x,
                200,
                "[{\"name\":\"private\",\"publish\":false,\"protocol\":\"webtty\",\"creation_date\":\"2026-01-01T00:00:00Z\"}]"));
    server.createContext(
        "/api/sse",
        x -> {
          calls.incrementAndGet();
          json(x, 403, "{}");
        });
    try (var client = new RstreamClient(options().token("test").build())) {
      var api = client.inventory();
      assertThat(
              api.listClientsAsync(ClientFilter.online()).get(4, TimeUnit.SECONDS).get(0).labels())
          .containsEntry("k", "v");
      var tunnel = api.listTunnels().get(0);
      assertThat(tunnel.id()).isNull();
      assertThat(tunnel.publish()).isFalse();
      assertThat(tunnel.creationDate()).isNotNull();
      try (var watch = api.watch(InventoryFilter.all(), event -> fail("unexpected event"))) {
        assertThatThrownBy(() -> watch.done().get(4, TimeUnit.SECONDS))
            .hasCauseInstanceOf(EngineHttpException.class)
            .cause()
            .extracting("statusCode")
            .isEqualTo(403);
      }
      assertThat(calls.get()).isEqualTo(2);
    }
  }

  @Test
  void engineAddressAloneCannotIdentifyLocalTurnProject() throws Exception {
    try (var input = getClass().getResourceAsStream("/local-turn-v1.json")) {
      var vector = EngineJson.parse(input.readAllBytes());
      var token = vector.path("pat").path("token").textValue();
      var calls = new AtomicInteger();
      server.createContext(
          "/api/turn-server/credentials",
          exchange -> {
            calls.incrementAndGet();
            json(
                exchange,
                ("Bearer " + token).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                    ? 200
                    : 403,
                "{\"username\":\"issued\",\"credential\":\"proof\",\"urls\":[\"turn:localhost:3478\"],\"ttl\":60}");
          });
      var relay =
          new TurnRelay(vector.path("domain").textValue(), vector.path("realm").textValue());
      try (var client = new RstreamClient(options().token(token).build())) {
        assertThat(
                client.createTurnCredentials(TurnOptions.builder().relay(relay).build()).username())
            .isEqualTo("issued");
      }
      assertThat(calls.get()).isEqualTo(1);
    }
  }

  @Test
  void bearerOnlyEngineAndManagedTransientFallback() throws Exception {
    var count = new AtomicInteger();
    server.createContext(
        "/api/turn-server/credentials",
        x -> {
          var body = EngineJson.parse(x.getRequestBody().readAllBytes());
          boolean valid =
              "POST".equals(x.getRequestMethod())
                  && "Bearer fixture".equals(x.getRequestHeaders().getFirst("Authorization"))
                  && body.get("ttlSeconds").intValue() == 60;
          count.incrementAndGet();
          json(
              x,
              valid ? 200 : 400,
              "{\"username\":\"issued\",\"credential\":\"proof\",\"urls\":[\"turn:localhost:3478\"],\"ttl\":60}");
        });
    var opts = TurnOptions.builder().lifetime(java.time.Duration.ofMinutes(1)).build();
    try (var client = new RstreamClient(options().token("fixture").build())) {
      assertThat(client.createTurnCredentials(opts).username()).isEqualTo("issued");
    }
    int port;
    try (var temporary = new java.net.ServerSocket(0)) {
      port = temporary.getLocalPort();
    }

    try (var client =
        new RstreamClient(
            options()
                .token("fixture")
                .projectEndpoint("localhost")
                .apiUrl("https://127.0.0.1:" + port)
                .build())) {
      assertThat(client.createTurnCredentials(opts).lifetime())
          .isEqualTo(java.time.Duration.ofSeconds(60));
    }
    assertThat(count.get()).isEqualTo(2);
  }

  @Test
  @org.junit.jupiter.api.parallel.ResourceLock(
      org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
  void managedIssuanceAndDelegationRespectAuthorityAndPolicy() throws Exception {
    var status = new AtomicInteger(200);
    var engineCalls = new AtomicInteger();
    server.createContext(
        "/api/projects/tunnels/resolve/localhost/turn-server/credentials",
        x -> {
          var ok =
              "Bearer parent".equals(x.getRequestHeaders().getFirst("Authorization"))
                  && "POST".equals(x.getRequestMethod());
          json(
              x,
              ok ? status.get() : 400,
              "{\"username\":\"issued\",\"credential\":\"proof\",\"urls\":[\"turn:localhost\"],\"ttl\":60}");
        });
    server.createContext(
        "/api/tokens",
        x -> {
          var body = EngineJson.parse(x.getRequestBody().readAllBytes());
          boolean valid =
              "POST".equals(x.getRequestMethod())
                  && "Bearer parent".equals(x.getRequestHeaders().getFirst("Authorization"))
                  && "project-id".equals(body.at("/resources/tunnels/projects/0").textValue())
                  && body.path("expires_in").intValue() == 30;
          json(x, valid ? 201 : 400, "{\"token\":\"delegated\"}");
        });
    server.createContext(
        "/api/turn-server/credentials",
        x -> {
          engineCalls.incrementAndGet();
          json(x, 500, "{}");
        });
    String trust = "javax.net.ssl.trustStore", password = "javax.net.ssl.trustStorePassword";
    var saved = System.getProperty(trust);
    var savedPassword = System.getProperty(password);
    try {
      System.setProperty(trust, temp.resolve("server.p12").toString());
      System.setProperty(password, "changeit");
      var url = "https://localhost:" + server.getAddress().getPort();
      var api = new RstreamApiClient(url, "parent");
      var issuer =
          ConfigResolver.tokenIssuer(
              java.util.Map.of(
                  "RSTREAM_API_URL",
                  url,
                  "RSTREAM_AUTHENTICATION_TOKEN",
                  "parent",
                  "RSTREAM_CONFIG",
                  temp.resolve("empty.yaml").toString()));
      assertThat(
              issuer.createToken(
                  EngineTokenGrant.forProject("project-id").listTunnels("id").build(),
                  java.time.Duration.ofSeconds(30)))
          .isEqualTo("delegated");
      assertThat(
              api.createToken(
                  EngineTokenGrant.forProject("project-id").listTunnels("id").build(),
                  java.time.Duration.ofSeconds(30)))
          .isEqualTo("delegated");
      try (var client =
          new RstreamClient(
              options().apiUrl(url).projectEndpoint("localhost").token("parent").build())) {
        assertThat(client.createTurnCredentials().username()).isEqualTo("issued");
        status.set(503);
        assertThatThrownBy(
                () ->
                    client.createTurnCredentials(
                        TurnOptions.builder().mode(TurnOptions.Mode.CONTROL_PLANE).build()))
            .isInstanceOf(RstreamException.class);
        assertThat(engineCalls.get()).isZero();
        status.set(403);
        assertThatThrownBy(client::createTurnCredentials)
            .isInstanceOf(RstreamException.class)
            .hasMessageContaining("403");
        assertThat(engineCalls.get()).isZero();
        assertThatThrownBy(
                () ->
                    client.createTurnCredentials(
                        TurnOptions.builder().mode(TurnOptions.Mode.ENGINE).build()))
            .isInstanceOf(RstreamException.class)
            .hasMessageContaining("500");
        assertThat(engineCalls.get()).isOne();
      }
    } finally {
      if (saved != null) System.setProperty(trust, saved);
      else System.clearProperty(trust);
      if (savedPassword != null) System.setProperty(password, savedPassword);
      else System.clearProperty(password);
    }
  }

  @Test
  void certificateDiscoveryIsAnonymousAndCachesOnlyTheValidatedTarget() throws Exception {
    var protectedServer = server(true);
    var calls = new AtomicInteger();
    var keystore = KeyStore.getInstance("PKCS12");
    try (var in = Files.newInputStream(temp.resolve("server.p12"))) {
      keystore.load(in, "changeit".toCharArray());
    }
    var key = keystore.getKey("server", "changeit".toCharArray());
    var pem = temp.resolve("client.key");
    // Export this test's newly generated PKCS#8 key to the temporary directory.
    Files.write(
        pem,
        List.of(
            "-----BEGIN PRIVATE KEY-----", // gitleaks:allow -- PEM delimiter for an ephemeral test
            // key
            Base64.getMimeEncoder().encodeToString(key.getEncoded()),
            "-----END PRIVATE KEY-----"));
    protectedServer.createContext(
        "/api/turn-server/credentials",
        x -> {
          boolean ok =
              "POST".equals(x.getRequestMethod())
                  && !x.getRequestHeaders().containsKey("Authorization");
          json(
              x,
              ok ? 200 : 400,
              "{\"username\":\"issued\",\"credential\":\"proof\",\"urls\":[\"turn:localhost:3478\"],\"ttl\":60}");
        });
    protectedServer.createContext(
        "/api/clients",
        x -> json(x, x.getRequestHeaders().containsKey("Authorization") ? 400 : 200, "[]"));
    server.createContext(
        "/.well-known/rstream/engine",
        x -> {
          calls.incrementAndGet();
          if (x.getRequestHeaders().containsKey("Authorization")) {
            json(x, 400, "{}");
            return;
          }
          try {
            ((HttpsExchange) x).getSSLSession().getPeerCertificates();
            json(x, 400, "{}");
            return;
          } catch (SSLPeerUnverifiedException anonymous) {
          }
          x.getResponseHeaders().set("Cache-Control", "max-age=300");
          json(
              x,
              200,
              "{\"projectEndpoint\":\"localhost\",\"version\":1,\"capabilities\":[\"engine-api-mtls\"],\"mtlsApiUrl\":\"https://localhost:"
                  + protectedServer.getAddress().getPort()
                  + "/api\"}");
        });
    var cert = temp.resolve("server.crt").toString();
    var tls = TlsOptions.builder().certFile(cert).caFile(cert).keyFile(pem.toString()).build();
    try (var client = new RstreamClient(options().noToken(true).tls(tls).build())) {
      assertThat(client.inventory().listClients()).isEmpty();
      assertThat(client.inventory().listClients()).isEmpty();
      assertThat(client.createTurnCredentials().username()).isEqualTo("issued");
      assertThat(calls.get()).isOne();
    } finally {
      protectedServer.stop(0);
    }
  }
}
