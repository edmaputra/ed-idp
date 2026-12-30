package io.github.edmaputra.edidp.ui;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration properties for the admin console UI add-on.
 *
 * @param enabled Whether the admin console UI is enabled. Defaults to false.
 * @param basePath Base path for admin console endpoints. Defaults to /admin.
 * @author edmaputra
 * @since 0.0.1
 */
@ConfigurationProperties(prefix = "edidp.ui")
public record UiProperties(
    boolean enabled,
    String basePath
) {

  @ConstructorBinding
  public UiProperties {
    if (basePath == null || basePath.isBlank()) {
      basePath = "/admin";
    } else {
      String normalized = basePath.trim();
      while (normalized.length() > 1 && normalized.endsWith("/")) {
        normalized = normalized.substring(0, normalized.length() - 1);
      }
      basePath = normalized.startsWith("/") ? normalized : "/" + normalized;
    }
  }

  public UiProperties() {
    this(false, "/admin");
  }
}
