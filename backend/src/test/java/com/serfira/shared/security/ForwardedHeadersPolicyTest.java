package com.serfira.shared.security;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The login lockout and the auth rate limit key on the request's remote address (T47). Spring Boot turns on
 * forwarded-header handling by itself when it detects a cloud platform (Kubernetes, Cloud Foundry), and Tomcat's
 * RemoteIpValve then trusts every private-range peer, so a client-sent {@code X-Forwarded-For} could choose its
 * own source. Main configuration therefore pins the strategy to {@code none}; a deployment behind a known proxy
 * opts in deliberately (ADR-022 T47 addendum). Read from the files because the test application.properties
 * shadows main on the classpath.
 */
class ForwardedHeadersPolicyTest {

	@Test
	void mainConfigurationNeverTrustsForwardedHeadersByDefault() throws IOException {
		assertThat(load("src/main/resources/application.properties").getProperty("server.forward-headers-strategy"))
				.isEqualTo("none");
	}

	@Test
	void theTestConfigurationMirrorsIt() throws IOException {
		assertThat(load("src/test/resources/application.properties").getProperty("server.forward-headers-strategy"))
				.isEqualTo("none");
	}

	private static Properties load(String path) throws IOException {
		Properties properties = new Properties();
		try (InputStream in = java.nio.file.Files.newInputStream(java.nio.file.Path.of(path))) {
			properties.load(in);
		}
		return properties;
	}
}
