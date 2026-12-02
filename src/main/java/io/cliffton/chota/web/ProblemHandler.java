package io.cliffton.chota.web;

import io.cliffton.chota.link.CodeSpaceExhaustedException;
import io.cliffton.chota.link.InvalidUrlException;
import io.cliffton.chota.link.LinkNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Renders every error as RFC 9457 application/problem+json without leaking internals. */
@RestControllerAdvice
public class ProblemHandler extends ResponseEntityExceptionHandler {

	@ExceptionHandler(InvalidUrlException.class)
	ProblemDetail invalidUrl(InvalidUrlException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
		p.setTitle("Invalid URL");
		return p;
	}

	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail badArgument(IllegalArgumentException e) {
		ProblemDetail p = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
		p.setTitle("Invalid request");
		return p;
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
}
