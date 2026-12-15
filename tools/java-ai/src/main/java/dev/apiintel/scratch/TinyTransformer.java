package dev.apiintel.scratch;

import java.io.*;
import java.nio.file.*;
import java.util.*;

final class TinyTransformer {
    static final int BOS = 256;
    static final int EOS = 257;
    static final int VOCAB = 258;
    static final int CONTEXT = 24;
    private static final int WIDTH = 16;
    private static final int HEADS = 4;
    private static final int LAYERS = 2;
    private static final int FORMAT = 0x4A414901;

    private final List<Value> parameters = new ArrayList<>();
    private final Value[][] embedding;
    private final Value[][] position;
    private final Block[] blocks = new Block[LAYERS];
    private final double[] firstMoment;
    private final double[] secondMoment;
    private long step;

    TinyTransformer(long seed) {
        var random = new Random(seed);
        embedding = weights(VOCAB, WIDTH, random);
        position = weights(CONTEXT, WIDTH, random);
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = new Block(weights(WIDTH, WIDTH, random), weights(WIDTH, WIDTH, random),
                    weights(WIDTH, WIDTH, random), weights(WIDTH, WIDTH, random),
                    weights(WIDTH * 2, WIDTH, random), weights(WIDTH, WIDTH * 2, random));
        }
        firstMoment = new double[parameters.size()];
        secondMoment = new double[parameters.size()];
    }

    private record Block(Value[][] query, Value[][] key, Value[][] value, Value[][] project,
                         Value[][] expand, Value[][] contract) {}

    int parameterCount() { return parameters.size(); }
    long stepsTrained() { return step; }

    private Value[][] weights(int rows, int columns, Random random) {
        var result = new Value[rows][columns];
        for (Value[] row : result) {
            for (int i = 0; i < columns; i++) {
                row[i] = new Value(random.nextGaussian() * 0.16, null, null, 0, 0);
                parameters.add(row[i]);
            }
        }
        return result;
    }

    double[] logits(int[] tokens) {
        return logitsAt(tokens, tokens.length - 1);
    }

    double[] logitsAt(int[] tokens, int index) {
        Value[] result = forward(tokens, index, new Tape(false));
        return Arrays.stream(result).mapToDouble(value -> value.data).toArray();
    }

    double train(int[] tokens, int target) {
        var tape = new Tape(true);
        Value[] scores = forward(tokens, tokens.length - 1, tape);
        double maximum = Arrays.stream(scores).mapToDouble(value -> value.data).max().orElseThrow();
        var exponentials = new Value[VOCAB];
        for (int i = 0; i < VOCAB; i++) {
            exponentials[i] = tape.exp(tape.add(scores[i], tape.constant(-maximum)));
        }
        Value loss = tape.add(tape.log(sum(tape, exponentials)),
                tape.add(tape.constant(maximum), tape.scale(scores[target], -1)));
        tape.backward(loss);
        step++;
        double firstCorrection = 1 - Math.pow(0.9, step);
        double secondCorrection = 1 - Math.pow(0.999, step);
        for (int i = 0; i < parameters.size(); i++) {
            var weight = parameters.get(i);
            double gradient = Math.max(-1, Math.min(1, weight.gradient));
            firstMoment[i] = 0.9 * firstMoment[i] + 0.1 * gradient;
            secondMoment[i] = 0.999 * secondMoment[i] + 0.001 * gradient * gradient;
            double update = (firstMoment[i] / firstCorrection)
                    / (Math.sqrt(secondMoment[i] / secondCorrection) + 1e-8);
            weight.data -= 0.003 * (update + 0.01 * weight.data);
            weight.gradient = 0;
        }
        return loss.data;
    }

    private Value[] forward(int[] tokens, int index, Tape tape) {
        if (tokens.length == 0 || tokens.length > CONTEXT) {
            throw new IllegalArgumentException("Token count must be between 1 and " + CONTEXT);
        }
        var hidden = new Value[tokens.length][];
        for (int i = 0; i < tokens.length; i++) {
            hidden[i] = add(tape, embedding[tokens[i]], position[i]);
        }
        for (Block block : blocks) {
            var queries = new Value[tokens.length][];
            var keys = new Value[tokens.length][];
            var values = new Value[tokens.length][];
            for (int i = 0; i < tokens.length; i++) {
                Value[] normalized = normalize(tape, hidden[i]);
                queries[i] = linear(tape, block.query, normalized);
                keys[i] = linear(tape, block.key, normalized);
                values[i] = linear(tape, block.value, normalized);
            }
            for (int i = 0; i < tokens.length; i++) {
                Value[] attended = attend(tape, queries[i], keys, values, i);
                Value[] residual = add(tape, hidden[i], linear(tape, block.project, attended));
                Value[] expanded = linear(tape, block.expand, normalize(tape, residual));
                for (int j = 0; j < expanded.length; j++) {
                    expanded[j] = tape.relu(expanded[j]);
                }
                hidden[i] = add(tape, residual, linear(tape, block.contract, expanded));
            }
        }
        return linear(tape, embedding, normalize(tape, hidden[index]));
    }

    private static Value[] attend(Tape tape, Value[] query, Value[][] keys, Value[][] values, int end) {
        int headWidth = WIDTH / HEADS;
        var result = new Value[WIDTH];
        for (int offset = 0; offset < WIDTH; offset += headWidth) {
            var scores = new Value[end + 1];
            double maximum = Double.NEGATIVE_INFINITY;
            for (int i = 0; i <= end; i++) {
                scores[i] = tape.scale(dot(tape, query, keys[i], offset, headWidth), 1 / Math.sqrt(headWidth));
                maximum = Math.max(maximum, scores[i].data);
            }
            for (int i = 0; i <= end; i++) {
                scores[i] = tape.exp(tape.add(scores[i], tape.constant(-maximum)));
            }
            Value inverse = tape.power(sum(tape, scores), -1);
            for (int i = 0; i <= end; i++) {
                scores[i] = tape.multiply(scores[i], inverse);
            }
            for (int j = offset; j < offset + headWidth; j++) {
                Value total = tape.constant(0);
                for (int i = 0; i <= end; i++) {
                    total = tape.add(total, tape.multiply(scores[i], values[i][j]));
                }
                result[j] = total;
            }
        }
        return result;
    }

    private static Value[] normalize(Tape tape, Value[] input) {
        Value negativeMean = tape.scale(sum(tape, input), -1.0 / input.length);
        var centered = new Value[input.length];
        Value squared = tape.constant(0);
        for (int i = 0; i < input.length; i++) {
            centered[i] = tape.add(input[i], negativeMean);
            squared = tape.add(squared, tape.multiply(centered[i], centered[i]));
        }
        Value inverse = tape.power(tape.add(tape.scale(squared, 1.0 / input.length), tape.constant(1e-5)), -0.5);
        return map(input.length, i -> tape.multiply(centered[i], inverse));
    }

    private static Value[] linear(Tape tape, Value[][] weight, Value[] input) {
        return map(weight.length, i -> dot(tape, weight[i], input, 0, input.length));
    }

    private static Value dot(Tape tape, Value[] a, Value[] b, int offset, int count) {
        Value total = tape.constant(0);
        for (int i = offset; i < offset + count; i++) {
            total = tape.add(total, tape.multiply(a[i], b[i]));
        }
        return total;
    }

    private static Value sum(Tape tape, Value[] values) {
        Value total = tape.constant(0);
        for (Value value : values) total = tape.add(total, value);
        return total;
    }

    private static Value[] add(Tape tape, Value[] a, Value[] b) {
        return map(a.length, i -> tape.add(a[i], b[i]));
    }

    private static Value[] map(int length, java.util.function.IntFunction<Value> f) {
        var result = new Value[length];
        for (int i = 0; i < length; i++) result[i] = f.apply(i);
        return result;
    }

    void save(Path path) throws IOException {
        Path target = path.toAbsolutePath();
        Path directory = target.getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".java-ai-", ".tmp");
        try {
            try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(FORMAT);
                out.writeInt(parameterCount());
                out.writeLong(step);
                for (int i = 0; i < parameterCount(); i++) {
                    out.writeDouble(parameters.get(i).data);
                    out.writeDouble(firstMoment[i]);
                    out.writeDouble(secondMoment[i]);
                }
            }
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static TinyTransformer load(Path path) throws IOException {
        var model = new TinyTransformer(0);
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != FORMAT || in.readInt() != model.parameterCount()) {
                throw new IOException("Incompatible checkpoint format or dimensions");
            }
            model.step = in.readLong();
            if (model.step < 0 || model.step == Long.MAX_VALUE) throw new IOException("Invalid checkpoint step");
            for (int i = 0; i < model.parameterCount(); i++) {
                double weight = in.readDouble();
                double first = in.readDouble();
                double second = in.readDouble();
                if (!Double.isFinite(weight) || !Double.isFinite(first) || !Double.isFinite(second) || second < 0) {
                    throw new IOException("Invalid checkpoint parameter");
                }
                model.parameters.get(i).data = weight;
                model.firstMoment[i] = first;
                model.secondMoment[i] = second;
            }
            if (in.read() != -1) throw new IOException("Unexpected trailing checkpoint data");
        }
        return model;
    }

    private static final class Value {
        double data;
        double gradient;
        final Value left;
        final Value right;
        final double leftDerivative;
        final double rightDerivative;

        Value(double data, Value left, Value right, double leftDerivative, double rightDerivative) {
            this.data = data;
            this.left = left;
            this.right = right;
            this.leftDerivative = leftDerivative;
            this.rightDerivative = rightDerivative;
        }
    }

    private static final class Tape {
        private final List<Value> operations;

        Tape(boolean training) { operations = training ? new ArrayList<>() : null; }

        Value constant(double value) { return new Value(value, null, null, 0, 0); }
        Value add(Value a, Value b) { return node(a.data + b.data, a, b, 1, 1); }
        Value multiply(Value a, Value b) { return node(a.data * b.data, a, b, b.data, a.data); }
        Value scale(Value a, double n) { return node(a.data * n, a, null, n, 0); }
        Value relu(Value a) { return node(Math.max(0, a.data), a, null, a.data > 0 ? 1 : 0, 0); }
        Value log(Value a) { return node(Math.log(a.data), a, null, 1 / a.data, 0); }
        Value exp(Value a) {
            double exp = Math.exp(a.data);
            return node(exp, a, null, exp, 0);
        }
        Value power(Value a, double n) {
            double power = Math.pow(a.data, n);
            return node(power, a, null, n * power / a.data, 0);
        }
        private Value node(double data, Value left, Value right, double dl, double dr) {
            if (operations == null) return constant(data);
            var result = new Value(data, left, right, dl, dr);
            operations.add(result);
            return result;
        }
        void backward(Value loss) {
            loss.gradient = 1;
            for (int i = operations.size() - 1; i >= 0; i--) {
                Value value = operations.get(i);
                value.left.gradient += value.gradient * value.leftDerivative;
                if (value.right != null) value.right.gradient += value.gradient * value.rightDerivative;
            }
        }
    }
}
