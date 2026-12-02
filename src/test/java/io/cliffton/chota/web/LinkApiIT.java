package io.cliffton.chota.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import io.cliffton.chota.TestcontainersConfig;
import io.cliffton.chota.link.LinkRepository;
import java.net.http.HttpClient;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.hibernate.TransactionException;
import org.hibernate.exception.GenericJDBCException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfig.class)
class LinkApiIT {

	@LocalServerPort int port;
	@Autowired JdbcTemplate jdbc;
	@Autowired StringRedisTemplate redis;
	@MockitoSpyBean LinkRepository repository;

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

	private static DocumentContext json(ResponseEntity<String> r) {
		return JsonPath.parse(r.getBody());
	}

	private static String codeOf(ResponseEntity<String> r) {
		return json(r).read("$.code");
	}

	private static DocumentContext assertProblem(ResponseEntity<String> r, int status) {
		assertThat(r.getStatusCode().value()).isEqualTo(status);
		assertThat(r.getHeaders().getContentType()).isNotNull();
		assertThat(r.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
		DocumentContext body = json(r);
		assertThat(body.read("$.status", Integer.class)).isEqualTo(status);
		return body;
	}

	@Test
	void createReturns201WithLocationAndBody() {
		ResponseEntity<String> r = post("{\"url\":\"https://example.com/a\",\"ttlDays\":7}");
		assertThat(r.getStatusCode().value()).isEqualTo(201);
		DocumentContext body = json(r);
		String code = body.read("$.code");
		assertThat(code).hasSize(7);
		assertThat(r.getHeaders().getLocation().toString()).endsWith("/api/v1/links/" + code);
		assertThat(body.read("$.shortUrl", String.class)).isEqualTo("http://localhost:8080/" + code);
		assertThat(body.read("$.url", String.class)).isEqualTo("https://example.com/a");
		Instant createdAt = Instant.parse(body.read("$.createdAt"));
		Instant expiresAt = Instant.parse(body.read("$.expiresAt"));
		assertThat(expiresAt).isEqualTo(createdAt.plusSeconds(7 * 86_400));
	}

	@Test
	void createAndGetReturnIdenticalMillisecondTimestamps() {
		ResponseEntity<String> created = post("{\"url\":\"https://example.com/t\",\"ttlDays\":3}");
		assertThat(created.getStatusCode().value()).isEqualTo(201);
		DocumentContext posted = json(created);
		DocumentContext fetched = json(get("/api/v1/links/" + posted.read("$.code")));
		String createdAt = posted.read("$.createdAt");
		String expiresAt = posted.read("$.expiresAt");
		assertThat(fetched.read("$.createdAt", String.class)).isEqualTo(createdAt);
		assertThat(fetched.read("$.expiresAt", String.class)).isEqualTo(expiresAt);
		assertThat(Instant.parse(createdAt).getNano() % 1_000_000).isZero();
		assertThat(Instant.parse(expiresAt).getNano() % 1_000_000).isZero();
	}

	@Test
	void redirectReturns302ToTarget() {
		String code = codeOf(post("{\"url\":\"https://example.com/target\"}"));
		ResponseEntity<String> r = get("/" + code);
		assertThat(r.getStatusCode().value()).isEqualTo(302);
		assertThat(r.getHeaders().getLocation().toString()).isEqualTo("https://example.com/target");
		assertThat(r.getHeaders().getCacheControl()).contains("no-store");
	}

	@Test
	void nonAsciiUrlIsStoredAndRedirectedAsPercentEncodedAscii() {
		ResponseEntity<String> created = post("{\"url\":\"https://de.wikipedia.org/wiki/Straße\"}");
		assertThat(created.getStatusCode().value()).isEqualTo(201);
		assertThat(json(created).read("$.url", String.class))
				.isEqualTo("https://de.wikipedia.org/wiki/Stra%C3%9Fe");
		ResponseEntity<String> r = get("/" + codeOf(created));
		assertThat(r.getStatusCode().value()).isEqualTo(302);
		assertThat(r.getHeaders().getFirst("Location")).isEqualTo("https://de.wikipedia.org/wiki/Stra%C3%9Fe");
	}

	@Test
	void createRejectsUnsafeUrlWith400Problem() {
		DocumentContext body = assertProblem(post("{\"url\":\"javascript:alert(1)\"}"), 400);
		assertThat(body.read("$.title", String.class)).isEqualTo("Invalid URL");
		assertThat(body.read("$.detail", String.class)).isEqualTo("URL scheme must be http or https");
	}

	@Test
	void createRejectsMalformedJsonWith400() {
		assertProblem(post("{\"url\":"), 400);
	}

	@Test
	void createRejectsBlankUrlWith400() {
		DocumentContext body = assertProblem(post("{\"url\":\"\"}"), 400);
		assertThat(body.read("$.title", String.class)).isEqualTo("Invalid request");
		assertThat(body.read("$.detail", String.class)).isEqualTo("url: must not be blank");
	}

	@Test
	void createRejectsTtlOutOfRangeWith400() {
		DocumentContext low = assertProblem(post("{\"url\":\"https://example.com\",\"ttlDays\":0}"), 400);
		assertThat(low.read("$.title", String.class)).isEqualTo("Invalid request");
		assertThat(low.read("$.detail", String.class)).isEqualTo("ttlDays: must be greater than or equal to 1");
		DocumentContext high = assertProblem(post("{\"url\":\"https://example.com\",\"ttlDays\":366}"), 400);
		assertThat(high.read("$.detail", String.class)).isEqualTo("ttlDays: must be less than or equal to 365");
	}

	@ParameterizedTest
	@ValueSource(strings = {"/zzzzzzz", "/favicon.ico", "/abc", "/abcdefgh", "/abc-def"})
	void unknownOrMalformedCodeReturns404(String path) {
		assertProblem(get(path), 404);
	}

	@Test
	void getMetadataReturns200And404() {
		String code = codeOf(post("{\"url\":\"https://example.com/m\"}"));
		ResponseEntity<String> ok = get("/api/v1/links/" + code);
		assertThat(ok.getStatusCode().value()).isEqualTo(200);
		assertThat(json(ok).read("$.code", String.class)).isEqualTo(code);
		assertThat(json(ok).read("$.url", String.class)).isEqualTo("https://example.com/m");
		assertProblem(get("/api/v1/links/zzzzzzz"), 404);
		assertProblem(get("/api/v1/links/bad"), 404);
	}

	@Test
	void databaseUnavailableReturns503ProblemForCreateAndRedirectMiss() {
		CannotCreateTransactionException down = new CannotCreateTransactionException(
				"Could not open JPA EntityManager for transaction: secret-host:5432");
		doThrow(down).when(repository).saveAndFlush(any());
		doThrow(down).when(repository).findByCode(anyString());

		for (ResponseEntity<String> r : List.of(
				post("{\"url\":\"https://example.com/db-down\"}"), get("/zzzzzzz"))) {
			DocumentContext body = assertProblem(r, 503);
			assertThat(body.read("$.title", String.class)).isEqualTo("Service unavailable");
			assertThat(body.read("$.detail", String.class)).isEqualTo("Database unavailable, try again later");
			assertThat(r.getBody()).doesNotContain("secret-host", "CannotCreateTransaction", "EntityManager");
		}
	}

	@Test
	void pooledConnectionKilledByPostgresReturns503Problem() {
		// What a connection already in the pool raises when Postgres shuts down (57P01) or the socket
		// drops (08006): Hibernate's generic JDBC error, wrapped by Spring as JpaSystemException.
		doThrow(killed("57P01", "terminating connection due to administrator command"))
				.when(repository).saveAndFlush(any());
		doThrow(killed("08006", "An I/O error occurred while sending to the backend"))
				.when(repository).findByCode(anyString());
		ResponseEntity<String> create = post("{\"url\":\"https://example.com/db-restart\"}");
		ResponseEntity<String> miss = get("/zzzzzzz");

		// After a fatal error the pool closes the connection, so the rollback fails with the pool's
		// own error (no SQLSTATE), and Spring throws that instead of the original.
		doThrow(new JpaSystemException(new TransactionException("Unable to rollback against JDBC Connection",
				new SQLException("Connection is closed")))).when(repository).saveAndFlush(any());
		ResponseEntity<String> rollbackFailed = post("{\"url\":\"https://example.com/db-restart\"}");

		for (ResponseEntity<String> r : List.of(create, miss, rollbackFailed)) {
			DocumentContext body = assertProblem(r, 503);
			assertThat(body.read("$.detail", String.class)).isEqualTo("Database unavailable, try again later");
			assertThat(r.getBody()).doesNotContain("administrator", "I/O error", "JDBC", "rollback");
		}
	}

	private static JpaSystemException killed(String sqlState, String message) {
		return new JpaSystemException(new GenericJDBCException("could not execute statement",
				new SQLException("FATAL: " + message, sqlState)));
	}

	@Test
	void otherDatabaseErrorReturns500ProblemWithoutLeakingDetails() {
		doThrow(new InvalidDataAccessResourceUsageException("relation \"secret_table\" does not exist"))
				.when(repository).findByCode(anyString());
		ResponseEntity<String> r = get("/api/v1/links/zzzzzzz");
		DocumentContext body = assertProblem(r, 500);
		assertThat(body.read("$.title", String.class)).isEqualTo("Internal error");
		assertThat(body.read("$.detail", String.class)).isEqualTo("Unexpected error, try again later");
		assertThat(r.getBody()).doesNotContain("secret_table", "InvalidDataAccess");
	}

	@Test
	void unexpectedExceptionReturns500ProblemWithoutLeakingDetails() {
		doThrow(new IllegalArgumentException("secret internal detail"))
				.when(repository).findByCode(anyString());
		ResponseEntity<String> r = get("/api/v1/links/zzzzzzz");
		DocumentContext body = assertProblem(r, 500);
		assertThat(body.read("$.title", String.class)).isEqualTo("Internal error");
		assertThat(body.read("$.detail", String.class)).isEqualTo("Unexpected error, try again later");
		assertThat(r.getBody()).doesNotContain("secret internal detail", "IllegalArgument");
	}

	@Test
	void openApiIsServed() {
		ResponseEntity<String> r = get("/v3/api-docs");
		assertThat(r.getStatusCode().value()).isEqualTo(200);
		assertThat(json(r).read("$.paths['/api/v1/links']", Object.class)).isNotNull();
	}
}
