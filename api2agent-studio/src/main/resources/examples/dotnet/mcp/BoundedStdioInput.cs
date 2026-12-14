using System.Text;
using System.Text.Json;

sealed class BoundedStdioInput(Stream source) : Stream
{
    static readonly UTF8Encoding StrictUtf8 = new(false, true);
    static readonly JsonDocumentOptions StrictJson = new() { AllowDuplicateProperties = false, MaxDepth = 32 };
    readonly byte[] chunk = new byte[4096];
    readonly byte[] frame = new byte[Support.Limit + 1];
    int chunkOffset;
    int chunkLength;
    int frameOffset;
    int frameLength;

    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => false;
    public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
    public override long Length => throw new NotSupportedException();
    public override void Flush() { }
    public override int Read(byte[] buffer, int offset, int count) =>
        ReadAsync(buffer.AsMemory(offset, count)).AsTask().GetAwaiter().GetResult();
    public override Task<int> ReadAsync(byte[] buffer, int offset, int count, CancellationToken cancellationToken) =>
        ReadAsync(buffer.AsMemory(offset, count), cancellationToken).AsTask();

    public override async ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default)
    {
        if (buffer.IsEmpty || frameOffset == frameLength && !await ReadFrame(cancellationToken)) return 0;
        int count = Math.Min(buffer.Length, frameLength - frameOffset);
        frame.AsMemory(frameOffset, count).CopyTo(buffer);
        frameOffset += count;
        return count;
    }

    async ValueTask<bool> ReadFrame(CancellationToken cancellationToken)
    {
        frameOffset = frameLength = 0;
        while (true)
        {
            if (chunkOffset == chunkLength)
            {
                chunkOffset = 0;
                chunkLength = await source.ReadAsync(chunk.AsMemory(), cancellationToken).AsTask().WaitAsync(cancellationToken);
                if (chunkLength == 0)
                {
                    if (frameLength != 0) throw new IOException("MCP input ended before the frame delimiter.");
                    return false;
                }
            }
            int newline = Array.IndexOf(chunk, (byte)'\n', chunkOffset, chunkLength - chunkOffset);
            int end = newline < 0 ? chunkLength : newline + 1;
            int count = end - chunkOffset;
            if (count > frame.Length - frameLength) throw new IOException("MCP input exceeds the frame limit.");
            chunk.AsMemory(chunkOffset, count).CopyTo(frame.AsMemory(frameLength));
            frameLength += count;
            chunkOffset = end;
            if (newline < 0) continue;
            ValidateFrame(frame.AsSpan(0, frameLength - 1));
            return true;
        }
    }

    static void ValidateFrame(ReadOnlySpan<byte> input)
    {
        if (!input.IsEmpty && input[^1] == '\r') input = input[..^1];
        try
        {
            if (input.Contains((byte)'\r')) throw new JsonException();
            StrictUtf8.GetCharCount(input);
            if (JsonElement.Parse(input, StrictJson).ValueKind != JsonValueKind.Object) throw new JsonException();
        }
        catch (Exception error) when (error is JsonException or DecoderFallbackException)
        {
            throw new IOException("MCP input must contain one valid UTF-8 JSON object per line.");
        }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) source.Dispose();
        base.Dispose(disposing);
    }

    public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
    public override void SetLength(long value) => throw new NotSupportedException();
    public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
}
