package com.apiintel.platform.connectors;
import java.util.Map;
/** Minimal HTTP JSON transport; injectable so connector tests use fakes (mocked, labeled as such). */
public interface HttpJsonClient {
  record Response(int status, String body) {}
  Response request(String method, String url, Map<String,String> headers, String jsonBody);
}
