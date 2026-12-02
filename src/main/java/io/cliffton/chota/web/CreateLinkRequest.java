package io.cliffton.chota.web;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CreateLinkRequest(@NotBlank String url, @Min(1) @Max(365) Integer ttlDays) {
}
