package io.rstream;

import java.io.IOException;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import rstream.io_rstrm.protobuf.Rstream;

/** Open control channel used to create and manage tunnels. */
public final class ControlChannel implements AutoCloseable {
  private static final int MAX_ACTIVE_PROXY_CONNECTIONS = 256;
  private static final int MAX_QUEUED_PROXY_CONNECTIONS = 1_024;
  private final Socket socket;
  private final ResolvedClientOptions options;
  private final Duration heartbeatTimeout;
  private final ServerDetails serverDetails;
  private final ExecutorService executor;
  private final ScheduledExecutorService scheduler;
  private final Function<Rstream.ProxyConnReq, RstreamStream> openProxyConnection;
  private final Map<String, CompletableFuture<BytestreamTunnel>> pendingTunnels =
      new ConcurrentHashMap<>();
  private final Map<String, CompletableFuture<Void>> pendingCloses = new ConcurrentHashMap<>();
  private final Map<String, BytestreamTunnel> tunnels = new ConcurrentHashMap<>();
  private final Object writeLock = new Object();
  private final Object closeLock = new Object();
  private final Object proxyLock = new Object();
  private final ArrayDeque<Rstream.ProxyConnReq> proxyQueue = new ArrayDeque<>();
  private final Set<FutureTask<Void>> proxyTasks = new HashSet<>();
  private final CompletableFuture<Void> done = new CompletableFuture<>();
  private volatile ScheduledFuture<?> heartbeat;
  private volatile ScheduledFuture<?> livenessTimeout;
  private volatile long heartbeatSequence;
  private volatile long heartbeatAcknowledgement;
  private volatile boolean closing;
  private volatile boolean closed;

  ControlChannel(
      Socket socket,
      ResolvedClientOptions options,
      Duration heartbeatTimeout,
      ServerDetails serverDetails,
      ExecutorService executor,
      ScheduledExecutorService scheduler,
      Function<Rstream.ProxyConnReq, RstreamStream> openProxyConnection) {
    this.socket = socket;
    this.options = options;
    this.heartbeatTimeout = heartbeatTimeout;
    this.serverDetails = serverDetails;
    this.executor = executor;
    this.scheduler = scheduler;
    this.openProxyConnection = openProxyConnection;
    start();
  }

  public ServerDetails serverDetails() {
    return serverDetails;
  }

  public boolean closed() {
    return closed;
  }

  public CompletableFuture<Void> done() {
    return done;
  }

  public BytestreamTunnel createTunnel() {
    return createTunnel(CreateTunnelOptions.defaults());
  }

  public BytestreamTunnel createTunnel(CreateTunnelOptions options) {
    if (options.type() != null && options.type() != TunnelType.BYTESTREAM) {
      throw new UnsupportedFeatureException(
          "Only bytestream tunnels are supported by rstream-java.",
          "ERR_RSTREAM_UNSUPPORTED_TUNNEL");
    }
    return createBytestreamTunnel(options);
  }

  public CompletableFuture<BytestreamTunnel> createTunnelAsync(CreateTunnelOptions options) {
    return CompletableFuture.supplyAsync(() -> createTunnel(options), executor);
  }

  public CompletableFuture<BytestreamTunnel> createTunnelAsync() {
    return createTunnelAsync(CreateTunnelOptions.defaults());
  }

  public BytestreamTunnel createBytestreamTunnel(CreateTunnelOptions options) {
    var properties = normalizeBytestreamOptions(options);
    var guest = options.auth() == null ? null : options.auth().guest();
    if (guest != null) {
      if (properties.protocol() != TunnelProtocol.HTTP
          || Boolean.FALSE.equals(properties.publish())
          || Boolean.TRUE.equals(properties.rstreamAuth())
          || Boolean.TRUE.equals(options.auth().rstream())
          || Boolean.TRUE.equals(properties.mtlsAuth())
          || properties.tlsMode() == TlsMode.PASSTHROUGH
          || options.tokenAuth() != null
              && options.auth().token() != null
              && !options.tokenAuth().equals(options.auth().token()))
        throw new IllegalArgumentException(
            "Guest access requires published HTTP and compatible authentication.");
      if (serverDetails == null || !serverDetails.guestMethods().contains(guest.method()))
        throw new UnsupportedFeatureException(
            "The Engine does not advertise this guest method.", "ERR_RSTREAM_UNSUPPORTED_TUNNEL");
    }
    var requestId = UUID.randomUUID().toString();
    var pending = new CompletableFuture<BytestreamTunnel>();
    synchronized (closeLock) {
      if (closed || closing) {
        throw new RstreamException("Control channel is closed.", "ERR_RSTREAM_CONTROL_CLOSED");
      }
      pendingTunnels.put(requestId, pending);
    }
    var timeout =
        operationTimeout(
            pending,
            () -> pendingTunnels.remove(requestId),
            "Timed out waiting for the engine tunnel creation response.");
    try {
      write(Protocol.openTunnelRequest(requestId, properties, guest));
    } catch (RuntimeException error) {
      timeout.cancel(false);
      pendingTunnels.remove(requestId);
      throw error;
    }
    var tunnel = RstreamClient.await(pending);
    if (guest != null && !guest.method().equals(tunnel.properties().guestAuth())) {
      tunnel.close();
      throw new ProtocolException("Guest access was not confirmed.", "ERR_RSTREAM_PROTOCOL");
    }
    return tunnel;
  }

  public void closeTunnel(String tunnelId) {
    var tunnel = tunnels.get(tunnelId);
    if (tunnel == null || tunnel.closed()) return;
    CompletableFuture<Void> pending;
    var owner = false;
    synchronized (closeLock) {
      if (closed || closing || tunnel.closed()) return;
      pending = pendingCloses.get(tunnelId);
      if (pending == null) {
        pending = new CompletableFuture<>();
        pendingCloses.put(tunnelId, pending);
        owner = true;
      }
    }
    if (owner) {
      var timeout =
          operationTimeout(
              pending,
              () -> pendingCloses.remove(tunnelId),
              "Timed out waiting for the engine tunnel close response.");
      try {
        write(Protocol.closeTunnelRequest(tunnelId));
      } catch (RuntimeException error) {
        timeout.cancel(false);
        pendingCloses.remove(tunnelId);
        pending.completeExceptionally(error);
        throw error;
      }
    }
    RstreamClient.await(pending);
  }

  public CompletableFuture<Void> closeTunnelAsync(String tunnelId) {
    return CompletableFuture.runAsync(() -> closeTunnel(tunnelId), executor);
  }

  @Override
  public void close() {
    if (closed) return;
    ScheduledFuture<?> closeTimeout = null;
    var sendClose = false;
    synchronized (closeLock) {
      if (!closing && !closed) {
        closing = true;
        sendClose = true;
        closeTimeout =
            scheduler.schedule(
                () ->
                    finish(
                        RstreamClient.operationTimeout(
                            "Timed out waiting for the engine control-channel close response.",
                            null)),
                options.operationTimeout().toMillis(),
                TimeUnit.MILLISECONDS);
      }
    }
    if (sendClose) {
      try {
        write(Protocol.closeControlChannelRequest());
      } catch (RuntimeException error) {
        finish(error);
      }
    }
    try {
      RstreamClient.await(done);
    } finally {
      if (closeTimeout != null) closeTimeout.cancel(false);
    }
  }

  public CompletableFuture<Void> closeAsync() {
    return CompletableFuture.runAsync(this::close, executor);
  }

  void finish(Throwable error) {
    boolean preservePayloads;
    synchronized (closeLock) {
      if (closed) return;
      preservePayloads = !closing && preservePayloadsAfter(error);
      closed = true;
    }
    if (heartbeat != null) heartbeat.cancel(true);
    if (livenessTimeout != null) livenessTimeout.cancel(false);
    Set<FutureTask<Void>> tasks;
    synchronized (proxyLock) {
      tasks = Set.copyOf(proxyTasks);
      proxyTasks.clear();
      proxyQueue.clear();
    }
    tasks.forEach(task -> task.cancel(true));
    try {
      socket.close();
    } catch (IOException ignored) {
    }
    var closeError =
        error == null
            ? new RstreamException("Control channel closed.", "ERR_RSTREAM_CONTROL_CLOSED")
            : error;
    pendingTunnels.values().forEach(pending -> pending.completeExceptionally(closeError));
    pendingCloses.values().forEach(pending -> pending.completeExceptionally(closeError));
    tunnels.values().forEach(tunnel -> tunnel.onClose(closeError, preservePayloads));
    pendingTunnels.clear();
    pendingCloses.clear();
    tunnels.clear();
    if (error == null) done.complete(null);
    else done.completeExceptionally(error);
  }

  private void start() {
    if (options.heartbeat() && options.heartbeatInterval().toMillis() > 0) {
      scheduleHeartbeat(heartbeatTimeout.isZero() ? options.heartbeatInterval().toMillis() : 0);
    }
    if (!heartbeatTimeout.isZero()) armLivenessTimeout();
    executor.submit(this::readLoop);
  }

  private void readLoop() {
    try {
      while (!closed) {
        handleMessage(Protocol.readMessage(socket.getInputStream()));
        if (!closed && !heartbeatTimeout.isZero()) armLivenessTimeout();
      }
    } catch (Throwable error) {
      if (!closed) finish(error);
    }
  }

  private void handleMessage(Rstream.Message message) {
    if (message.hasOpenTunnelRsp()) {
      handleOpenTunnelResponse(message.getOpenTunnelRsp());
      return;
    }
    if (message.hasCloseTunnelRsp()) {
      handleCloseTunnelResponse(message.getCloseTunnelRsp().getTunnelId());
      return;
    }
    if (message.hasProxyConnReq()) {
      dispatchProxyConnectionRequest(message.getProxyConnReq());
      return;
    }
    if (message.hasHeartbeat()) {
      handleHeartbeat(message.getHeartbeat());
      return;
    }
    if (message.hasCloseControlChannelRsp()) finish(null);
  }

  private void handleOpenTunnelResponse(Rstream.OpenTunnelRsp response) {
    var pending = pendingTunnels.remove(response.getRequestId());
    if (pending == null) return;
    if (response.getPayloadCase() == Rstream.OpenTunnelRsp.PayloadCase.ERROR) {
      pending.completeExceptionally(Protocol.engineErrorFromPb(response.getError()));
      return;
    }
    if (response.getPayloadCase() != Rstream.OpenTunnelRsp.PayloadCase.TUNNEL_PROPERTIES) {
      pending.completeExceptionally(
          new ProtocolException("Engine returned an empty OpenTunnelRsp.", "ERR_RSTREAM_PROTOCOL"));
      return;
    }
    var properties = Protocol.tunnelPropertiesFromPb(response.getTunnelProperties());
    var tunnel = new BytestreamTunnel(this, properties, executor);
    synchronized (closeLock) {
      if (closed) {
        tunnel.onClose(
            new RstreamException("Control channel is closed.", "ERR_RSTREAM_CONTROL_CLOSED"));
        pending.completeExceptionally(
            new RstreamException("Control channel is closed.", "ERR_RSTREAM_CONTROL_CLOSED"));
        return;
      }
      tunnels.put(tunnel.id(), tunnel);
      pending.complete(tunnel);
    }
  }

  private void handleCloseTunnelResponse(String tunnelId) {
    var tunnel = tunnels.remove(tunnelId);
    if (tunnel != null) tunnel.onClose(null);
    var pending = pendingCloses.remove(tunnelId);
    if (pending != null) pending.complete(null);
  }

  private void handleHeartbeat(Rstream.Heartbeat message) {
    if (!options.heartbeat()) throw heartbeatProtocolError();
    if (heartbeatTimeout.isZero()) {
      if (message.getSequence() != 0 || message.getAcknowledgement() != 0)
        throw heartbeatProtocolError();
      return;
    }
    if (message.getSequence() != 0
        || message.getAcknowledgement() == 0
        || Long.compareUnsigned(message.getAcknowledgement(), heartbeatAcknowledgement) <= 0
        || Long.compareUnsigned(message.getAcknowledgement(), heartbeatSequence) > 0) {
      throw heartbeatProtocolError();
    }
    heartbeatAcknowledgement = message.getAcknowledgement();
  }

  private void dispatchProxyConnectionRequest(Rstream.ProxyConnReq request) {
    FutureTask<Void> task = null;
    var overloaded = false;
    synchronized (proxyLock) {
      if (closed) return;
      if (proxyTasks.size() >= MAX_ACTIVE_PROXY_CONNECTIONS) {
        if (proxyQueue.size() >= MAX_QUEUED_PROXY_CONNECTIONS) overloaded = true;
        else proxyQueue.addLast(request);
      } else {
        task =
            new FutureTask<>(() -> handleProxyConnectionRequest(request), null) {
              @Override
              protected void done() {
                proxyTaskDone(this);
              }
            };
        proxyTasks.add(task);
      }
    }
    if (overloaded) {
      finish(
          new RstreamException(
              "Control channel proxy queue is full.", "ERR_RSTREAM_CONTROL_OVERLOAD"));
      return;
    }
    if (task == null) return;
    try {
      executor.execute(task);
    } catch (RejectedExecutionException error) {
      synchronized (proxyLock) {
        proxyTasks.remove(task);
      }
      if (!closed) finish(error);
    }
  }

  private void proxyTaskDone(FutureTask<Void> task) {
    Throwable failure = null;
    try {
      task.get();
    } catch (CancellationException ignored) {
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      failure = error;
    } catch (ExecutionException error) {
      failure = error.getCause();
    }
    Rstream.ProxyConnReq next = null;
    synchronized (proxyLock) {
      proxyTasks.remove(task);
      if (!closed) next = proxyQueue.pollFirst();
    }
    if (failure != null && !closed) {
      finish(failure);
      return;
    }
    if (next != null) dispatchProxyConnectionRequest(next);
  }

  private void handleProxyConnectionRequest(Rstream.ProxyConnReq request) {
    var tunnel = tunnels.get(request.getTunnelId());
    if (tunnel == null) {
      write(
          Protocol.proxyConnectionResponse(
              request.getStreamId(), Protocol.errorToPb("Tunnel is not open on this client.")));
      return;
    }
    try {
      var stream = openProxyConnection.apply(request);
      if (closed) {
        stream.closeQuietly();
        return;
      }
      if (!tunnel.deliver(stream)) {
        write(
            Protocol.proxyConnectionResponse(
                request.getStreamId(), Protocol.errorToPb("Tunnel is closed.")));
        return;
      }
      write(Protocol.proxyConnectionResponse(request.getStreamId(), null));
    } catch (RuntimeException error) {
      write(
          Protocol.proxyConnectionResponse(
              request.getStreamId(), Protocol.errorToPb(error.getMessage())));
    }
  }

  private void write(Rstream.Message message) {
    if (closed) {
      throw new RstreamException("Control channel is closed.", "ERR_RSTREAM_CONTROL_CLOSED");
    }
    synchronized (writeLock) {
      if (closed) {
        throw new RstreamException("Control channel is closed.", "ERR_RSTREAM_CONTROL_CLOSED");
      }
      try {
        Protocol.writeMessage(socket.getOutputStream(), message);
      } catch (IOException error) {
        throw new RstreamException("Failed to write protocol message.", "ERR_RSTREAM_WRITE", error);
      }
    }
  }

  private void scheduleHeartbeat(long delayMillis) {
    synchronized (closeLock) {
      if (closed) return;
      heartbeat =
          scheduler.schedule(
              () -> {
                try {
                  executor.execute(this::sendHeartbeat);
                } catch (RejectedExecutionException error) {
                  if (!closed) finish(error);
                }
              },
              delayMillis,
              TimeUnit.MILLISECONDS);
    }
  }

  private void sendHeartbeat() {
    try {
      if (closed) return;
      if (heartbeatSequence == Long.MAX_VALUE) {
        throw new ProtocolException("Heartbeat sequence exhausted.", "ERR_RSTREAM_PROTOCOL");
      }
      heartbeatSequence++;
      write(
          heartbeatTimeout.isZero() ? Protocol.heartbeat() : Protocol.heartbeat(heartbeatSequence));
      scheduleHeartbeat(options.heartbeatInterval().toMillis());
    } catch (RuntimeException error) {
      if (!closed) finish(error);
    }
  }

  private void armLivenessTimeout() {
    synchronized (closeLock) {
      if (closed) return;
      if (livenessTimeout != null) livenessTimeout.cancel(false);
      livenessTimeout =
          scheduler.schedule(
              () ->
                  finish(
                      new RstreamException(
                          "Control channel liveness timeout expired.",
                          "ERR_RSTREAM_CONTROL_LIVENESS")),
              heartbeatTimeout.toMillis(),
              TimeUnit.MILLISECONDS);
    }
  }

  private static ProtocolException heartbeatProtocolError() {
    return new ProtocolException("Engine returned an invalid heartbeat.", "ERR_RSTREAM_PROTOCOL");
  }

  private static boolean preservePayloadsAfter(Throwable error) {
    if (error instanceof ProtocolException) return false;
    if (error instanceof RstreamException rstreamError
        && rstreamError.code().equals("ERR_RSTREAM_CONTROL_LIVENESS")) return true;
    for (var cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof IOException) return true;
    }
    return false;
  }

  private <T> ScheduledFuture<?> operationTimeout(
      CompletableFuture<T> pending, Runnable cleanup, String message) {
    var timeout =
        scheduler.schedule(
            () -> {
              cleanup.run();
              pending.completeExceptionally(RstreamClient.operationTimeout(message, null));
            },
            options.operationTimeout().toMillis(),
            TimeUnit.MILLISECONDS);
    pending.whenComplete((value, error) -> timeout.cancel(false));
    return timeout;
  }

  private static TunnelProperties normalizeBytestreamOptions(CreateTunnelOptions options) {
    if (options.httpCors() != null
        && (Boolean.FALSE.equals(options.publish())
            || options.protocol() != null && options.protocol() != TunnelProtocol.HTTP)) {
      throw new RstreamException(
          "CORS requires a published HTTP tunnel.", "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    if (options.httpVersion() == HttpVersion.H3) {
      throw new UnsupportedFeatureException(
          "HTTP/3 tunnels require datagram support, which rstream-java does not support.",
          "ERR_RSTREAM_UNSUPPORTED_TUNNEL");
    }
    if (Boolean.FALSE.equals(options.publish()) && hasPublicExposureOptions(options)) {
      throw new RstreamException(
          "Private tunnels do not accept public exposure options.",
          "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    if (options.port() != null && options.protocol() != TunnelProtocol.TCP) {
      throw new RstreamException(
          "A published port requires the TCP protocol.", "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    if (options.port() != null && (options.port() < 1 || options.port() > 65535)) {
      throw new RstreamException(
          "The published TCP port must be between 1 and 65535.",
          "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    if (options.protocol() == TunnelProtocol.TCP && Boolean.FALSE.equals(options.publish())) {
      throw new RstreamException(
          "TCP tunnels must be published.", "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    if (options.protocol() == TunnelProtocol.TCP
        && (options.hostname() != null
            || options.tlsMode() != null
            || !options.tlsAlpns().isEmpty()
            || options.tlsMinVersion() != null
            || !options.tlsCiphers().isEmpty()
            || options.mtlsAuth() != null
            || options.httpVersion() != null
            || options.upstreamTls() != null
            || options.tokenAuth() != null
            || options.rstreamAuth() != null
            || options.challengeMode() != null
            || options.auth() != null)) {
      throw new RstreamException(
          "TCP tunnels do not accept hostname, HTTP, TLS, or edge authentication options.",
          "ERR_RSTREAM_INVALID_TUNNEL_OPTIONS");
    }
    var auth = options.auth();
    var tokenAuth =
        options.tokenAuth() != null ? options.tokenAuth() : auth == null ? null : auth.token();
    var rstreamAuth =
        options.rstreamAuth() != null
            ? options.rstreamAuth()
            : auth == null ? null : auth.rstream();
    var challengeMode =
        options.challengeMode() != null
            ? options.challengeMode()
            : auth == null ? null : auth.challenge();
    var publish = options.protocol() == TunnelProtocol.TCP ? Boolean.TRUE : options.publish();
    return TunnelProperties.builder()
        .name(options.name())
        .type(TunnelType.BYTESTREAM)
        .publish(publish)
        .protocol(options.protocol())
        .labels(options.labels())
        .geoIp(options.geoIp())
        .trustedIps(options.trustedIps())
        .tlsMode(options.tlsMode())
        .tlsAlpns(options.tlsAlpns())
        .tlsMinVersion(options.tlsMinVersion())
        .tlsCiphers(options.tlsCiphers())
        .mtlsAuth(options.mtlsAuth())
        .httpVersion(options.httpVersion())
        .httpCors(options.httpCors())
        .tokenAuth(tokenAuth)
        .rstreamAuth(rstreamAuth)
        .challengeMode(challengeMode)
        .hostname(options.hostname())
        .port(options.port())
        .upstreamTls(options.upstreamTls())
        .allowCrossRegionRouting(options.allowCrossRegionRouting())
        .build();
  }

  private static boolean hasPublicExposureOptions(CreateTunnelOptions options) {
    return !options.geoIp().isEmpty()
        || !options.trustedIps().isEmpty()
        || options.tlsMode() != null
        || options.tlsMinVersion() != null
        || !options.tlsCiphers().isEmpty()
        || options.mtlsAuth() != null
        || options.tokenAuth() != null
        || options.rstreamAuth() != null
        || options.challengeMode() != null
        || options.hostname() != null
        || options.port() != null
        || options.auth() != null;
  }
}
