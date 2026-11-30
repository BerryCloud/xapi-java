/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.jetty.http.MultiPart;
import org.eclipse.jetty.io.Content;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBuffers;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ReactiveHttpInputMessage;
import reactor.core.publisher.Flux;

/** Reads multipart parts without Spring's form-field text conversion. */
final class MultipartPartReader implements MultiPart.Parser.Listener {

  private final MultiPart.Parser parser;
  private List<PartChunk> chunks = new ArrayList<>();
  private HttpHeaders headers;
  private Throwable failure;

  private MultipartPartReader(String boundary) {
    parser = new MultiPart.Parser(boundary, this);
    // Preserve the previous Spring multipart reader limits.
    parser.setMaxParts(50);
    parser.setPartHeadersMaxLength(10 * 1024);
  }

  static Flux<PartChunk> read(ReactiveHttpInputMessage message) {
    final var mediaType = message.getHeaders().getContentType();
    final var parameter = mediaType == null ? null : mediaType.getParameter("boundary");
    final var boundary =
        parameter != null
                && parameter.length() >= 2
                && parameter.startsWith("\"")
                && parameter.endsWith("\"")
            ? parameter.substring(1, parameter.length() - 1)
            : parameter;
    if (boundary == null || boundary.isEmpty()) {
      return Flux.error(new DecodingException("Missing multipart boundary"));
    }
    final var reader = new MultipartPartReader(boundary);
    return message
        .getBody()
        // Release the input in the mapping stage. The flattening stage only receives heap chunks.
        .map(reader::readBuffer)
        .concatMap(Flux::fromIterable)
        .doOnDiscard(DataBuffer.class, DataBuffers::release)
        .doOnComplete(reader::finish);
  }

  private List<PartChunk> readBuffer(DataBuffer buffer) {
    try (var byteBuffers = buffer.readableByteBuffers()) {
      while (byteBuffers.hasNext()) {
        parser.parse(Content.Chunk.from(byteBuffers.next(), false));
        checkFailure();
      }
      final var ready = chunks;
      chunks = new ArrayList<>();
      return ready;
    } finally {
      DataBuffers.release(buffer);
    }
  }

  private void finish() {
    parser.parse(Content.Chunk.EOF);
    checkFailure();
  }

  private void checkFailure() {
    if (failure != null) {
      throw new DecodingException("Invalid multipart response", failure);
    }
  }

  @Override
  public void onPartBegin() {
    headers = new HttpHeaders();
  }

  @Override
  public void onPartHeader(String name, String value) {
    headers.add(name, value);
  }

  @Override
  public void onPartContent(Content.Chunk chunk) {
    final var bytes = new byte[chunk.remaining()];
    // Jetty borrows the input buffer. Copy the slice before releasing that buffer.
    chunk.getByteBuffer().duplicate().get(bytes);
    chunks.add(new PartChunk(headers, DefaultDataBufferFactory.sharedInstance.wrap(bytes), false));
  }

  @Override
  public void onPartEnd() {
    final var empty = DefaultDataBufferFactory.sharedInstance.wrap(new byte[0]);
    chunks.add(new PartChunk(headers, empty, true));
  }

  @Override
  public void onFailure(Throwable failure) {
    this.failure = failure;
  }

  record PartChunk(HttpHeaders headers, DataBuffer content, boolean last) {}
}
