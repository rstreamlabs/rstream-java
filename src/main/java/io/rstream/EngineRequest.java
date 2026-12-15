package io.rstream;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** Owns the socket so cancellation can interrupt both a TLS handshake and a blocked stream read. */
final class EngineRequest implements AutoCloseable {
  private Socket socket;
  private boolean closed;

  private synchronized <T extends Socket> T track(T value) throws IOException {
    if (closed) {
      value.close();
      throw new InterruptedIOException("Engine request closed.");
    }
    socket = value;
    return value;
  }

  synchronized boolean isClosed() {
    return closed;
  }

  @Override
  public void close() {
    Socket active;
    synchronized (this) {
      closed = true;
      active = socket;
      socket = null;
    }
    if (active != null)
      try {
        active.close();
      } catch (IOException ignored) {
      }
  }

  HttpsURLConnection open(
      URI uri,
      SSLContext tls,
      String serverName,
      Duration connect,
      Duration read,
      String token,
      String accept)
      throws IOException {
    var connection = (HttpsURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
    connection.setInstanceFollowRedirects(false);
    connection.setUseCaches(false);
    connection.setConnectTimeout(millis(connect));
    connection.setReadTimeout(millis(read));
    var peer = serverName == null || serverName.isBlank() ? uri.getHost() : serverName;
    connection.setSSLSocketFactory(new Factory(tls.getSocketFactory(), peer, millis(connect)));
    if (!peer.equalsIgnoreCase(uri.getHost())) {
      // The factory verifies this explicit TLS identity during the handshake.
      connection.setHostnameVerifier(
          (host, session) -> peer.equalsIgnoreCase(session.getPeerHost()));
    }
    connection.setRequestProperty("Accept", accept);
    connection.setRequestProperty("Connection", "close");
    if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
    return connection;
  }

  private static int millis(Duration value) {
    return (int) Math.max(1, Math.min(Integer.MAX_VALUE, value.toMillis()));
  }

  static byte[] read(InputStream body, int max) throws IOException {
    var bytes = body.readNBytes(max + 1);
    if (bytes.length > max) throw EngineJson.invalid("Engine response exceeds its size limit.");
    return bytes;
  }

  static void check(HttpsURLConnection connection) throws IOException {
    int status = connection.getResponseCode();
    if (status != 200) throw new EngineHttpException(status, connection.getURL().getPath());
  }

  private final class Factory extends SSLSocketFactory {
    private final SSLSocketFactory delegate;
    private final String peer;

    private final int timeoutMillis;

    Factory(SSLSocketFactory delegate, String peer, int timeoutMillis) {
      this.timeoutMillis = timeoutMillis;
      this.delegate = delegate;
      this.peer = peer;
    }

    @Override
    public String[] getDefaultCipherSuites() {
      return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
      return delegate.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
      return track(new Socket());
    }

    @Override
    public Socket createSocket(Socket plain, String host, int port, boolean autoClose)
        throws IOException {
      var tls = (SSLSocket) delegate.createSocket(plain, peer, port, autoClose);
      var parameters = tls.getSSLParameters();
      parameters.setApplicationProtocols(new String[] {"http/1.1"});
      TlsSupport.setServerName(parameters, peer);
      parameters.setEndpointIdentificationAlgorithm("HTTPS");
      tls.setSSLParameters(parameters);
      return track(tls);
    }

    private Socket connect(InetSocketAddress remote, InetSocketAddress local) throws IOException {
      var plain = createSocket();
      if (local != null) plain.bind(local);
      plain.connect(remote, timeoutMillis);
      return createSocket(plain, remote.getHostString(), remote.getPort(), true);
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
      return connect(new InetSocketAddress(host, port), null);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
      return connect(new InetSocketAddress(host, port), null);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress local, int localPort)
        throws IOException {
      return connect(new InetSocketAddress(host, port), new InetSocketAddress(local, localPort));
    }

    @Override
    public Socket createSocket(InetAddress host, int port, InetAddress local, int localPort)
        throws IOException {
      return connect(new InetSocketAddress(host, port), new InetSocketAddress(local, localPort));
    }
  }
}
