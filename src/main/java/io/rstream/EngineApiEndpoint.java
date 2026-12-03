package io.rstream;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import javax.net.ssl.SSLContext;

final class EngineApiEndpoint {
  private static final Duration DISCOVERY_TIMEOUT = Duration.ofSeconds(5);
  private final String serverName;
  private final boolean certificate;
  private final SSLContext trust;
  final SSLContext identity;
  final String token;
  private final Supplier<String> engine;
  private URI source;
  private Cache cached;
  private CompletableFuture<Cache> pending;

  EngineApiEndpoint(ResolvedClientOptions options, Supplier<String> engine) {
    var tls = options.tls();
    this.engine = engine;
    this.certificate = tls != null && tls.certFile() != null && !tls.certFile().isBlank();
    this.serverName = tls == null ? null : tls.serverName();
    this.token = options.noToken() ? null : options.token();
    if (token == null && !certificate)
      throw new ConfigurationException(
          "Engine inventory requires a token or mTLS identity.", "ERR_RSTREAM_AUTH_REQUIRED");
    var ca = tls == null ? null : tls.caFile();
    trust = TlsSupport.context(TlsOptions.builder().caFile(ca).build(), false);
    identity =
        certificate
            ? TlsSupport.context(
                TlsOptions.builder()
                    .caFile(ca)
                    .certFile(tls.certFile())
                    .keyFile(tls.keyFile())
                    .build(),
                true)
            : trust;
  }

  String peerName() {
    return certificate ? null : serverName;
  }

  private URI source() {
    synchronized (this) {
      if (source != null) return source;
    }
    var selected = URI.create("https://" + EngineAddress.parse(engine.get()).authority());
    synchronized (this) {
      if (source == null) source = selected;
      return source;
    }
  }

  URI resolve(EngineRequest request) throws IOException {
    var origin = source();
    if (!certificate) return origin.resolve("/api");
    CompletableFuture<Cache> flight;
    boolean owner;
    synchronized (this) {
      if (cached != null && System.nanoTime() - cached.expires() < 0) return cached.target();
      owner = pending == null;
      if (owner) pending = new CompletableFuture<>();
      flight = pending;
    }
    if (!owner) {
      try {
        return flight.get().target();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new java.io.InterruptedIOException("Engine discovery interrupted.");
      } catch (ExecutionException e) {
        if (e.getCause() instanceof IOException io) throw io;
        if (e.getCause() instanceof RuntimeException err) throw err;
        throw new IOException(e.getCause());
      }
    }
    try {
      var found = discover(request, origin);
      synchronized (this) {
        cached = found;
      }
      flight.complete(found);
      return found.target();
    } catch (IOException | RuntimeException e) {
      flight.completeExceptionally(e);
      throw e;
    } finally {
      synchronized (this) {
        pending = null;
      }
    }
  }

  private record Cache(URI target, long expires) {}

  private Cache discover(EngineRequest request, URI origin) throws IOException {
    var conn =
        request.open(
            origin.resolve("/.well-known/rstream/engine"),
            trust,
            serverName,
            DISCOVERY_TIMEOUT,
            DISCOVERY_TIMEOUT,
            null,
            "application/json");
    try {
      EngineRequest.check(conn);
      try (var stream = conn.getInputStream()) {
        var target = target(EngineJson.parse(EngineRequest.read(stream, 16384)), origin);
        return new Cache(
            target,
            System.nanoTime()
                + Duration.ofSeconds(
                        lifetime(conn.getHeaderField("Cache-Control"), conn.getHeaderField("Age")))
                    .toNanos());
      }
    } finally {
      conn.disconnect();
    }
  }

  static URI target(JsonNode document, URI source) {
    var project = source.getHost().split("\\.", 2)[0];
    if (document == null
        || !document.path("version").isIntegralNumber()
        || !document.path("version").canConvertToInt()
        || document.path("version").intValue() != 1
        || !project.equalsIgnoreCase(document.path("projectEndpoint").textValue())
        || !document.path("capabilities").isArray()
        || !document.path("mtlsApiUrl").isTextual()) throw invalid();
    boolean available = false;
    for (var capability : document.path("capabilities")) {
      if (!capability.isTextual()) throw invalid();
      if ("engine-api-mtls".equals(capability.textValue())) available = true;
    }
    if (!available) throw invalid();
    URI target;
    try {
      target = URI.create(document.path("mtlsApiUrl").textValue());
    } catch (IllegalArgumentException e) {
      throw invalid();
    }
    if (!"https".equals(target.getScheme())
        || target.getHost() == null
        || !project.equalsIgnoreCase(target.getHost().split("\\.", 2)[0])
        || target.getRawUserInfo() != null
        || target.getRawQuery() != null
        || target.getRawFragment() != null
        || target.getRawAuthority().contains("%")
        || target.getPort() == 0
        || target.getPort() > 65535
        || !"/api".equals(target.getRawPath())) throw invalid();
    return target;
  }

  private static ProtocolException invalid() {
    return EngineJson.invalid("Invalid mTLS Engine API discovery document.");
  }

  static long lifetime(String controls, String age) {
    long ttl = 3600;
    for (var item : (controls == null ? "" : controls).toLowerCase(Locale.ROOT).split(",")) {
      var directive = item.trim();
      if (directive.equals("no-store") || directive.equals("no-cache")) return 0;
      if (directive.startsWith("max-age=")) {
        try {
          ttl = Math.min(86400, Long.parseLong(directive.substring(8)));
        } catch (NumberFormatException e) {
          return 0;
        }
      }
    }
    try {
      long elapsed = age == null ? 0 : Long.parseLong(age);
      return elapsed < 0 || ttl <= elapsed ? 0 : ttl - elapsed;
    } catch (NumberFormatException e) {
      return 0;
    }
  }
}
