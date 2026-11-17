package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import dev.fantik.game.RunLedger.Stake;
import dev.fantik.game.dto.CrashStartRequest;
import dev.fantik.game.dto.CrashStateView;
import dev.fantik.game.dto.CrashView;
import dev.fantik.game.model.GameRun;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Игра "Креш": ставишь скины и/или баланс, ракета взлетает, множитель растёт. Успел забрать до
 * падения — получаешь ставку, умноженную на множитель, на баланс; не успел — ставка сгорает.
 * Играется на том же инвентаре и балансе, что и апгрейд, и с той же комиссией забега.
 */
@Service
public class CrashService {

	private final RunLedger ledger;
	private final CrashEngine engine;

	public CrashService(RunLedger ledger, CrashEngine engine) {
		this.ledger = ledger;
		this.engine = engine;
	}

	/** Всё для страницы "Креша": состояние забега, текущий или последний раунд, недавние полёты. */
	@Transactional
	public Optional<CrashStateView> state(String playerId) {
		return ledger.current(playerId).map(this::view);
	}

	/**
	 * Лёгкий опрос во время полёта: только раунд. Заодно досчитывает его, если ракета уже упала
	 * или сработал автовывод.
	 */
	@Transactional
	public Optional<CrashView> tick(String playerId) {
		return ledger.current(playerId).flatMap(run -> {
			if (run.isActive()) {
				engine.settleIfOver(run);
			}
			return engine.current(run.getId());
		});
	}

	@Transactional
	public CrashStateView start(String playerId, CrashStartRequest request) {
		GameRun run = ledger.requireActive(playerId);
		engine.settleIfOver(run);
		if (engine.flying(run.getId()).isPresent()) {
			throw new GameException("ROUND_IN_FLIGHT", "Ракета уже в воздухе — дождись конца полёта");
		}
		BigDecimal auto = checkAutoCashout(request.autoCashout());
		Stake stake = ledger.collectStake(run, request.itemIds(), request.balanceAmount());
		ledger.burn(run, stake);
		engine.start(run, stake.total(), stake.label(), auto);
		return view(run);
	}

	/** "Забрать": если ракета ещё летит — выигрыш на баланс, если уже упала — в ответе будет проигрыш. */
	@Transactional
	public CrashStateView cashOut(String playerId) {
		GameRun run = ledger.requireActive(playerId);
		engine.cashOut(run);
		return view(run);
	}

	private CrashStateView view(GameRun run) {
		// settle сам досчитает раунд, если тот уже закончился по времени
		return new CrashStateView(ledger.settle(run), engine.recent(run.getId()));
	}

	private BigDecimal checkAutoCashout(BigDecimal requested) {
		if (requested == null) {
			return null;
		}
		BigDecimal auto = requested.setScale(2, RoundingMode.DOWN);
		BigDecimal min = engine.config().minAutoCashout();
		BigDecimal max = engine.config().maxMultiplier();
		if (auto.compareTo(min) < 0 || auto.compareTo(max) > 0) {
			throw new GameException("BAD_AUTO_CASHOUT", "Автовывод ставится на множитель от "
					+ min.toPlainString() + " до " + max.stripTrailingZeros().toPlainString());
		}
		return auto;
	}
}
