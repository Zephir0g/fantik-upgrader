package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import dev.fantik.config.FantikProperties;
import dev.fantik.game.dto.CrashView;
import dev.fantik.game.model.CrashRound;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.repo.CrashRoundRepository;
import org.springframework.stereotype.Component;

/**
 * Жизненный цикл раунда "Креша". Фоновых таймеров нет: исход раунда полностью определён временем
 * старта, точкой падения и автовыводом, поэтому он досчитывается "лениво" — при любом следующем
 * обращении к забегу. Все методы работают внутри транзакции вызывающего сервиса.
 */
@Component
class CrashEngine {

	private final CrashRoundRepository rounds;
	private final CrashPointGenerator crashPoints;
	private final Clock clock;
	private final FantikProperties.Crash config;

	CrashEngine(CrashRoundRepository rounds, CrashPointGenerator crashPoints, Clock clock,
			FantikProperties properties) {
		this.rounds = rounds;
		this.crashPoints = crashPoints;
		this.clock = clock;
		this.config = properties.crash();
	}

	FantikProperties.Crash config() {
		return config;
	}

	Optional<CrashRound> flying(Long runId) {
		return rounds.findFlying(runId);
	}

	/** Ставка летящего раунда: она уже списана, но ещё не проиграна и входит в капитал. */
	BigDecimal inPlay(Long runId) {
		return flying(runId).map(CrashRound::getStake).orElse(BigDecimal.ZERO);
	}

	/** Запускает ракету. Ставка к этому моменту уже списана вызывающим кодом. */
	CrashRound start(GameRun run, BigDecimal stake, String stakeLabel, BigDecimal autoCashout) {
		return rounds.save(new CrashRound(run.getId(), stake, stakeLabel, crashPoints.next(run.getHouseEdge()),
				autoCashout, clock.millis()));
	}

	/**
	 * Досчитывает летящий раунд, если по часам он уже закончился: сработал автовывод (или потолок
	 * множителя) либо ракета упала. Выигрыш сразу зачисляется на баланс забега.
	 */
	void settleIfOver(GameRun run) {
		flying(run.getId()).ifPresent(round -> {
			long elapsed = clock.millis() - round.getStartedAtMs();
			// Потолок работает как автовывод: долетевшая до него ракета отдаёт выигрыш сама
			BigDecimal target = round.getAutoCashout() == null ? config.maxMultiplier()
					: round.getAutoCashout().min(config.maxMultiplier());
			if (target.compareTo(round.getCrashPoint()) <= 0) {
				long reachedAt = CrashMath.timeToReachMs(target, config.growthPerSecond());
				if (elapsed >= reachedAt) {
					pay(run, round, target, round.getStartedAtMs() + reachedAt);
				}
			}
			else {
				long crashedAt = CrashMath.timeToReachMs(round.getCrashPoint(), config.growthPerSecond());
				if (elapsed >= crashedAt) {
					round.crash(round.getStartedAtMs() + crashedAt);
				}
			}
		});
	}

	/**
	 * Игрок жмёт "Забрать". Если ракета ещё летит, выигрыш считается по множителю на момент прихода
	 * запроса на сервер; если она уже упала — раунд просто завершается проигрышем.
	 *
	 * @return раунд после попытки или пусто, если забирать было нечего
	 */
	Optional<CrashRound> cashOut(GameRun run) {
		settleIfOver(run);
		Optional<CrashRound> flying = flying(run.getId());
		if (flying.isEmpty()) {
			return rounds.findFirstByRunIdOrderByIdDesc(run.getId());
		}
		CrashRound round = flying.get();
		long now = clock.millis();
		BigDecimal multiplier = CrashMath.multiplierAt(now - round.getStartedAtMs(), config.growthPerSecond())
				.min(round.getCrashPoint());
		pay(run, round, multiplier, now);
		return flying;
	}

	/** Забег бросили посреди полёта: ставка сгорает. */
	void forfeit(GameRun run) {
		flying(run.getId()).ifPresent(round -> round.crash(clock.millis()));
	}

	/** Летящий раунд, а если его нет — последний завершённый (чтобы показать, чем кончилось). */
	Optional<CrashView> current(Long runId) {
		return rounds.findFirstByRunIdOrderByIdDesc(runId).map(this::view);
	}

	List<CrashView> recent(Long runId) {
		return rounds.findRecentFinished(runId).stream()
				.map(this::view)
				.toList();
	}

	private void pay(GameRun run, CrashRound round, BigDecimal multiplier, long atMs) {
		BigDecimal payout = CrashMath.payout(round.getStake(), multiplier);
		round.cashOut(multiplier.setScale(2, RoundingMode.DOWN), payout, atMs);
		run.credit(payout);
	}

	private CrashView view(CrashRound round) {
		return new CrashView(round.getId(), round.getStatus().name(), round.getStake(), round.getStakeLabel(),
				round.getStartedAtMs(), clock.millis(), config.growthPerSecond(), config.maxMultiplier(),
				round.getAutoCashout(), round.getCashoutMultiplier(), round.getPayout(),
				round.isFlying() ? null : round.getCrashPoint());
	}
}
