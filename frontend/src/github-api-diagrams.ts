type Operation = {
  request: { method: string; url: string };
  response?: { code: number }[];
};

function safeLabel(value: string) {
  return value.replace(/[^a-z0-9 /._~={}+-]/gi, " ").replace(/\s+/g, " ").trim().slice(0, 180);
}

export function apiOperationDiagrams(operation: Operation) {
  const route = safeLabel(operation.request.method + " " +
    operation.request.url.replace(/^\{\{baseUrl}}/, "")) || "HTTP request";
  const codes = [...new Set((operation.response ?? []).map(response => response.code))]
    .filter(code => Number.isInteger(code) && code >= 100 && code < 600);
  const outcomes = codes.length ? codes.map(code => "HTTP " + code) : ["HTTP response"];

  const flow = [
    "flowchart TD",
    '  client["Client"] --> endpoint["' + route + '"]',
    ...outcomes.map((outcome, index) => '  endpoint --> response' + index + '["' + outcome + '"]'),
  ].join("\n");

  const sequence = [
    "sequenceDiagram",
    "  participant Client",
    "  participant API",
    "  Client->>API: " + route,
    ...outcomes.flatMap((outcome, index) => outcomes.length > 1
      ? ["  " + (index === 0 ? "alt " : "else ") + outcome, "    API-->>Client: " + outcome]
      : ["  API-->>Client: " + outcome]),
    ...(outcomes.length > 1 ? ["  end"] : []),
  ].join("\n");

  return { flow, sequence };
}
