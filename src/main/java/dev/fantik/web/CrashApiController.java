package dev.fantik.web;

import dev.fantik.game.CrashService;
import dev.fantik.game.GameException;
import dev.fantik.game.dto.CrashStartRequest;
import dev.fantik.game.dto.CrashStateView;
import dev.fantik.game.dto.CrashView;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** JSON API страницы "Креша". */
@RestController
@RequestMapping("/api/crash")
public class CrashApiController {

	private final CrashService crash;

	public CrashApiController(CrashService crash) {
		this.crash = crash;
	}

	@GetMapping("/state")
	public CrashStateView state(@CurrentPlayer String playerId) {
		return crash.state(playerId).orElseThrow(() -> new GameException("NO_RUN", "Забег ещё не начат"));
	}

	/** Опрашивается несколько раз в секунду, пока ракета летит: так браузер узнаёт о падении. */
	@GetMapping("/tick")
	public ResponseEntity<CrashView> tick(@CurrentPlayer String playerId) {
		return crash.tick(playerId).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
	}

	@PostMapping("/start")
	public CrashStateView start(@CurrentPlayer String playerId, @Valid @RequestBody CrashStartRequest request) {
		return crash.start(playerId, request);
	}

	@PostMapping("/cashout")
	public CrashStateView cashOut(@CurrentPlayer String playerId) {
		return crash.cashOut(playerId);
	}
}
