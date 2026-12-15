package io.rstream;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.util.function.Consumer;

final class EngineEventReader {
  private EngineEventReader() {}

  static final int MAX_BYTES = 16 * 1024 * 1024;

  static void consume(InputStream input, InventoryFilter filter, Consumer<InventoryEvent> consumer)
      throws IOException {
    var stream = new PushbackInputStream(new BufferedInputStream(input), 1);
    var line = new ByteArrayOutputStream();
    var data = new ByteArrayOutputStream();
    boolean first = true;
    boolean initial = false;
    for (; ; ) {
      int next = stream.read();
      if (next < 0) return;
      if (next != '\n' && next != '\r') {
        if (line.size() + data.size() >= MAX_BYTES)
          throw EngineJson.invalid("Engine event exceeds its size limit.");
        line.write(next);
        continue;
      }
      if (next == '\r') {
        int lf = stream.read();
        if (lf >= 0 && lf != '\n') stream.unread(lf);
      }
      byte[] bytes = line.toByteArray();
      line.reset();
      int offset =
          first
                  && bytes.length >= 3
                  && bytes[0] == (byte) 0xef
                  && bytes[1] == (byte) 0xbb
                  && bytes[2] == (byte) 0xbf
              ? 3
              : 0;
      first = false;
      if (bytes.length == offset) {
        if (data.size() != 0) {
          var event = EngineJson.event(data.toByteArray(), filter);
          data.reset();
          if (event != null) {
            if (!initial && !(event instanceof InventoryEvent.Initial))
              throw EngineJson.invalid("Expected an initial inventory snapshot.");
            initial = true;
            consumer.accept(event);
          }
        }
      } else if (bytes.length >= offset + 4
          && bytes[offset] == 'd'
          && bytes[offset + 1] == 'a'
          && bytes[offset + 2] == 't'
          && bytes[offset + 3] == 'a') {
        int value = offset + 4;
        if (value < bytes.length && bytes[value++] != ':') continue;
        if (value < bytes.length && bytes[value] == ' ') value++;
        data.write(bytes, value, bytes.length - value);
        data.write('\n');
      }
    }
  }
}
