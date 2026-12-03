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
    try (var client = new RstreamClient(options().tls(tls).build())) {
      assertThat(client.inventory().listClients()).isEmpty();
      assertThat(client.inventory().listClients()).isEmpty();
      assertThat(calls.get()).isOne();
    } finally {
      protectedServer.stop(0);
    }
  }
}
