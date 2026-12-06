package com.serfira.shared.api;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.web.filter.ServerHttpObservationFilter;

import com.serfira.TestcontainersConfiguration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Request input is bounded before validation and, for anonymous callers, before authentication: an over-long
 * JSON document or property name is refused by the parser, a declared body above the cap is refused before it
 * is read, and form and multipart bodies are never parsed. Runs a real servlet container so the filter order,
 * chunked uploads and container error handling are the production ones.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestBoundsIT {

	private static final String UNREADABLE = "Request body could not be read";
	private static final String ALLOWED_ORIGIN = "http://localhost:3000";

	private final HttpClient client = HttpClient.newHttpClient();

	@Value("${local.server.port}")
	int port;

	@Autowired
	ApplicationContext context;

	@Test
	void chunkedLoginWithHugeUnknownMemberIsRefusedWith413() throws Exception {
		HttpResponse<String> response = postChunked("/api/v1/auth/login",
				"{\"username\":\"u\",\"password\":\"p\",\"pad\":\"" + "x".repeat(70_000) + "\"}");

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(413);
		assertThat(response.body()).contains("PAYLOAD_TOO_LARGE");
	}

	@Test
	void loginWithLongPropertyNameIsRejectedByTheParser() throws Exception {
		String body = "{\"username\":\"u\",\"password\":\"p\",\"" + "n".repeat(300) + "\":1}";

		HttpResponse<String> response = postJson("/api/v1/auth/login", body);

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(400);
		assertThat(response.body()).contains(UNREADABLE);
	}

	@Test
	void formBodyOnPutIsNotParsedBeforeAuthentication() throws Exception {
		HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/contracts"))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.PUT(HttpRequest.BodyPublishers.ofString("a=%"))
				.build();

		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(401);
		assertThat(response.body()).contains("UNAUTHORIZED");
	}

	@Test
	void declaredBodyAboveTheCapIsRefusedWith413AndTheEnvelope() throws Exception {
		String body = "{\"username\":\"" + "u".repeat(70_000) + "\",\"password\":\"p\"}";

		HttpResponse<String> response = postJson("/api/v1/auth/login", body);

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(413);
		assertThat(response.body()).contains("PAYLOAD_TOO_LARGE");
		assertThat(response.headers().firstValue("X-Request-Id")).isPresent();
	}

	@Test
	void chunkedBodyAboveTheCapIsRefusedWith413() throws Exception {
		HttpResponse<String> response = postChunked("/api/v1/auth/login",
				"{\"username\":\"" + "u".repeat(70_000) + "\",\"password\":\"p\"}");

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(413);
		assertThat(response.body()).contains("PAYLOAD_TOO_LARGE");
		assertThat(response.headers().firstValue("X-Request-Id")).isPresent();
	}

	@Test
	void declaredBodyAboveTheCapFromAnAllowedOriginStaysReadableByTheBrowser() throws Exception {
		String body = "{\"username\":\"" + "u".repeat(70_000) + "\",\"password\":\"p\"}";
		HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/auth/login"))
				.header("Content-Type", "application/json")
				.header("Origin", ALLOWED_ORIGIN)
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();

		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(413);
		assertThat(response.headers().firstValue("Access-Control-Allow-Origin")).hasValue(ALLOWED_ORIGIN);
	}

	@Test
	void chunkedBodyAboveTheCapToAProtectedEndpointIsRefusedBeforeItIsRead() throws Exception {
		// Authentication answers first and never reads the body, so the cap is not needed to protect the server.
		HttpResponse<String> response = postChunked("/api/v1/contracts", "{\"pad\":\"" + "x".repeat(70_000) + "\"}");

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(401);
	}

	@Test
	void bodyLimitFilterRunsInsideHttpObservationAndBeforeSecurity() {
		int observationOrder = context.getBeansOfType(FilterRegistrationBean.class).values().stream()
				.filter(registration -> registration.getFilter() instanceof ServerHttpObservationFilter)
				.mapToInt(FilterRegistrationBean::getOrder)
				.findFirst()
				.orElseThrow();

		assertThat(RequestBoundsConfiguration.BODY_LIMIT_FILTER_ORDER)
				.as("a 413 must be recorded in http.server.requests")
				.isGreaterThan(observationOrder)
				.isLessThan(SecurityFilterProperties.DEFAULT_FILTER_ORDER);
	}

	@Test
	void chunkedBodyWithinTheCapIsReadNormally() throws Exception {
		HttpResponse<String> response = postChunked("/api/v1/auth/login",
				"{\"username\":\"nobody\",\"password\":\"wrong\"}");

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(401);
	}

	@Test
	void multipartBodyToLoginIsNotParsed() throws Exception {
		HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/auth/login"))
				.header("Content-Type", "multipart/form-data; boundary=xyz")
				.POST(HttpRequest.BodyPublishers.ofString("--xyz\r\nnot a part"))
				.build();

		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).as("body: %s", response.body()).isEqualTo(415);
	}

	@Test
	void apiDocsAreOffByDefaultAndOnOnlyInTheDemoProfile() throws Exception {
		Properties main = load(Path.of("src/main/resources/application.properties"));
		Properties demo = load(Path.of("src/main/resources/application-demo.properties"));

		assertThat(main.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
		assertThat(main.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
		assertThat(demo.getProperty("springdoc.api-docs.enabled")).isEqualTo("true");
		assertThat(demo.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("true");
	}

	// --- helpers -------------------------------------------------------------------------------------

	private HttpResponse<String> postJson(String path, String body) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(uri(path))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body))
				.build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	/** An input-stream publisher has no known length, so the client sends the body chunked. */
	private HttpResponse<String> postChunked(String path, String body) throws Exception {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		HttpRequest request = HttpRequest.newBuilder(uri(path))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
				.build();
		return client.send(request, HttpResponse.BodyHandlers.ofString());
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	private static Properties load(Path path) throws Exception {
		Properties properties = new Properties();
		try (var reader = Files.newBufferedReader(path)) {
			properties.load(reader);
		}
		return properties;
	}
}
