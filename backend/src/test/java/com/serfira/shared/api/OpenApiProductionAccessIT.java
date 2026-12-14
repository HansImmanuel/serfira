package com.serfira.shared.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.serfira.SerfiraCoreApplication;
import com.serfira.shared.security.AppRole;
import com.serfira.shared.security.PiiSecuritySupport;
import com.serfira.support.TestJwts;

/**
 * Under a production profile the OpenAPI document and Swagger UI need an authenticated user. The context runs
 * with {@code prod} active and springdoc switched on, as an operator could do, so the security rule is the only
 * thing between an anonymous caller and the API description. {@link OpenApiSmokeIT} covers the public access of
 * the default test profile; the CI compose smoke check covers the demo profile.
 *
 * <p>A production profile refuses the public development keys, and the test-profile keys are among them, so this
 * context brings its own JWT and PII keys and its own database. It rebinds the JVM-global
 * {@link PiiSecuritySupport}; {@link #closeAndRestore()} rebinds the test-profile ring that every cached
 * {@code @SpringBootTest} context expects.
 */
@Testcontainers
class OpenApiProductionAccessIT {

	@Container
	static final PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:16"));

	private static final byte[] PROD_JWT_SECRET =
			"prod-profile-it-jwt-secret-0123456789".getBytes(StandardCharsets.UTF_8);
	private static final String PROD_PII_ENCRYPTION_KEY = base64("prod-profile-it-pii-aes-key-0123");
	private static final String PROD_PII_HMAC_KEY = base64("prod-profile-it-pii-hmac-key-012");

	/** The test-profile PII keys ({@code src/test/resources/application.properties}). */
	private static final byte[] TEST_PII_AES = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
	private static final byte[] TEST_PII_HMAC = "abcdef0123456789abcdef0123456789".getBytes(StandardCharsets.UTF_8);

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();

	private static ConfigurableApplicationContext context;
	private static String baseUrl;
	private static String token;

	@BeforeAll
	static void startProductionContext() {
		context = new SpringApplicationBuilder(SerfiraCoreApplication.class)
				.properties(
						"spring.datasource.url=" + postgres.getJdbcUrl(),
						"spring.datasource.username=" + postgres.getUsername(),
						"spring.datasource.password=" + postgres.getPassword(),
						"server.port=0")
				.run(
						"--spring.profiles.active=prod",
						"--serfira.security.jwt.secret-base64=" + Base64.getEncoder().encodeToString(PROD_JWT_SECRET),
						"--serfira.security.pii.encryption-key=" + PROD_PII_ENCRYPTION_KEY,
						"--serfira.security.pii.hmac-key=" + PROD_PII_HMAC_KEY,
						"--springdoc.api-docs.enabled=true",
						"--springdoc.swagger-ui.enabled=true");
		baseUrl = "http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port");

		// The resource server only accepts a token whose subject is an active app_user.
		UUID actorId = context.getBean(JdbcTemplate.class).queryForObject("""
				insert into app_user (username, password_hash, full_name, role, is_active, created_at, updated_at)
					values ('prod-docs-reader', 'test-hash', 'Docs Reader', 'MANAJEMEN', TRUE, clock_timestamp(),
					        clock_timestamp())
					returning id
				""", UUID.class);
		token = TestJwts.forRolesSignedWith(PROD_JWT_SECRET, actorId, AppRole.MANAJEMEN.name());
	}

	@AfterAll
	static void closeAndRestore() {
		if (context != null) {
			context.close();
		}
		PiiSecuritySupport.configure(TEST_PII_AES, TEST_PII_HMAC);
	}

	@Test
	void apiDocsRejectAnAnonymousCaller() throws Exception {
		assertThat(get("/v3/api-docs", null).statusCode()).isEqualTo(401);
	}

	@Test
	void swaggerUiRejectsAnAnonymousCaller() throws Exception {
		assertThat(get("/swagger-ui.html", null).statusCode()).isEqualTo(401);
		assertThat(get("/swagger-ui/index.html", null).statusCode()).isEqualTo(401);
	}

	@Test
	void apiDocsAreServedToAnAuthenticatedCaller() throws Exception {
		HttpResponse<String> response = get("/v3/api-docs", token);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).contains("\"/api/v1/contracts\"");
	}

	@Test
	void healthStaysPublic() throws Exception {
		assertThat(get("/actuator/health", null).statusCode()).isNotIn(401, 403);
	}

	private static HttpResponse<String> get(String path, String bearer) throws IOException, InterruptedException {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET();
		if (bearer != null) {
			request.header("Authorization", "Bearer " + bearer);
		}
		return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String base64(String key) {
		return Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8));
	}
}
