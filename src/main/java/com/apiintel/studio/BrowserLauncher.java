package com.apiintel.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Abstraction over launching the controlled Chromium window used by
 * Connection Studio. Production uses {@link PlaywrightBrowserLauncher};
 * tests inject a fake so studio flows run without a browser.
 */
public interface BrowserLauncher {

  /**
   * @param connection runtime connection (profile dir derives from ownerId/connectionId)
   * @param headless   false for interactive sign-in sessions
   * @param onUrl      navigation callback (current URL changes)
   * @param onCapture  captured xhr/fetch request, same shape as discovery captures
   * @param onAction   recorded user action from the injected recorder script
   * @param cancelled  cooperative cancellation
   */
  BrowserHandle open(OpenRequest request) throws Exception;

  record OpenRequest(
    ObjectNode connection,
    boolean headless,
    Consumer<String> onUrl,
    Consumer<ObjectNode> onCapture,
    Consumer<ObjectNode> onAction,
    BooleanSupplier cancelled
  ) {}

  interface BrowserHandle extends AutoCloseable {
    String currentUrl();
    Object evaluate(String script);
    void installRecorder(String initScript);
    String storageState();
    String identity();
    @Override void close();

    /**
     * Typed browser UI operations (§12). These are the only UI automation
     * primitives the platform exposes: a step maps to one of these calls,
     * never to an arbitrary {@code evaluate()} script — the platform must
     * not expose general-purpose JavaScript execution as an automation
     * capability. The defaults throw {@link UnsupportedOperationException}
     * so existing fake launchers (tests) keep compiling; the production
     * Playwright handle implements all of them with Playwright locators.
     * Selectors are Playwright selectors: {@code role=…}, {@code label=…},
     * {@code [data-testid=…]}, {@code #id} or CSS.
     */
    default void navigate(String url) {
      throw new UnsupportedOperationException("This browser does not support navigation");
    }

    /** Waits for the selector to be attached/visible, up to {@code timeoutMs}. */
    default void waitForSelector(String selector, int timeoutMs) {
      throw new UnsupportedOperationException("This browser does not support waiting for selectors");
    }

    /** Waits for the page load state (network idle / loaded) up to {@code timeoutMs}. */
    default void waitForLoadState(int timeoutMs) {
      throw new UnsupportedOperationException("This browser does not support waiting for load state");
    }

    /** Fills an input/textarea matched by the selector. */
    default void fill(String selector, String value) {
      throw new UnsupportedOperationException("This browser does not support filling inputs");
    }

    /** Clicks the element matched by the selector. */
    default void click(String selector) {
      throw new UnsupportedOperationException("This browser does not support clicking");
    }

    /** Returns the rendered text of the element matched by the selector. */
    default String extractText(String selector) {
      throw new UnsupportedOperationException("This browser does not support text extraction");
    }

    /**
     * Downloads the artifact at the URL into {@code targetDir} and
     * returns the saved file. The URL must already be approved by the
     * caller (host allowlist); the saved filename comes from the
     * download, sanitized against path traversal.
     */
    default java.nio.file.Path download(String url, java.nio.file.Path targetDir) {
      throw new UnsupportedOperationException("This browser does not support downloads");
    }
  }
}
