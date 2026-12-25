package com.apiintel.platform.connectors;
import java.net.URI; import java.net.http.*; import java.time.Duration; import java.util.Map;
import org.springframework.stereotype.Component;
@Component
public class JdkHttpJsonClient implements HttpJsonClient {
  private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
      .followRedirects(HttpClient.Redirect.NEVER).build();
  public Response request(String method, String url, Map<String,String> headers, String jsonBody) {
    try {
      HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
          .header("Accept","application/json");
      headers.forEach(b::header);
      if ("GET".equals(method)) b.GET();
      else b.method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
          : HttpRequest.BodyPublishers.ofString(jsonBody)).header("Content-Type","application/json");
      HttpResponse<String> r = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
      String body = r.body() == null ? "" : r.body();
      if (body.length() > 200_000) body = body.substring(0, 200_000);
      return new Response(r.statusCode(), body);
    } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("request interrupted", e); }
      catch (Exception e) { throw new IllegalStateException("connector HTTP request failed: " + e.getMessage(), e); }
  }
}
