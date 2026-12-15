package dev.apiintel.scratch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;

public final class Main {
    static final ObjectMapper JSON = new ObjectMapper();

    private Main() {}

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("""
                    train <corpus.txt> <checkpoint> <steps> [validation.txt]
                    generate <checkpoint> <max-output-tokens> <prompt>
                    serve <checkpoint> <port>
                    scan <repo> <rules.json> [checkpoint]
                    apply <repo> <rules.json> <finding-id> <new-branch> <worktree-path>
                    """);
            return;
        }
        switch (args[0]) {
            case "train" -> {
                requireLength(args, 4, 5);
                train(Path.of(args[1]), Path.of(args[2]), Integer.parseInt(args[3]),
                        args.length == 5 ? Path.of(args[4]) : null);
            }
            case "generate" -> {
                requireLength(args, 4, 4);
                var runtime = new LocalRuntime(TinyTransformer.load(Path.of(args[1])));
                print(runtime.generate(args[3], Integer.parseInt(args[2])));
            }
            case "serve" -> {
                requireLength(args, 3, 3);
                serve(new LocalRuntime(TinyTransformer.load(Path.of(args[1]))), Integer.parseInt(args[2]));
            }
            case "scan" -> {
                requireLength(args, 3, 4);
                var runtime = args.length == 4 ? new LocalRuntime(TinyTransformer.load(Path.of(args[3]))) : null;
                print(new MigrationAgent(Path.of(args[1]), Path.of(args[2])).scan(runtime));
            }
            case "apply" -> {
                requireLength(args, 6, 6);
                var result = new MigrationAgent(Path.of(args[1]), Path.of(args[2]))
                        .apply(args[3], args[4], Path.of(args[5]));
                print(result);
                if (result.mavenExitCode() != 0) System.exit(result.mavenExitCode());
            }
            default -> throw new IllegalArgumentException("Unknown command. Run without arguments for usage.");
        }
    }

    private static void train(Path corpus, Path checkpoint, int steps, Path validation) throws IOException {
        if (steps < 1) throw new IllegalArgumentException("Training steps must be positive");
        int[][] documents = readDocuments(corpus);
        int[][] heldOut = validation == null ? null : readDocuments(validation);
        var model = Files.exists(checkpoint) ? TinyTransformer.load(checkpoint) : new TinyTransformer(42);
        System.out.printf("Training %,d parameters for %,d steps%n", model.parameterCount(), steps);
        double runningLoss = 0;
        int reportedSteps = 0;
        for (int step = 0; step < steps; step++) {
            var random = new Random(42 ^ (model.stepsTrained() * 0x9E3779B97F4A7C15L));
            int[] doc = documents[random.nextInt(documents.length)];
            int index = random.nextInt(1, doc.length);
            runningLoss += model.train(context(doc, index), doc[index]);
            reportedSteps++;
            if (reportedSteps == 100 || step == steps - 1) {
                System.out.printf("step=%d train-loss=%.4f%n", step + 1, runningLoss / reportedSteps);
                reportedSteps = 0;
                runningLoss = 0;
            }
        }
        if (heldOut != null) {
            double loss = 0;
            int count = 0;
            for (int[] doc : heldOut) {
                for (int i = 1; i < doc.length; i++) {
                    double[] scores = model.logits(context(doc, i));
                    double max = Arrays.stream(scores).max().orElseThrow();
                    loss += max + Math.log(Arrays.stream(scores).map(score -> Math.exp(score - max)).sum()) - scores[doc[i]];
                    count++;
                }
            }
            System.out.printf("validation-loss=%.4f tokens=%d%n", loss / count, count);
        }
        model.save(checkpoint);
        System.out.println("Saved checkpoint " + checkpoint);
    }

    private static int[] context(int[] doc, int index) {
        return Arrays.copyOfRange(doc, Math.max(0, index - TinyTransformer.CONTEXT), index);
    }

    private static int[][] readDocuments(Path file) throws IOException {
        var result = Files.readAllLines(file).stream().filter(line -> !line.isBlank()).map(line -> {
            int[] input = LocalRuntime.encode(line);
            int[] document = Arrays.copyOf(input, input.length + 1);
            document[input.length] = TinyTransformer.EOS;
            return document;
        }).toArray(int[][]::new);
        if (result.length == 0) throw new IllegalArgumentException("Empty corpus: " + file);
        return result;
    }

    private static void serve(LocalRuntime runtime, int port) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        server.createContext("/generate", exchange -> handle(exchange, runtime));
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        System.out.println("Listening on http://127.0.0.1:" + server.getAddress().getPort() + "/generate");
    }

    private static void handle(HttpExchange exchange, LocalRuntime runtime) throws IOException {
        try (exchange) {
            if (!"/generate".equals(exchange.getRequestURI().getPath())) {
                respond(exchange, 404, Map.of("error", "Unknown endpoint"));
                return;
            }
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.getResponseHeaders().set("Allow", "POST");
                respond(exchange, 405, Map.of("error", "Use POST"));
                return;
            }
            byte[] body = exchange.getRequestBody().readNBytes(24_577);
            if (body.length > 24_576) {
                respond(exchange, 413, Map.of("error", "Request is too large"));
                return;
            }
            LocalRuntime.Completion completion;
            try {
                var request = JSON.readTree(body);
                if (request == null || !request.path("prompt").isTextual()
                        || !request.path("maxOutputTokens").isIntegralNumber()
                        || !request.path("maxOutputTokens").canConvertToInt()) {
                    throw new IllegalArgumentException("Provide a prompt and integer maxOutputTokens");
                }
                completion = runtime.generate(request.path("prompt").textValue(), request.path("maxOutputTokens").intValue());
            } catch (IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException e) {
                respond(exchange, 400, Map.of("error", "Invalid prompt or output limit"));
                return;
            }
            respond(exchange, 200, completion);
        }
    }

    private static void respond(HttpExchange exchange, int status, Object response) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void requireLength(String[] args, int min, int max) {
        if (args.length < min || args.length > max) throw new IllegalArgumentException("Wrong argument count for " + args[0]);
    }

    private static void print(Object result) throws IOException {
        System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    }
}
