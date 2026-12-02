package io.cliffton.chota.web;

import io.cliffton.chota.link.CodeSpaceExhaustedException;
import io.cliffton.chota.link.InvalidTtlException;
import io.cliffton.chota.link.InvalidUrlException;
import io.cliffton.chota.link.LinkNotFoundException;
import java.sql.SQLException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error as RFC 9457 application/problem+json without leaking internals: server-side
 * failures get a fixed detail, and the cause goes to the log only.
 */
@RestControllerAdvice
public class ProblemHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);

	@ExceptionHandler(InvalidUrlException.class)
	ProblemDetail invalidUrl(InvalidUrlException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
		p.setTitle("Invalid URL");
		return p;
	}

	@ExceptionHandler(InvalidTtlException.class)
	ProblemDetail invalidTtl(InvalidTtlException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
		p.setTitle("Invalid request");
		return p;
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		ProblemDetail p = ex.getBody();
		p.setTitle("Invalid request");
		p.setDetail(ex.getBindingResult().getFieldErrors().stream()
				.map(f -> f.getField() + ": " + f.getDefaultMessage())
				.sorted()
				.collect(Collectors.joining("; ")));
		return handleExceptionInternal(ex, p, headers, status, request);
	}

	@ExceptionHandler(LinkNotFoundException.class)
	ProblemDetail notFound(LinkNotFoundException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No link for this code");
		p.setTitle("Link not found");
		return p;
	}

	@ExceptionHandler(CodeSpaceExhaustedException.class)
	ProblemDetail exhausted(CodeSpaceExhaustedException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"Could not allocate a short code right now; please retry");
		p.setTitle("Service unavailable");
		return p;
	}

	/** Postgres is down or not answering in time: no connection, a failed resource, or a timeout. */
	@ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class,
			TransientDataAccessException.class})
	ProblemDetail databaseUnavailable(Exception e) {
		log.warn("Database unavailable: {}", e.toString());
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"Database unavailable, try again later");
		p.setTitle("Service unavailable");
		return p;
	}

	@ExceptionHandler(DataAccessException.class)
	ProblemDetail databaseError(DataAccessException e) {
		if (isConnectionLoss(e)) {
			return databaseUnavailable(e);
		}
		log.error("Unexpected database error", e);
		return internalError();
	}

	/**
	 * True if a pooled connection died under us. When Postgres shuts down or restarts, connections
	 * already in the pool fail with SQLSTATE 57P01 ("terminating connection due to administrator
	 * command") or a class 08 connection error. Hibernate reports those as a generic JDBC error rather
	 * than a resource failure, so they are recognised here by SQLSTATE: class 08 (connection
	 * exception) and 57P (operator intervention).
	 *
	 * <p>HikariCP evicts a connection as soon as it sees one of those states, so the rollback that
	 * follows fails with the pool's own "Connection is closed" error, which has no SQLSTATE, and Spring
	 * reports that rollback failure in place of the original error. That case is matched too.
	 */
	static boolean isConnectionLoss(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
			if (t instanceof SQLException sql) {
				String state = sql.getSQLState();
				if (state == null ? POOL_CLOSED_CONNECTION.equals(sql.getMessage())
						: state.startsWith("08") || state.startsWith("57P")) {
					return true;
				}
			}
		}
		return false;
	}

	/** HikariCP's message for any call on a connection it has already closed. */
	private static final String POOL_CLOSED_CONNECTION = "Connection is closed";

	@ExceptionHandler(Exception.class)
	ProblemDetail unexpected(Exception e) {
		log.error("Unexpected error", e);
		return internalError();
	}

	private static ProblemDetail internalError() {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
				"Unexpected error, try again later");
		p.setTitle("Internal error");
		return p;
	}
}
