package com.apiintel.notify;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

import com.apiintel.security.Vault;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.nio.file.Files;
import java.util.Base64;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Graph mail against WireMock stubs of the token endpoint and /me/sendMail.
 * No real Microsoft traffic. Verifies the refresh-token grant, the sendMail
 * payload, and that a rotated refresh token lands in the Vault.
 */
class OutlookGraphMailServiceTest {

  private WireMockServer server;
  private Vault vault;

  @BeforeEach
  void setUp() throws Exception {
    server = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    server.start();
    var file = Files.createTempDirectory("outlook-mail-test").resolve("platform.sqlite");
    String url = "jdbc:sqlite:" + file;
    Flyway.configure().dataSource(url, "", "").locations("classpath:db/sqlite").load().migrate();
    var db = new JdbcTemplate(new DriverManagerDataSource(url, "", ""));
    vault = new Vault(db, Base64.getEncoder().encodeToString(new byte[32]));
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private OutlookGraphMailService service() {
    return new OutlookGraphMailService("test-client", "test-secret", "refresh-1", vault,
        server.baseUrl() + "/oauth/token", server.baseUrl() + "/me/sendMail");
  }

  @Test
  void sendPinEmailExchangesTokenSendsMailAndPersistsRotatedToken() {
    server.stubFor(post(urlEqualTo("/oauth/token")).willReturn(okJson(
        "{\"token_type\":\"Bearer\",\"expires_in\":3600,"
            + "\"access_token\":\"access-1\",\"refresh_token\":\"refresh-2\"}")));
    server.stubFor(post(urlEqualTo("/me/sendMail")).willReturn(aResponse().withStatus(202)));

    assertTrue(service().sendPinEmail("alice@example.com", "123456", 10));

    server.verify(postRequestedFor(urlEqualTo("/oauth/token"))
        .withRequestBody(containing("grant_type=refresh_token"))
        .withRequestBody(containing("refresh_token=refresh-1"))
        .withRequestBody(containing("scope=")));
    server.verify(postRequestedFor(urlEqualTo("/me/sendMail"))
        .withHeader("Authorization", equalTo("Bearer access-1"))
        .withRequestBody(containing("alice@example.com"))
        .withRequestBody(containing("123456"))
        .withRequestBody(containing("10 minutes")));
    // Rotated refresh token persisted to the vault for the next send.
    assertEquals("refresh-2", vault.get(OutlookGraphMailService.VAULT_REFRESH_TOKEN_NAME));
  }

  @Test
  void unconfiguredServiceSendsNothing() {
    var unconfigured = new OutlookGraphMailService("", "", "", vault,
        server.baseUrl() + "/oauth/token", server.baseUrl() + "/me/sendMail");
    assertFalse(unconfigured.configured());
    assertFalse(unconfigured.sendPinEmail("alice@example.com", "123456", 10));
    server.verify(0, postRequestedFor(urlEqualTo("/oauth/token")));
    server.verify(0, postRequestedFor(urlEqualTo("/me/sendMail")));
  }

  @Test
  void tokenFailureReturnsFalseWithoutThrowing() {
    server.stubFor(post(urlEqualTo("/oauth/token"))
        .willReturn(aResponse().withStatus(500)));
    assertFalse(service().sendPinEmail("alice@example.com", "123456", 10));
    server.verify(0, postRequestedFor(urlEqualTo("/me/sendMail")));
  }

  @Test
  void sendMailRejectionReturnsFalse() {
    server.stubFor(post(urlEqualTo("/oauth/token")).willReturn(okJson(
        "{\"token_type\":\"Bearer\",\"expires_in\":3600,\"access_token\":\"access-1\"}")));
    server.stubFor(post(urlEqualTo("/me/sendMail"))
        .willReturn(aResponse().withStatus(401)));
    assertFalse(service().sendPinEmail("alice@example.com", "123456", 10));
  }
}
