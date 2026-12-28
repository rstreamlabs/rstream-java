package io.rstream;

import java.io.EOFException;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLProtocolException;

/**
 * An owned Engine subscription. Closing it cancels reads and reconnect delays. The completion stage
 * finishes after the last callback returns.
 */
public final class InventoryWatch implements AutoCloseable {
  interface Connection {
    void run(EngineRequest request) throws IOException;
  }

  private final CompletableFuture<Void> done = new CompletableFuture<>();
  private final CountDownLatch stopped = new CountDownLatch(1);
  private EngineRequest active;

  public CompletableFuture<Void> done() {
    return done.copy();
  }

  @Override
  public void close() {
    EngineRequest request;
    synchronized (this) {
      stopped.countDown();
      request = active;
    }
    if (request != null) request.close();
  }

  void run(Connection connection, Runnable disconnected) {
    long delay = 250;
    boolean reconnecting = false;
    try {
      while (stopped.getCount() != 0) {
        long start = System.nanoTime();
        try (var request = new EngineRequest()) {
          synchronized (this) {
            if (stopped.getCount() == 0) break;
            active = request;
          }
          connection.run(request);
          if (disconnected == null) break;
        } catch (EngineHttpException error) {
          if (disconnected == null || !retryable(error.statusCode())) throw error;
        } catch (SSLHandshakeException error) {
          // A restarting Engine can close the socket before the TLS handshake completes.
          if (!reconnecting || !(error.getCause() instanceof EOFException)) throw error;
        } catch (SSLPeerUnverifiedException | SSLProtocolException error) {
          throw error;
        } catch (IOException error) {
          if (disconnected == null) throw error;
        } finally {
          synchronized (this) {
            active = null;
          }
        }
        if (stopped.getCount() == 0) break;
        disconnected.run();
        reconnecting = true;
        if (System.nanoTime() - start >= TimeUnit.SECONDS.toNanos(30)) delay = 250;
        long jitter = ThreadLocalRandom.current().nextLong(delay / 2 + 1);
        if (stopped.await(delay / 2 + jitter, TimeUnit.MILLISECONDS)) break;
        delay = Math.min(10000, delay * 2);
      }
      done.complete(null);
    } catch (Throwable error) {
      if (error instanceof InterruptedException) Thread.currentThread().interrupt();
      if (stopped.getCount() == 0) done.complete(null);
      else
        done.completeExceptionally(
            error instanceof IOException
                ? new RstreamException(
                    "Engine event stream failed.", "ERR_RSTREAM_ENGINE_IO", error)
                : error);
      if (error instanceof Error fatal) throw fatal;
    }
  }

  private static boolean retryable(int status) {
    return status == 408
        || status == 429
        || status == 500
        || status == 502
        || status == 503
        || status == 504;
  }
}
