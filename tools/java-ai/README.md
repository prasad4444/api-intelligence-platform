# Java model, runtime, and migration agent

This standalone tool trains a byte-level decoder-only Transformer from random
weights, runs that checkpoint locally, and scans Maven projects against JSON
migration rules. It uses Java 17 and Maven. Jackson handles JSON. The model math,
training, decoding, and migration workflow are implemented here.

## 1. Build from a fresh checkout

Run these commands in PowerShell or a shell with Java 17 or later and Maven
on the path. Start from the repository root.

```powershell
cd tools/java-ai
mvn clean package
```

The runnable JAR is `target/scratch-java-ai-1.0.0.jar`. Run it without
arguments to see the commands.

## 2. Train and reload your own model

```powershell
java -Xmx512m -jar target/scratch-java-ai-1.0.0.jar train examples/train.txt target/demo.ckpt 600 examples/validation.txt
java -Xmx512m -jar target/scratch-java-ai-1.0.0.jar generate target/demo.ckpt 24 "java.version="
```

Use one UTF-8 document per line and keep validation documents in a separate
file. Training prints loss and writes the model weights and optimizer state.
Run the training command again with the same checkpoint and corpus to resume.
Choose a new checkpoint filename for a fresh training run.

The model has 8,608 parameters, two decoder blocks, four attention heads,
and a 24-byte-token context. It uses scalar reverse-mode differentiation,
AdamW, and greedy decoding. The demonstration corpus is small enough to show
loss moving and checkpoint reloads. Generated text may be incoherent, and a
generation can include a replacement character if it ends mid-UTF-8 sequence.

## 3. Start your local runtime

```powershell
java -Xmx512m -jar target/scratch-java-ai-1.0.0.jar serve target/demo.ckpt 8095
```

In a second PowerShell terminal, send a request.

```powershell
$body = @{ prompt = "java.version="; maxOutputTokens = 24 } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8095/generate -ContentType application/json -Body $body
```

The listener binds to loopback. The response includes text, input and output
token counts, and the architecture version. Input counts include the start
token, and output counts include an end token when the model emits one.
Inference uses the last 24 tokens and recomputes attention for each new token.

## 4. Scan a Maven project

```powershell
java -jar target/scratch-java-ai-1.0.0.jar scan examples/sample-project examples/rules.json
java -Xmx512m -jar target/scratch-java-ai-1.0.0.jar scan examples/sample-project examples/rules.json target/demo.ckpt
```

The JSON report identifies `PROJECT-JAVA-17` at line 7 of the sample
`pom.xml`, shows the proposed edit, and includes a Copilot prompt based on the
rule and policy excerpt. The optional checkpoint adds a separate raw model
draft. The agent loads it directly in the same process.

Copy `examples/rules.json` to define your own rules. Each rule matches a
literal value for a top-level Maven property. Use a `.md` or `.txt`
path relative to the rule file to attach a local policy excerpt, or put a
reference URL in the source field. The scanner reads Maven POMs under the
selected directory. It does not resolve effective Maven models, interpolate
properties, or rewrite Java source. Finding IDs bind the rule, evidence, and
scanned POM contents.

## 5. Approve an edit and run Maven verification

Use a trusted Git repository with a root POM and clean tracked files. The
bundled example is a directory in this repository. Copy it into its own Git
repository to try this workflow, or scan one of your existing Java repositories.

```powershell
java -jar target/scratch-java-ai-1.0.0.jar scan "C:\work\demo-repo" examples/rules.json
java -jar target/scratch-java-ai-1.0.0.jar apply "C:\work\demo-repo" examples/rules.json "<finding-id>" ai-migration/java17 "C:\work\demo-repo-java17"
```

Copy the finding ID after reviewing the before and after lines. The worktree
path must be outside the repository and must not already exist. The command
creates the branch and worktree, checks the finding again on that checkout,
applies a supported single-line property edit, and runs `mvn --batch-mode verify`.
Review the diff and Maven result in the worktree. The command leaves the
worktree available for review and eventual commit.

## Scope

This module runs independently of the platform UI. It provides a reproducible
local workflow for learning, evaluation, and extension. The sample rule is a
project policy. Replace it with authorized team rules as you onboard projects.
