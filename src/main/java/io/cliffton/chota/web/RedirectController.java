package io.cliffton.chota.web;

import io.cliffton.chota.link.CodeGenerator;
import io.cliffton.chota.link.LinkService;
import io.swagger.v3.oas.annotations.Hidden;
import java.net.URI;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Hidden
public class RedirectController {

	private final LinkService service;

	public RedirectController(LinkService service) {
		this.service = service;
	}

	// The regex admits only well-formed codes; any other path falls through to a 404.
	@GetMapping("/{code:[0-9A-Za-z]{" + CodeGenerator.CODE_LENGTH + "}}")
	public ResponseEntity<Void> redirect(@PathVariable String code) {
		URI target = service.resolve(code);
		return ResponseEntity.status(HttpStatus.FOUND)
				.header(HttpHeaders.LOCATION, target.toString())
				.cacheControl(CacheControl.noStore())
				.build();
	}
}
