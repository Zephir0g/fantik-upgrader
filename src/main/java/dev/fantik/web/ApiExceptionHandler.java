package dev.fantik.web;

import java.util.Map;

import dev.fantik.game.GameException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Ошибки JSON API в едином виде: {@code {"code": "...", "message": "..."}}. */
@RestControllerAdvice(annotations = RestController.class)
public class ApiExceptionHandler {

	@ExceptionHandler(GameException.class)
	public ResponseEntity<Map<String, String>> onGameRule(GameException e) {
		HttpStatus status = "NO_RUN".equals(e.code()) ? HttpStatus.NOT_FOUND : HttpStatus.CONFLICT;
		return ResponseEntity.status(status).body(Map.of("code", e.code(), "message", e.getMessage()));
	}

	@ExceptionHandler({ MethodArgumentNotValidException.class, HttpMessageNotReadableException.class })
	public ResponseEntity<Map<String, String>> onBadRequest(Exception e) {
		return ResponseEntity.badRequest().body(Map.of("code", "BAD_REQUEST", "message", "Некорректный запрос"));
	}
}
