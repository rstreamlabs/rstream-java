package io.rstream;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

final class TestTls {
  static SSLContext serverContext(Path temp) throws Exception {
    var keyStorePath = temp.resolve("server.p12");
    var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
    if (!java.nio.file.Files.exists(keyStorePath)) {
      var process =
          new ProcessBuilder(
                  keytool,
                  "-genkeypair",
                  "-alias",
                  "server",
                  "-keyalg",
                  "RSA",
                  "-storetype",
                  "PKCS12",
                  "-keystore",
                  keyStorePath.toString(),
                  "-storepass",
                  "changeit",
                  "-keypass",
                  "changeit",
                  "-dname",
                  "CN=localhost",
                  "-validity",
                  "2",
                  "-ext",
                  "SAN=dns:localhost")
              .redirectErrorStream(true)
              .start();
      if (process.waitFor() != 0) {
        throw new IllegalStateException(
            new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
      }
      var export =
          new ProcessBuilder(
                  keytool,
                  "-exportcert",
                  "-rfc",
                  "-alias",
                  "server",
                  "-keystore",
                  keyStorePath.toString(),
                  "-storepass",
                  "changeit",
                  "-file",
                  temp.resolve("server.crt").toString())
              .redirectErrorStream(true)
              .start();
      if (export.waitFor() != 0) {
        throw new IllegalStateException(
            new String(export.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
      }
    }
    var store = KeyStore.getInstance("PKCS12");
    try (var input = java.nio.file.Files.newInputStream(keyStorePath)) {
      store.load(input, "changeit".toCharArray());
    }
    var keyFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    keyFactory.init(store, "changeit".toCharArray());
    var context = SSLContext.getInstance("TLS");
    var trust =
        javax.net.ssl.TrustManagerFactory.getInstance(
            javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
    trust.init(store);
    context.init(keyFactory.getKeyManagers(), trust.getTrustManagers(), null);
    return context;
  }
}
