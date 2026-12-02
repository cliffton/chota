package io.cliffton.chota.web;

import jakarta.validation.constraints.NotBlank;

public record CreateLinkRequest(@NotBlank String url, Integer ttlDays) {
}
