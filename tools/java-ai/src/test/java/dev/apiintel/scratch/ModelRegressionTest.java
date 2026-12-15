package dev.apiintel.scratch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ModelRegressionTest {
    @TempDir Path directory;

    @Test
    void byteEncodingPreservesUnicode() {
        String text = "Java తెలుగు 🙂";
        int[] tokens = LocalRuntime.encode(text);
        assertEquals(TinyTransformer.BOS, tokens[0]);
        byte[] bytes = new byte[tokens.length - 1];
        for (int i = 1; i < tokens.length; i++) bytes[i - 1] = (byte) tokens[i];
        assertEquals(text, new String(bytes, StandardCharsets.UTF_8));
    }

    @Test
    void aFutureTokenCannotChangeEarlierLogits() {
        var model = new TinyTransformer(42);
        assertArrayEquals(model.logitsAt(new int[]{256, 97, 98}, 1),
                model.logitsAt(new int[]{256, 97, 99}, 1));
    }

    @Test
    void modelLearnsAndCheckpointPreservesOptimizerState() throws Exception {
        var model = new TinyTransformer(42);
        int[] context = LocalRuntime.encode("a");
        double firstLoss = model.train(context, 'b');
        double finalLoss = firstLoss;
        for (int i = 0; i < 39; i++) finalLoss = model.train(context, 'b');
        assertTrue(finalLoss < firstLoss / 2, "The tiny batch should be learnable");
        Path checkpoint = directory.resolve("model.ckpt");
        model.save(checkpoint);
        var restored = TinyTransformer.load(checkpoint);
        assertEquals(model.stepsTrained(), restored.stepsTrained());
        assertArrayEquals(model.logits(context), restored.logits(context));
        assertEquals(model.train(context, 'b'), restored.train(context, 'b'));
        assertArrayEquals(model.logits(context), restored.logits(context));
        assertThrows(IllegalArgumentException.class, () -> new LocalRuntime(model).generate("abc", 129));
    }

    @Test
    void scanReportsExactLocationAndPolicy() throws Exception {
        var report = new MigrationAgent(Path.of("examples/sample-project"), Path.of("examples/rules.json")).scan(null);
        assertEquals(1, report.pomsScanned());
        var finding = report.findings().get(0);
        assertEquals(7, finding.line());
        assertEquals("PROJECT-JAVA-17", finding.ruleId());
        assertTrue(finding.canApply());
        assertTrue(finding.evidence().contains("The sample project targets Java 17"));
        assertTrue(finding.copilotPrompt().contains("Run mvn verify"));
    }
}
