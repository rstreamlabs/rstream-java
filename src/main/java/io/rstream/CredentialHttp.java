package io.rstream;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;

final class CredentialHttp {
  static final Duration TIMEOUT = Duration.ofSeconds(5);

  private CredentialHttp() {}

  static SSLContext trust() {
    return TlsSupport.context(TlsOptions.builder().build(), false);
  }

  static URI authority(String base) {
    var uri = URI.create(base);
    if (!"https".equalsIgnoreCase(uri.getScheme())
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || uri.getRawQuery() != null
        || uri.getRawFragment() != null)
      throw new IllegalArgumentException("Credentials require an HTTPS authority.");
    return uri;
  }

  static final class Unavailable extends IOException {
    Unavailable(String message, Throwable cause) {
      super(message, cause);
    }
  }

  static JsonNode post(
      EngineRequest request,
      URI uri,
      SSLContext tls,
      String peer,
      Map<String, String> headers,
      String token,
      Map<String, Object> body)
      throws IOException {
    return EngineJson.parse(exchange(request, uri, tls, peer, headers, token, body));
  }

  static String publicKey(EngineRequest request, URI uri) throws IOException {
    return new String(
            exchange(request, uri, trust(), null, Map.of(), null, null), StandardCharsets.US_ASCII)
        .strip();
  }

  private static byte[] exchange(
      EngineRequest request,
      URI uri,
      SSLContext tls,
      String peer,
      Map<String, String> headers,
      String token,
      Map<String, Object> body)
      throws IOException {
    var connection =
        request.open(
            uri,
            tls,
            peer,
            TIMEOUT,
            TIMEOUT,
            token,
            body == null ? "text/plain" : "application/json");
    try {
      headers.forEach(connection::setRequestProperty);
      if (body != null) {
        var bytes = EngineJson.JSON.writeValueAsBytes(body);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(bytes.length);
        connection.setRequestProperty("Content-Type", "application/json");
        try (var stream = connection.getOutputStream()) {
          stream.write(bytes);
        }
      }
      var status = connection.getResponseCode();
      if (status == 502 || status == 503 || status == 504)
        throw new Unavailable("Credential authority returned HTTP " + status + ".", null);
      if (status < 200 || status >= 300)
        throw new RstreamException(
            "Credential authority returned HTTP " + status + ".", "ERR_RSTREAM_CREDENTIAL_HTTP");
      try (var stream = connection.getInputStream()) {
        return EngineRequest.read(stream, body == null ? 8192 : 16384);
      }
    } catch (java.net.SocketTimeoutException
        | java.net.UnknownHostException
        | java.net.SocketException e) {
      if (request.isClosed() || Thread.currentThread().isInterrupted())
        throw new java.io.InterruptedIOException("Credential request cancelled.");
      for (Throwable cause = e; cause != null; cause = cause.getCause())
        if (cause instanceof SSLException tlsError) throw tlsError;
      throw new Unavailable("Credential authority unavailable.", e);
    } finally {
      connection.disconnect();
    }
  }
}
