package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import dev.fantik.game.dto.CrashStartRequest;
import dev.fantik.game.dto.CrashStateView;
import dev.fantik.game.dto.CrashView;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * "Креш" на настоящем Spring-контексте, но с подкрученной ракетой: тест сам задаёт точку падения
 * и двигает часы, поэтому каждый исход воспроизводим. Множитель растёт как e^(0.07 * t):
 * ровно 2.00 через 9 903 мс.
 *
 * <p>Достижения работают и здесь: за первый вывод и т. п. в инвентарь падает награда. Поэтому капитал
 * сравнивается без наград ({@link #worthWithoutRewards}), а награды проверяет {@code AchievementServiceTest}.
 */
@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:crash-service-test;DB_CLOSE_DELAY=-1" })
class CrashServiceTest {

	private static final BigDecimal GOAL = new BigDecimal("10000");
	private static final Duration UNTIL_DOUBLE = Duration.ofMillis(9_903);

	static final class ManualClock extends Clock {

		private Instant now = Instant.parse("2026-01-01T12:00:00Z");

		void advance(Duration step) {
			now = now.plus(step);
		}

		@Override
		public Instant instant() {
			return now;
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}
	}

	static final class RiggedCrashPoints implements CrashPointGenerator {

		private BigDecimal next = new BigDecimal("2.00");

		void nextRocketCrashesAt(String multiplier) {
			this.next = new BigDecimal(multiplier);
		}

		@Override
		public BigDecimal crashPoint(BigDecimal houseEdge, String serverSeed, String clientSeed, long nonce) {
			return next;
		}
	}

	@TestConfiguration
	static class Rigging {

		@Bean
		@Primary
		ManualClock manualClock() {
			return new ManualClock();
		}

		@Bean
		@Primary
		RiggedCrashPoints riggedCrashPoints() {
			return new RiggedCrashPoints();
		}
	}

	@Autowired
	private GameService game;

	@Autowired
	private CrashService crash;

	@Autowired
	private ManualClock clock;

	@Autowired
	private RiggedCrashPoints rocket;

	/** Новый игрок с забегом "Завсегдатай", у которого все $100 стартового набора лежат на балансе. */
	private String playerWithHundredOnBalance() {
		String player = UUID.randomUUID().toString();
		game.startRoguelike(player, "regular", GOAL);
		game.sell(player, game.state(player).orElseThrow().inventory().stream()
				.filter(item -> "STARTER".equals(item.origin()))
				.map(ItemView::id).toList());
		return player;
	}

	private static CrashStartRequest fromBalance(String amount, String autoCashout) {
		return new CrashStartRequest(List.of(), new BigDecimal(amount),
				autoCashout == null ? null : new BigDecimal(autoCashout), "test-seed");
	}

	private static BigDecimal rewards(GameStateView state) {
		return state.inventory().stream().filter(item -> "REWARD".equals(item.origin()))
				.map(ItemView::price).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private static BigDecimal worthWithoutRewards(GameStateView state) {
		return state.run().netWorth().subtract(rewards(state));
	}

	private static String codeOf(Throwable error) {
		return ((GameException) error).code();
	}

	@Test
	void stakeLeavesTheBalanceButStaysInNetWorthWhileTheRocketFlies() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("5.00");

		CrashStateView view = crash.start(player, fromBalance("40", null));
		GameStateView flying = view.game();

		assertThat(flying.run().balance()).isEqualByComparingTo("60");
		assertThat(flying.run().inPlay()).isEqualByComparingTo("40");
		assertThat(worthWithoutRewards(flying)).isEqualByComparingTo("100");
		assertThat(flying.crash().status()).isEqualTo("FLYING");
		// Точку падения и сид сервера до конца раунда знает только сервер; хэш виден сразу
		assertThat(flying.crash().crashPoint()).isNull();
		assertThat(flying.crash().fairness().serverSeed()).isNull();
		assertThat(flying.crash().fairness().serverSeedHash()).hasSize(64);
		assertThat(flying.crash().fairness().clientSeed()).isEqualTo("test-seed");
		assertThat(flying.crash().fairness().nonce()).isEqualTo(1L);
		// Для следующего раунда уже объявлен новый хэш
		assertThat(view.nextSeedHash()).hasSize(64).isNotEqualTo(flying.crash().fairness().serverSeedHash());
	}

	@Test
	void hashAnnouncedBeforeTheBetIsTheOneTheRoundUses() {
		String player = playerWithHundredOnBalance();
		String announced = crash.state(player).orElseThrow().nextSeedHash();
		rocket.nextRocketCrashesAt("1.50");

		crash.start(player, fromBalance("10", null));
		clock.advance(UNTIL_DOUBLE);
		CrashView finished = crash.tick(player).orElseThrow();

		assertThat(finished.fairness().serverSeedHash()).isEqualTo(announced);
		assertThat(ProvablyFair.sha256Hex(finished.fairness().serverSeed())).isEqualTo(announced);
	}

	@Test
	void cashingOutInTimeBuysASkinWorthStakeTimesTheMultiplier() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("5.00");
		crash.start(player, fromBalance("40", null));
		clock.advance(UNTIL_DOUBLE);

		CrashStateView after = crash.cashOut(player);

		CrashView round = after.game().crash();
		assertThat(round.status()).isEqualTo("CASHED");
		assertThat(round.cashoutMultiplier()).isEqualByComparingTo("2.00");
		assertThat(round.payout()).isEqualByComparingTo("80");
		assertThat(round.crashPoint()).isEqualByComparingTo("5.00");
		// Выигрыш — это скин не дороже выигрыша, а сдача — на баланс
		CrashView.Prize prize = round.prize();
		assertThat(prize).isNotNull();
		assertThat(prize.price()).isLessThanOrEqualTo(new BigDecimal("80"));
		assertThat(prize.price().add(prize.change())).isEqualByComparingTo("80");
		assertThat(after.game().inventory())
				.anyMatch(item -> item.id().equals(prize.itemId()) && "CRASH".equals(item.origin()));
		assertThat(after.game().run().balance()).isEqualByComparingTo(new BigDecimal("60").add(prize.change()));
		assertThat(after.game().run().inPlay()).isEqualByComparingTo("0");
		assertThat(worthWithoutRewards(after.game())).isEqualByComparingTo("140");
		assertThat(after.recent()).hasSize(1);
	}

	@Test
	void cashingOutAfterTheCrashLosesTheStake() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("1.50");
		crash.start(player, fromBalance("40", null));
		clock.advance(UNTIL_DOUBLE);

		CrashStateView after = crash.cashOut(player);

		assertThat(after.game().crash().status()).isEqualTo("CRASHED");
		assertThat(after.game().crash().crashPoint()).isEqualByComparingTo("1.50");
		assertThat(after.game().crash().payout()).isEqualByComparingTo("0");
		assertThat(after.game().crash().prize()).isNull();
		assertThat(after.game().run().balance()).isEqualByComparingTo("60");
		assertThat(worthWithoutRewards(after.game())).isEqualByComparingTo("60");
	}

	@Test
	void autoCashoutPaysEvenIfThePlayerWalkedAway() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("3.00");
		crash.start(player, fromBalance("40", "2.00"));
		// Игрок закрыл вкладку и вернулся через минуту — ракета давно упала, но автовывод сработал раньше
		clock.advance(Duration.ofMinutes(1));

		GameStateView later = game.state(player).orElseThrow();

		assertThat(later.crash().status()).isEqualTo("CASHED");
		assertThat(later.crash().cashoutMultiplier()).isEqualByComparingTo("2.00");
		assertThat(later.crash().prize()).isNotNull();
		assertThat(worthWithoutRewards(later)).isEqualByComparingTo("140");
	}

	@Test
	void autoCashoutAboveTheCrashPointNeverTriggers() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("1.80");
		crash.start(player, fromBalance("40", "2.00"));
		clock.advance(Duration.ofMinutes(1));

		assertThat(crash.tick(player)).hasValueSatisfying(round -> {
			assertThat(round.status()).isEqualTo("CRASHED");
			assertThat(round.crashPoint()).isEqualByComparingTo("1.80");
		});
		assertThat(game.state(player).orElseThrow().run().balance()).isEqualByComparingTo("60");
	}

	@Test
	void rocketMayCrashOnTheLaunchPad() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("1.00");

		CrashStateView after = crash.start(player, fromBalance("40", null));

		assertThat(after.game().crash().status()).isEqualTo("CRASHED");
		assertThat(after.game().run().balance()).isEqualByComparingTo("60");
	}

	@Test
	void goingAllInDoesNotEndTheRunUntilTheRocketLands() {
		String player = playerWithHundredOnBalance();
		GameStateView before = game.state(player).orElseThrow();
		rocket.nextRocketCrashesAt("1.20");

		GameStateView flying = crash.start(player, fromBalance("100", null)).game();
		assertThat(flying.run().active()).isTrue();
		assertThat(worthWithoutRewards(flying)).isEqualByComparingTo("100");

		clock.advance(UNTIL_DOUBLE);
		GameStateView landed = game.state(player).orElseThrow();
		if (rewards(before).signum() == 0) {
			// без наград за старт (нож в стартовом наборе) после проигрыша не остаётся ничего
			assertThat(landed.run().status()).isEqualTo("BUSTED");
			assertThat(landed.run().netWorth()).isEqualByComparingTo("0");
		}
		else {
			assertThat(worthWithoutRewards(landed)).isEqualByComparingTo("0");
		}
	}

	@Test
	void rocketThatReachesTheCeilingPaysOutByItselfAndCanWinTheRun() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("1000.00");
		crash.start(player, fromBalance("40", null));
		clock.advance(Duration.ofMinutes(5));

		GameStateView after = game.state(player).orElseThrow();

		assertThat(after.crash().status()).isEqualTo("CASHED");
		assertThat(after.crash().cashoutMultiplier()).isEqualByComparingTo("1000");
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo("40060");
		assertThat(after.run().status()).isEqualTo("WON");
	}

	@Test
	void skinsCanBeStakedToo() {
		String player = UUID.randomUUID().toString();
		game.startRoguelike(player, "regular", GOAL);
		GameStateView before = game.state(player).orElseThrow();
		ItemView skin = before.inventory().stream().filter(item -> "STARTER".equals(item.origin()))
				.findFirst().orElseThrow();
		rocket.nextRocketCrashesAt("5.00");

		crash.start(player, new CrashStartRequest(List.of(skin.id()), null, null, null));
		clock.advance(UNTIL_DOUBLE);
		GameStateView after = crash.cashOut(player).game();

		assertThat(after.inventory()).noneMatch(item -> item.id().equals(skin.id()));
		assertThat(after.crash().stake()).isEqualByComparingTo(skin.price());
		// Скин сгорел в ставке, а вдвое больший выигрыш вернулся новым скином и сдачей
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo(
				worthWithoutRewards(before).add(skin.price()));
		// Сид игрока не передан — сервер придумал свой
		assertThat(after.crash().fairness().clientSeed()).isNotBlank();
	}

	@Test
	void onlyOneRocketAtATime() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("5.00");
		crash.start(player, fromBalance("10", null));

		assertThatThrownBy(() -> crash.start(player, fromBalance("10", null)))
				.isInstanceOf(GameException.class)
				.extracting(CrashServiceTest::codeOf).isEqualTo("ROUND_IN_FLIGHT");
	}

	@Test
	void rejectsAutoCashoutOutsideTheAllowedRangeWithoutTakingTheStake() {
		String player = playerWithHundredOnBalance();

		assertThatThrownBy(() -> crash.start(player, fromBalance("10", "1.00")))
				.isInstanceOf(GameException.class)
				.extracting(CrashServiceTest::codeOf).isEqualTo("BAD_AUTO_CASHOUT");
		assertThat(game.state(player).orElseThrow().run().balance()).isEqualByComparingTo("100");
	}

	@Test
	void abandoningTheRunMidFlightForfeitsTheStake() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("5.00");
		crash.start(player, fromBalance("40", null));

		game.abandon(player);

		GameStateView after = game.state(player).orElseThrow();
		assertThat(after.run().status()).isEqualTo("ABANDONED");
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo("60");
		assertThat(after.crash().status()).isEqualTo("CRASHED");
	}
}
