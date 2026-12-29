package io.github.edmaputra.edidp.keys;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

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
}
