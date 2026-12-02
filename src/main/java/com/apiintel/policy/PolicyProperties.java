package com.apiintel.policy;

import java.util.EnumSet;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Typed policy-mode configuration, bound from {@code platform.policy.modes}
 * in {@code application.yml} (env {@code POLICY_MODES}).
 *
 * <p>Follows the same constructor {@code @Value("${platform...}")} pattern
 * as {@link com.apiintel.config.BrowserLaunchSettings} and {@code Vault}:
 * every setting is optional and an unset value means "no modes active".
 * The value is a comma-separated list of {@link PolicyMode} names, e.g.
 * {@code NO_EXTERNAL_AI,NO_BROWSER_AUTOMATION}. An unknown name fails
 * fast at startup instead of silently ignoring a policy the operator
 * thought was on.
 */
@Component
public class PolicyProperties {

  private final Set<PolicyMode> modes;

  public PolicyProperties(@Value("${platform.policy.modes:}") String modes) {
    this.modes = parse(modes);
  }

  /** Active modes, in enum declaration order. */
  public Set<PolicyMode> modes() {
    return modes.isEmpty() ? EnumSet.noneOf(PolicyMode.class) : EnumSet.copyOf(modes);
  }

  public boolean active(PolicyMode mode) {
    return modes.contains(mode);
  }

  static Set<PolicyMode> parse(String raw) {
    var parsed = EnumSet.noneOf(PolicyMode.class);
    if (raw == null) return parsed;
    for (String part : raw.split(",")) {
      String name = part.trim();
      if (!name.isEmpty()) parsed.add(PolicyMode.fromKey(name));
    }
    return parsed;
  }
}
