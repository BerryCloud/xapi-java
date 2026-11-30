/*
 * Copyright 2016-2025 Berry Cloud Ltd. All rights reserved.
 */

package dev.learning.xapi.client;

import java.nio.ByteBuffer;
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

  private static final int MAX_PARSE_CHUNK_BYTES = 8 * 1024;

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
        .concatMap(reader::readBuffer)
        .doOnDiscard(DataBuffer.class, DataBuffers::release)
        .doOnComplete(reader::finish);
  }

  private Flux<PartChunk> readBuffer(DataBuffer buffer) {
    return Flux.<List<PartChunk>, BufferSlices>generate(
            () -> BufferSlices.open(buffer),
            (slices, sink) -> {
              final var slice = slices.next();
              if (slice == null) {
                sink.complete();
              } else {
                sink.next(parseSlice(slice));
              }
              return slices;
            },
            BufferSlices::close)
        .concatMap(Flux::fromIterable);
  }

  private List<PartChunk> parseSlice(ByteBuffer slice) {
    parser.parse(Content.Chunk.from(slice, false));
    checkFailure();
    final var ready = chunks;
    chunks = new ArrayList<>();
    return ready;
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

  private static final class BufferSlices {
    private final DataBuffer input;
    private final DataBuffer.ByteBufferIterator buffers;
    private ByteBuffer current;

    private BufferSlices(DataBuffer input, DataBuffer.ByteBufferIterator buffers) {
      this.input = input;
      this.buffers = buffers;
    }

    private static BufferSlices open(DataBuffer input) {
      BufferSlices slices = null;
      try {
        slices = new BufferSlices(input, input.readableByteBuffers());
        return slices;
      } finally {
        if (slices == null) {
          DataBuffers.release(input);
        }
      }
    }

    private ByteBuffer next() {
      while ((current == null || !current.hasRemaining()) && buffers.hasNext()) {
        current = buffers.next();
      }
      if (current == null || !current.hasRemaining()) {
        return null;
      }
      // Give downstream limits a chance to cancel before more of this input buffer is copied.
      final int length = Math.min(current.remaining(), MAX_PARSE_CHUNK_BYTES);
      final var slice = current.slice(current.position(), length);
      current.position(current.position() + length);
      return slice;
    }

    private void close() {
      try {
        buffers.close();
      } finally {
        DataBuffers.release(input);
      }
    }
  }
}
