// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Non-owning view of the file buffer in NbtIo.writeCompressed(CompoundTag, Path).
 * Closing the encoder flushes its input before GZIP writes its trailer. Let the
 * enclosing try-with-resources flush and close the file once the trailer is in it.
 * Full buffers still drain normally, even for very large tags.
 */
public final class NbtPayloadStream extends OutputStream {
    private final OutputStream buffer;

    public NbtPayloadStream(OutputStream buffer) {
        this.buffer = buffer;
    }

    @Override public void write(int value) throws IOException {
        buffer.write(value);
    }

    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
        buffer.write(bytes, offset, length);
    }
}
