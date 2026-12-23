#!/usr/bin/env python3
"""Guard GPU buffer uploads against size mismatches between data and its slice.

Two anchors, installed or none:

  1. CommandEncoder.writeToBuffer - when the data buffer still holds more bytes than the
     destination slice allows (the "Cannot write more data than the slice allows" crash),
     clip the copy to the slice and print the two sizes once instead of throwing.
  2. StagingBuffer.Cpu.copyTo - builds the staging read view with duplicate/position/limit
     (no injected ByteBuffer.slice(int,int) overload) and never reads past the staging
     buffer, so the copy length always equals the destination slice length.

A second run is a no-op. If only one file carries the marker the script aborts so a partly
applied state is never built.
"""
from pathlib import Path
import sys

MARKER = "VBV_SLICE_GUARD"

if len(sys.argv) < 2:
    raise SystemExit("::error::Generated U2 workspace path was not supplied")

JAVA = Path(sys.argv[1]).resolve() / "game" / "src" / "main" / "java"

if (JAVA / "com" / "mojang" / "renderpearl").is_dir():
    # Eaglercraft 26.4.1 replaced com.mojang.blaze3d CommandEncoder with the renderpearl backend
    # encoders. The WebGL2 encoder (WebGL2CommandEncoder.writeToBuffer) has no slice-size assertion
    # that could throw, so the 26.2 guard has nothing to patch here.
    print("[VBV Slice Guard] 26.4.1 WebGL2 command encoder has no slice-size assertion; guard skipped")
    raise SystemExit(0)

COMMAND_ENCODER = "com/mojang/blaze3d/systems/CommandEncoder.java"
STAGING_BUFFER = "com/mojang/blaze3d/vertex/StagingBuffer.java"

FIELD_ANCHOR = (
    "   private boolean isInRenderPass;\n"
)
FIELD_REPLACEMENT = (
    FIELD_ANCHOR
    + "   /** Set once when " + MARKER + " has clipped an oversized buffer upload. */\n"
    "   private static boolean vbvSliceGuardWarned;\n"
)

WRITE_ANCHOR = '''   public void writeToBuffer(final GpuBufferSlice destination, final ByteBuffer data) {
      if (this.isInRenderPass) {
         throw new IllegalStateException("Close the existing render pass before performing additional commands");
      }

      GpuBuffer buffer = destination.buffer();
      if (buffer.isClosed()) {
         throw new IllegalStateException("Buffer already closed");
      }

      if ((buffer.usage() & 8) == 0) {
         throw new IllegalStateException("Buffer needs USAGE_COPY_DST to be a destination for a copy");
      }

      int length = data.remaining();
      if (length > destination.length()) {
         throw new IllegalArgumentException(
            "Cannot write more data than the slice allows (attempting to write " + length + " bytes into a slice of length " + destination.length() + ")"
         );
      }

      if (destination.length() + destination.offset() > buffer.size()) {
         throw new IllegalArgumentException(
            "Cannot write more data than this buffer can hold (attempting to write "
               + length
               + " bytes at offset "
               + destination.offset()
               + " to "
               + buffer.size()
               + " size buffer)"
         );
      }

      this.backend.writeToBuffer(destination, data);
   }
'''
WRITE_REPLACEMENT = '''   public void writeToBuffer(final GpuBufferSlice destination, final ByteBuffer data) {
      if (this.isInRenderPass) {
         throw new IllegalStateException("Close the existing render pass before performing additional commands");
      }

      GpuBuffer buffer = destination.buffer();
      if (buffer.isClosed()) {
         throw new IllegalStateException("Buffer already closed");
      }

      if ((buffer.usage() & 8) == 0) {
         throw new IllegalStateException("Buffer needs USAGE_COPY_DST to be a destination for a copy");
      }

      // ''' + MARKER + ''': a browser-side buffer can hold more remaining bytes than the slice
      // accepts. Clip the copy to the slice and print the sizes once instead of crashing the frame
      // with "Cannot write more data than the slice allows".
      ByteBuffer safeData = data;
      int length = data.remaining();
      if ((long)length > destination.length()) {
         if (!vbvSliceGuardWarned) {
            vbvSliceGuardWarned = true;
            System.err.println("[VBV] writeToBuffer clipped " + length + " bytes to a slice of "
               + destination.length() + " bytes at offset " + destination.offset());
         }
         if (destination.length() <= 0L) {
            return;
         }
         safeData = data.duplicate();
         safeData.limit(safeData.position() + (int) Math.min(destination.length(), Integer.MAX_VALUE));
      }

      if (destination.length() + destination.offset() > buffer.size()) {
         throw new IllegalArgumentException(
            "Cannot write more data than this buffer can hold (attempting to write "
               + length
               + " bytes at offset "
               + destination.offset()
               + " to "
               + buffer.size()
               + " size buffer)"
         );
      }

      this.backend.writeToBuffer(destination, safeData);
   }
'''

COPY_ANCHOR = '''      @Override
      protected void copyTo(final CommandEncoder encoder, final GpuBuffer dstBuffer, final long dstOffset, final long stagingBufferOffset, final long copySize) {
         encoder.writeToBuffer(dstBuffer.slice(dstOffset, copySize), this.stagingBuffer.slice((int)stagingBufferOffset, (int)copySize));
      }
'''
COPY_REPLACEMENT = '''      @Override
      protected void copyTo(final CommandEncoder encoder, final GpuBuffer dstBuffer, final long dstOffset, final long stagingBufferOffset, final long copySize) {
         // ''' + MARKER + ''': build the read view with duplicate/position/limit instead of the
         // injected ByteBuffer.slice(int,int) overload, and never read past the staging buffer.
         int start = (int) Math.max(0L, Math.min(stagingBufferOffset, (long) Integer.MAX_VALUE));
         long length = Math.min(copySize, (long) this.stagingBuffer.limit() - start);
         if (length <= 0L || start >= this.stagingBuffer.capacity()) {
            return;
         }
         ByteBuffer view = this.stagingBuffer.duplicate();
         view.position(start);
         view.limit(start + (int) length);
         encoder.writeToBuffer(dstBuffer.slice(dstOffset, length), view);
      }
'''

FILES = {
    COMMAND_ENCODER: [
        (FIELD_ANCHOR, FIELD_REPLACEMENT, "CommandEncoder field"),
        (WRITE_ANCHOR, WRITE_REPLACEMENT, "CommandEncoder.writeToBuffer"),
    ],
    STAGING_BUFFER: [
        (COPY_ANCHOR, COPY_REPLACEMENT, "StagingBuffer.Cpu.copyTo"),
    ],
}

texts = {}
for rel in FILES:
    path = JAVA / rel
    if not path.is_file():
        raise SystemExit(f"::error::{rel} is missing")
    texts[rel] = path.read_text(encoding="utf-8")

already = [rel for rel, text in texts.items() if MARKER in text]
if already and len(already) == len(FILES):
    print("[VBV Slice Guard] upload guards already present")
    raise SystemExit(0)
if already:
    raise SystemExit(
        "::error::VBV Slice Guard is partly applied (" + ", ".join(sorted(already)) + "); refusing to continue"
    )

pending = {}
for rel, edits in FILES.items():
    text = texts[rel]
    for anchor, replacement, label in edits:
        count = text.count(anchor)
        if count != 1:
            raise SystemExit(
                f"::error::VBV Slice Guard anchor '{label}' matched {count} time(s) in {rel}; expected exactly 1"
            )
        text = text.replace(anchor, replacement, 1)
    pending[rel] = text

for rel, text in pending.items():
    (JAVA / rel).write_text(text, encoding="utf-8")
print(f"[VBV Slice Guard] installed upload guards in {len(pending)} files")
