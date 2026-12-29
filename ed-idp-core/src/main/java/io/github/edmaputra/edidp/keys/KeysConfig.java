package io.github.edmaputra.edidp.keys;

import java.time.Clock;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

/**
 * Spring configuration for the signing-key slice.
 *
 * @author edmaputra
 * @since 0.0.1
 */
@Configuration
@EnableConfigurationProperties(SigningKeyProperties.class)
public class KeysConfig {

  @Bean
  PrivateKeyCipher privateKeyCipher(SigningKeyProperties signingKeyProperties) {
    return new AesGcmPrivateKeyCipher(signingKeyProperties);
  }

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  @Order(1)
  @ConditionalOnProperty(
      name = "edidp.seeding.enabled", havingValue = "true", matchIfMissing = true)
  ApplicationRunner signingKeyWarmupRunner(SigningKeyService signingKeyService) {
    return args -> signingKeyService.ensureProvisioned("demo");
  }
}
