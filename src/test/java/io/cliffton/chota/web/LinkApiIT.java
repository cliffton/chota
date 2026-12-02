package io.cliffton.chota.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.cliffton.chota.TestcontainersConfig;
import java.net.http.HttpClient;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfig.class)
class LinkApiIT {

	@LocalServerPort int port;
	@Autowired JdbcTemplate jdbc;
	@Autowired StringRedisTemplate redis;

	RestClient client;

	@BeforeEach
	void setUp() {
		jdbc.update("delete from link");
		Set<String> keys = redis.keys("chota:link:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
		HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
		client = RestClient.builder()
				.baseUrl("http://localhost:" + port)
				.requestFactory(new JdkClientHttpRequestFactory(http))
				.defaultStatusHandler(status -> true, (req, res) -> { })
				.build();
	}

	private ResponseEntity<String> post(String json) {
		return client.post().uri("/api/v1/links").contentType(MediaType.APPLICATION_JSON)
				.body(json).retrieve().toEntity(String.class);
	}

	private ResponseEntity<String> get(String path) {
		return client.get().uri(path).retrieve().toEntity(String.class);
	}

	private static String codeOf(String body) {
		Matcher m = Pattern.compile("\"code\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
		assertThat(m.find()).isTrue();
		return m.group(1);
	}

	private static void assertProblem(ResponseEntity<String> r, int status) {
		assertThat(r.getStatusCode().value()).isEqualTo(status);
		assertThat(r.getHeaders().getContentType()).isNotNull();
		assertThat(r.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
	}

	@Test
	void createReturns201WithLocationAndBody() {
		ResponseEntity<String> r = post("{\"url\":\"https://example.com/a\",\"ttlDays\":7}");
		assertThat(r.getStatusCode().value()).isEqualTo(201);
		String code = codeOf(r.getBody());
		assertThat(r.getHeaders().getLocation().toString()).endsWith("/api/v1/links/" + code);
		assertThat(r.getBody()).contains("\"shortUrl\"", "\"url\"", "\"createdAt\"", "\"expiresAt\"",
				"https://example.com/a");
	}

	@Test
	void redirectReturns302ToTarget() {
		String code = codeOf(post("{\"url\":\"https://example.com/target\"}").getBody());
		ResponseEntity<String> r = get("/" + code);
		assertThat(r.getStatusCode().value()).isEqualTo(302);
		assertThat(r.getHeaders().getLocation().toString()).isEqualTo("https://example.com/target");
		assertThat(r.getHeaders().getCacheControl()).contains("no-store");
	}

	@Test
	void createRejectsUnsafeUrlWith400Problem() {
		ResponseEntity<String> r = post("{\"url\":\"javascript:alert(1)\"}");
		assertProblem(r, 400);
		assertThat(r.getBody()).containsIgnoringCase("scheme");
	}

	@Test
	void createRejectsMalformedJsonWith400() {
		assertProblem(post("{\"url\":"), 400);
	}

	@Test
	void createRejectsBlankUrlAndBadTtlWith400() {
		assertProblem(post("{\"url\":\"\"}"), 400);
		assertProblem(post("{\"url\":\"https://example.com\",\"ttlDays\":0}"), 400);
		assertProblem(post("{\"url\":\"https://example.com\",\"ttlDays\":1000}"), 400);
	}

	@ParameterizedTest
	@ValueSource(strings = {"/zzzzzzz", "/favicon.ico", "/abc", "/abcdefgh", "/abc-def"})
	void unknownOrMalformedCodeReturns404(String path) {
		assertProblem(get(path), 404);
	}

	@Test
	void getMetadataReturns200And404() {
		String code = codeOf(post("{\"url\":\"https://example.com/m\"}").getBody());
		ResponseEntity<String> ok = get("/api/v1/links/" + code);
		assertThat(ok.getStatusCode().value()).isEqualTo(200);
		assertThat(ok.getBody()).contains(code, "https://example.com/m");
		assertProblem(get("/api/v1/links/zzzzzzz"), 404);
		assertProblem(get("/api/v1/links/bad"), 404);
	}

	@Test
	void openApiIsServed() {
		ResponseEntity<String> r = get("/v3/api-docs");
		assertThat(r.getStatusCode().value()).isEqualTo(200);
		assertThat(r.getBody()).contains("/api/v1/links");
	}
}
