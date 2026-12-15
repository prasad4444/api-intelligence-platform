package dev.apiintel.scratch;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class LocalRuntime {
    private final TinyTransformer model;

    LocalRuntime(TinyTransformer model) {
        this.model = model;
    }

    record Completion(String text, int inputTokens, int outputTokens, String modelVersion) {}

    Completion generate(String prompt, int limit) {
        if (limit < 1 || limit > 128) throw new IllegalArgumentException("maxOutputTokens must be 1–128");
        int[] input = encode(prompt);
        if (input.length > 8193) throw new IllegalArgumentException("Prompt exceeds 8192 UTF-8 bytes");
        int[] history = Arrays.copyOf(input, input.length + limit);
        var output = new ByteArrayOutputStream();
        int length = input.length;
        int generated = 0;
        while (generated < limit) {
            int[] context = Arrays.copyOfRange(history, Math.max(0, length - TinyTransformer.CONTEXT), length);
            int token = next(model.logits(context));
            generated++;
            if (token == TinyTransformer.EOS) break;
            output.write(token);
            history[length++] = token;
        }
        return new Completion(output.toString(StandardCharsets.UTF_8), input.length, generated, "tiny-transformer-v1");
    }

    static int[] encode(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        int[] tokens = new int[bytes.length + 1];
        tokens[0] = TinyTransformer.BOS;
        for (int i = 0; i < bytes.length; i++) tokens[i + 1] = Byte.toUnsignedInt(bytes[i]);
        return tokens;
    }

    private static int next(double[] logits) {
        int best = TinyTransformer.EOS;
        for (int token = 0; token < 256; token++) {
            if (logits[token] > logits[best]) best = token;
        }
        return best;
    }
}
