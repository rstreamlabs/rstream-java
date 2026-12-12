package io.rstream;

/** An HTTP rejection returned by the Engine. */
public final class EngineHttpException extends RstreamException {
  private final int statusCode;

  EngineHttpException(int statusCode, String path) {
    super("Engine " + path + " returned HTTP " + statusCode + ".", "ERR_RSTREAM_ENGINE_HTTP");
    this.statusCode = statusCode;
  }

  public int statusCode() {
    return statusCode;
  }
}
