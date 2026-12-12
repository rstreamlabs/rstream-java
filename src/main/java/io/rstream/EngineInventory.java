package io.rstream;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javax.net.ssl.HttpsURLConnection;

/**
 * Typed lists and live inventory from the selected Engine. The parent client owns all
 * subscriptions.
 */
public final class EngineInventory {
  private final EngineApiEndpoint endpoint;
  private final Duration connectTimeout, operationTimeout;
  private final ExecutorService executor;
  private final ScheduledExecutorService scheduler;
  private final Set<EngineRequest> requests = new HashSet<>();
  private final Set<InventoryWatch> watches = new HashSet<>();
  private boolean closed;

  EngineInventory(
      ResolvedClientOptions options,
      Supplier<String> engine,
      ExecutorService executor,
      ScheduledExecutorService scheduler) {
    this.endpoint = new EngineApiEndpoint(options, engine);
    this.connectTimeout = options.connectTimeout();
    this.operationTimeout = options.operationTimeout();
    this.executor = executor;
    this.scheduler = scheduler;
  }

  public List<ListedClient> listClients() {
    return listClients(ClientFilter.all());
  }

  public List<ListedClient> listClients(ClientFilter filter) {
    return list("clients", listParams(filter, null), ListedClient.class);
  }

  public List<ListedClient> listClients(ClientFilter filter, int limit) {
    return list("clients", listParams(filter, limit), ListedClient.class);
  }

  public List<ListedTunnel> listTunnels() {
    return listTunnels(TunnelFilter.all());
  }

  public List<ListedTunnel> listTunnels(TunnelFilter filter) {
    return list("tunnels", listParams(filter, null), ListedTunnel.class);
  }

  public List<ListedTunnel> listTunnels(TunnelFilter filter, int limit) {
    return list("tunnels", listParams(filter, limit), ListedTunnel.class);
  }

  public CompletableFuture<List<ListedClient>> listClientsAsync(ClientFilter filter) {
    return listAsync("clients", listParams(filter, null), ListedClient.class);
  }

  public CompletableFuture<List<ListedClient>> listClientsAsync(ClientFilter filter, int limit) {
    return listAsync("clients", listParams(filter, limit), ListedClient.class);
  }

  public CompletableFuture<List<ListedTunnel>> listTunnelsAsync(TunnelFilter filter) {
    return listAsync("tunnels", listParams(filter, null), ListedTunnel.class);
  }

  public CompletableFuture<List<ListedTunnel>> listTunnelsAsync(TunnelFilter filter, int limit) {
    return listAsync("tunnels", listParams(filter, limit), ListedTunnel.class);
  }

  /**
   * Emits a complete snapshot when the selected rows change and a stale snapshot on disconnection.
   */
  public InventoryWatch watch(InventoryFilter filter, Consumer<InventorySnapshot> listener) {
    Objects.requireNonNull(filter);
    Objects.requireNonNull(listener);
    var state = new InventoryState();
    return subscribe(
        request -> stream(request, filter, event -> listener.accept(state.accept(event))),
        () -> {
          var stale = state.disconnected();
          if (stale != null) listener.accept(stale);
        });
  }

  /**
   * Reads projected inventory events on one connection. Each new subscription starts with a
   * snapshot.
   */
  public InventoryWatch watchEvents(InventoryFilter filter, Consumer<InventoryEvent> listener) {
    Objects.requireNonNull(filter);
    Objects.requireNonNull(listener);
    return subscribe(request -> stream(request, filter, listener), null);
  }

  private synchronized InventoryWatch subscribe(
      InventoryWatch.Connection connection, Runnable disconnected) {
    ensureOpen();
    var watch = new InventoryWatch();
    watches.add(watch);
    watch
        .done()
        .whenComplete(
            (unused, error) -> {
              synchronized (this) {
                watches.remove(watch);
              }
            });
    executor.execute(() -> watch.run(connection, disconnected));
    return watch;
  }

  private void stream(
      EngineRequest request, InventoryFilter filter, Consumer<InventoryEvent> listener)
      throws IOException {
    var connection =
        open(request, "sse", EngineJson.query(filter), Duration.ofSeconds(75), "text/event-stream");
    try {
      EngineRequest.check(connection);
      if (!"text/event-stream"
          .equalsIgnoreCase(
              Objects.toString(connection.getContentType(), "").split(";", 2)[0].trim()))
        throw EngineJson.invalid("Expected an Engine event stream.");
      try (var stream = connection.getInputStream()) {
        EngineEventReader.consume(stream, filter, listener);
      }
    } finally {
      connection.disconnect();
    }
  }

  private HttpsURLConnection open(
      EngineRequest request, String resource, String query, Duration read, String accept)
      throws IOException {
    var base = endpoint.resolve(request);
    var uri = URI.create(base.toString() + "/" + resource + query);
    return request.open(
        uri, endpoint.identity, endpoint.peerName(), connectTimeout, read, endpoint.token, accept);
  }

  private synchronized EngineRequest begin() {
    ensureOpen();
    var request = new EngineRequest();
    requests.add(request);
    return request;
  }

  private void ensureOpen() {
    if (closed)
      throw new RstreamException("rstream client is closed.", "ERR_RSTREAM_CLIENT_CLOSED");
  }

  private synchronized void finish(EngineRequest request) {
    requests.remove(request);
  }

  private static Map<String, Object> listParams(Object filter, Integer limit) {
    Objects.requireNonNull(filter);
    if (limit == null) return Map.of("filters", filter);
    if (limit < 1) throw new IllegalArgumentException("Inventory limit must be positive.");
    return Map.of("filters", filter, "limit", limit);
  }

  private <T> List<T> list(String path, Map<String, Object> params, Class<T> type) {
    var request = begin();
    try (request) {
      return readList(request, path, params, type);
    } finally {
      finish(request);
    }
  }

  private synchronized <T> CompletableFuture<List<T>> listAsync(
      String path, Map<String, Object> params, Class<T> type) {
    if (closed)
      return CompletableFuture.failedFuture(
          new RstreamException("rstream client is closed.", "ERR_RSTREAM_CLIENT_CLOSED"));
    var request = begin();
    var future = new CompletableFuture<List<T>>();
    future.whenComplete(
        (v, e) -> {
          if (future.isCancelled()) request.close();
        });
    executor.execute(
        () -> {
          try (request) {
            if (!future.isCancelled()) future.complete(readList(request, path, params, type));
          } catch (Throwable e) {
            future.completeExceptionally(e);
            if (e instanceof Error fatal) throw fatal;
          } finally {
            finish(request);
          }
        });
    return future;
  }

  private <T> List<T> readList(
      EngineRequest request, String path, Map<String, Object> params, Class<T> type) {
    var query = EngineJson.query(params);
    var deadline =
        scheduler.schedule(request::close, operationTimeout.toMillis(), TimeUnit.MILLISECONDS);
    try {
      var conn = open(request, path, query, operationTimeout, "application/json");
      try {
        EngineRequest.check(conn);
        try (var stream = conn.getInputStream()) {
          return EngineJson.rows(
              EngineJson.parse(EngineRequest.read(stream, EngineEventReader.MAX_BYTES)), type);
        }
      } finally {
        conn.disconnect();
      }
    } catch (IOException e) {
      throw new RstreamException("Could not read Engine " + path + ".", "ERR_RSTREAM_ENGINE_IO", e);
    } finally {
      deadline.cancel(false);
    }
  }

  void close() {
    Set<InventoryWatch> activeWatches;
    Set<EngineRequest> activeRequests;
    synchronized (this) {
      closed = true;
      activeWatches = Set.copyOf(watches);
      activeRequests = Set.copyOf(requests);
    }
    activeWatches.forEach(InventoryWatch::close);
    activeRequests.forEach(EngineRequest::close);
  }
}
