package com.acme;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.tbk.tor.spring.config.TorAutoConfiguration;

/**
 * An auto-configuration of a downstream library that builds on Tor. Its package is sorted before the one of
 * Spring Boot: it pulls the auto-configurations of Tor in front of the web server auto-configurations.
 */
@AutoConfiguration(after = TorAutoConfiguration.class)
public class DownstreamAutoConfiguration {
}
