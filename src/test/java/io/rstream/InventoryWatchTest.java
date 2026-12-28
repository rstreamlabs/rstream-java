package io.rstream;

import static org.assertj.core.api.Assertions.*;

import java.io.EOFException;
import java.security.cert.CertificateException;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.Test;

final class InventoryWatchTest {
  private static SSLHandshakeException handshakeFailure(Exception cause) {
    var error = new SSLHandshakeException("Handshake failed");
    error.initCause(cause);
    return error;
  }

  @Test
  void reconnectsWhenTheRestartingEngineClosesDuringTheHandshake() {
    var attempts = new AtomicInteger();
    var watch = new InventoryWatch();
    try (watch) {
      watch.run(
          request -> {
            switch (attempts.incrementAndGet()) {
              case 1 -> throw new EOFException();
              case 2 -> throw handshakeFailure(new EOFException());
              default -> watch.close();
            }
          },
          () -> {});
      assertThat(watch.done()).isCompleted();
      assertThat(attempts.get()).isEqualTo(3);
    }
  }

  @Test
  void certificateFailureDuringReconnectionStopsTheWatch() {
    var failure = handshakeFailure(new CertificateException());
    var attempts = new AtomicInteger();
    try (var watch = new InventoryWatch()) {
      watch.run(
          request -> {
            switch (attempts.incrementAndGet()) {
              case 1 -> throw new EOFException();
              case 2 -> throw failure;
              default -> fail("Certificate failure must stop the watch");
            }
          },
          () -> {});
      assertThatThrownBy(() -> watch.done().join()).hasRootCause(failure.getCause());
    }
  }

  @Test
  void initialHandshakeFailureStopsBothKindsOfSubscription() {
    assertInitialFailure(null);
    assertInitialFailure(() -> fail("No connection to resume"));
  }

  private static void assertInitialFailure(Runnable disconnected) {
    var failure = handshakeFailure(new EOFException());
    try (var watch = new InventoryWatch()) {
      watch.run(
          request -> {
            throw failure;
          },
          disconnected);
      assertThatThrownBy(() -> watch.done().join()).hasRootCause(failure.getCause());
    }
  }
}
