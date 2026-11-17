package dev.fantik.web;

import dev.fantik.game.GameException;
import dev.fantik.game.GameService;
import dev.fantik.game.dto.BuyRequest;
import dev.fantik.game.dto.BuyResult;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.SellRequest;
import dev.fantik.game.dto.SplitRequest;
import dev.fantik.game.dto.SplitResult;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.game.dto.UpgradeResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** JSON API страницы апгрейдера. */
@RestController
@RequestMapping("/api/game")
public class GameApiController {

	private final GameService game;

	public GameApiController(GameService game) {
		this.game = game;
	}

	@GetMapping("/state")
	public GameStateView state(@CurrentPlayer String playerId) {
		return game.state(playerId).orElseThrow(() -> new GameException("NO_RUN", "Забег ещё не начат"));
	}

	@PostMapping("/upgrade")
	public UpgradeResult upgrade(@CurrentPlayer String playerId, @Valid @RequestBody UpgradeRequest request) {
		return game.upgrade(playerId, request);
	}

	@PostMapping("/split")
	public SplitResult split(@CurrentPlayer String playerId, @Valid @RequestBody SplitRequest request) {
		return game.split(playerId, request.itemIds(), request.parts());
	}

	@PostMapping("/buy")
	public BuyResult buy(@CurrentPlayer String playerId, @Valid @RequestBody BuyRequest request) {
		return game.buy(playerId, request.target(), request.expectedPrice());
	}

	@PostMapping("/sell")
	public GameStateView sell(@CurrentPlayer String playerId, @Valid @RequestBody SellRequest request) {
		return game.sell(playerId, request.itemIds());
	}
}
