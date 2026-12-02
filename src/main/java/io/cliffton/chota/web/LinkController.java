package io.cliffton.chota.web;

import io.cliffton.chota.link.CodeGenerator;
import io.cliffton.chota.link.LinkNotFoundException;
import io.cliffton.chota.link.LinkService;
import io.cliffton.chota.link.LinkView;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/links")
public class LinkController {

	private final LinkService service;

	public LinkController(LinkService service) {
		this.service = service;
	}

	@Operation(summary = "Create a short link")
	@PostMapping
	public ResponseEntity<LinkView> create(@Valid @RequestBody CreateLinkRequest request) {
		LinkView view = service.create(request.url(), request.ttlDays());
		return ResponseEntity.created(URI.create("/api/v1/links/" + view.code())).body(view);
	}

	@Operation(summary = "Get link metadata")
	@GetMapping("/{code}")
	public LinkView get(@PathVariable String code) {
		if (!CodeGenerator.isWellFormed(code)) {
			throw new LinkNotFoundException(code);
		}
		return service.get(code);
	}
}
