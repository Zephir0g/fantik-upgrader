package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import dev.fantik.config.FantikProperties;
import dev.fantik.game.dto.CrashView;
import dev.fantik.game.model.CrashRound;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.InventoryItem;
import dev.fantik.game.model.ItemOrigin;
import dev.fantik.game.repo.CrashRoundRepository;
import dev.fantik.game.repo.InventoryItemRepository;
import dev.fantik.market.MarketItem;
import dev.fantik.market.Markets;
import dev.fantik.progress.AchievementService;
import org.springframework.stereotype.Component;

/**
 * Жизненный цикл раунда "Креша". Фоновых таймеров нет: исход раунда полностью определён временем
 * старта, точкой падения и автовыводом, поэтому он досчитывается "лениво" — при любом следующем
 * обращении к забегу. Все методы работают внутри транзакции вызывающего сервиса.
 *
 * <p>Выигрыш не зачисляется деньгами: на него сразу покупается один скин, сдача падает на баланс.
 */
@Component
class CrashEngine {

	private final CrashRoundRepository rounds;
	private final CrashPointGenerator crashPoints;
	private final InventoryItemRepository items;
	private final SkinKitGenerator kits;
	private final Markets markets;
	private final AchievementService achievements;
	private final Clock clock;
	private final FantikProperties.Crash config;
	private final SecureRandom random = new SecureRandom();

	CrashEngine(CrashRoundRepository rounds, CrashPointGenerator crashPoints, InventoryItemRepository items,
			SkinKitGenerator kits, Markets markets, AchievementService achievements, Clock clock,
			FantikProperties properties) {
		this.rounds = rounds;
		this.crashPoints = crashPoints;
		this.items = items;
		this.kits = kits;
		this.markets = markets;
		this.achievements = achievements;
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

	/** SHA-256 сида, на котором полетит следующая ракета. Показывается до ставки. */
	String nextSeedHash(GameRun run) {
		return ProvablyFair.sha256Hex(run.crashSeed(() -> ProvablyFair.newSeed(random)));
	}

	/**
	 * Запускает ракету на заранее объявленном сиде; для следующего раунда сразу заводится новый.
	 * Ставка к этому моменту уже списана вызывающим кодом.
	 */
	CrashRound start(GameRun run, BigDecimal stake, String stakeLabel, BigDecimal autoCashout, String clientSeed) {
		String serverSeed = run.crashSeed(() -> ProvablyFair.newSeed(random));
		long nonce = run.nextCrashNonce();
		BigDecimal crashPoint = crashPoints.crashPoint(run.getHouseEdge(), serverSeed, clientSeed, nonce);
		run.rotateCrashSeed(ProvablyFair.newSeed(random));
		CrashRound round = rounds.save(new CrashRound(run.getId(), stake, stakeLabel, crashPoint, autoCashout,
				clock.millis(), serverSeed, ProvablyFair.sha256Hex(serverSeed), clientSeed, nonce));
		achievements.onCrashStarted(run);
		return round;
	}

	/**
	 * Досчитывает летящий раунд, если по часам он уже закончился: сработал автовывод (или потолок
	 * множителя) либо ракета упала.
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
					lose(run, round, round.getStartedAtMs() + crashedAt);
				}
			}
		});
	}

	/**
	 * Игрок жмёт "Забрать". Если ракета ещё летит, выигрыш считается по множителю на момент прихода
	 * запроса на сервер; если она уже упала — раунд просто завершается проигрышем.
	 */
	void cashOut(GameRun run) {
		settleIfOver(run);
		flying(run.getId()).ifPresent(round -> {
			long now = clock.millis();
			BigDecimal multiplier = CrashMath.multiplierAt(now - round.getStartedAtMs(), config.growthPerSecond())
					.min(round.getCrashPoint());
			pay(run, round, multiplier, now);
		});
	}

	/** Забег бросили посреди полёта: ставка сгорает. */
	void forfeit(GameRun run) {
		flying(run.getId()).ifPresent(round -> round.crash(clock.millis()));
	}

	/** Летящий раунд, а если его нет — последний завершённый (чтобы показать, чем кончилось). */
	Optional<CrashView> current(GameRun run) {
		return rounds.findFirstByRunIdOrderByIdDesc(run.getId()).map(round -> view(run, round));
	}

	List<CrashView> recent(GameRun run) {
		return rounds.findRecentFinished(run.getId()).stream().map(round -> view(run, round)).toList();
	}

	private void pay(GameRun run, CrashRound round, BigDecimal multiplier, long atMs) {
		BigDecimal payout = CrashMath.payout(round.getStake(), multiplier);
		round.cashOut(multiplier.setScale(2, RoundingMode.DOWN), payout, atMs);
		Optional<MarketItem> prize = kits.prize(markets.of(run.getSteamGame()), payout, random);
		if (prize.isPresent()) {
			MarketItem skin = prize.get();
			InventoryItem item = items.save(new InventoryItem(run.getId(), skin.name(), skin.meta().image(),
					skin.meta().rarityColor(), skin.price(), ItemOrigin.CRASH));
			BigDecimal change = payout.subtract(skin.price());
			round.awardPrize(item, change);
			run.credit(change);
		}
		else {
			// Выигрыш меньше самого дешёвого скина — остаётся на балансе
			run.credit(payout);
		}
		achievements.onCrashFinished(run, round);
	}

	private void lose(GameRun run, CrashRound round, long atMs) {
		round.crash(atMs);
		achievements.onCrashFinished(run, round);
	}

	private CrashView view(GameRun run, CrashRound round) {
		boolean flying = round.isFlying();
		CrashView.Fairness fairness = round.getServerSeedHash() == null ? null
				: new CrashView.Fairness(round.getServerSeedHash(), flying ? null : round.getServerSeed(),
						round.getClientSeed(), round.getNonce(), run.getHouseEdge());
		CrashView.Prize prize = null;
		if (round.getPrizeName() != null) {
			SkinName name = SkinName.parse(round.getPrizeName());
			prize = new CrashView.Prize(round.getPrizeItemId(), round.getPrizeName(), name.title(), name.subtitle(),
					name.wear(), round.getPrizeImage(), round.getPrizeRarityColor(), round.getPrizePrice(),
					round.getPrizeChange());
		}
		return new CrashView(round.getId(), round.getStatus().name(), round.getStake(), round.getStakeLabel(),
				round.getStartedAtMs(), clock.millis(), config.growthPerSecond(), config.maxMultiplier(),
				round.getAutoCashout(), round.getCashoutMultiplier(), round.getPayout(),
				flying ? null : round.getCrashPoint(), fairness, prize);
	}
}
