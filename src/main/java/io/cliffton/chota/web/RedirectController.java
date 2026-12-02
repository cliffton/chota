package io.cliffton.chota.web;

import io.cliffton.chota.config.ChotaProperties;
import io.cliffton.chota.link.CodeGenerator;
import io.cliffton.chota.link.LinkNotFoundException;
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
	private final int codeLength;

	public RedirectController(LinkService service, ChotaProperties props) {
		this.service = service;
		this.codeLength = props.codeLength();
	}

	@GetMapping("/{code:[0-9A-Za-z]{7}}")
	public ResponseEntity<Void> redirect(@PathVariable String code) {
		if (!CodeGenerator.isWellFormed(code, codeLength)) {
			throw new LinkNotFoundException(code);
		}
		URI target = service.resolve(code);
		return ResponseEntity.status(HttpStatus.FOUND)
				.header(HttpHeaders.LOCATION, target.toString())
				.cacheControl(CacheControl.noStore())
				.build();
	}
}
