package dev.fantik.web;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Проверка доступности для хостинга: отвечает мгновенно и ничего не трогает. */
@RestController
public class HealthController {

	@GetMapping(path = "/healthz", produces = MediaType.TEXT_PLAIN_VALUE)
	public String health() {
		return "ok";
	}
}
