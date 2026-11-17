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
		public BigDecimal next(BigDecimal houseEdge) {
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

	/** Новый игрок с забегом "Завсегдатай", у которого все $100 лежат на балансе. */
	private String playerWithHundredOnBalance() {
		String player = UUID.randomUUID().toString();
		game.startRoguelike(player, "regular", GOAL);
		game.sell(player, game.state(player).orElseThrow().inventory().stream().map(ItemView::id).toList());
		return player;
	}

	private static CrashStartRequest fromBalance(String amount, String autoCashout) {
		return new CrashStartRequest(List.of(), new BigDecimal(amount),
				autoCashout == null ? null : new BigDecimal(autoCashout));
	}

	private static String codeOf(Throwable error) {
		return ((GameException) error).code();
	}

	@Test
	void stakeLeavesTheBalanceButStaysInNetWorthWhileTheRocketFlies() {
		String player = playerWithHundredOnBalance();
		rocket.nextRocketCrashesAt("5.00");

		GameStateView flying = crash.start(player, fromBalance("40", null)).game();

		assertThat(flying.run().balance()).isEqualByComparingTo("60");
		assertThat(flying.run().inPlay()).isEqualByComparingTo("40");
		assertThat(flying.run().netWorth()).isEqualByComparingTo("100");
		assertThat(flying.crash().status()).isEqualTo("FLYING");
		// Точку падения до конца раунда знает только сервер
		assertThat(flying.crash().crashPoint()).isNull();
	}

	@Test
	void cashingOutInTimePaysStakeTimesTheMultiplier() {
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
		assertThat(after.game().run().balance()).isEqualByComparingTo("140");
		assertThat(after.game().run().inPlay()).isEqualByComparingTo("0");
		assertThat(after.game().run().netWorth()).isEqualByComparingTo("140");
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
		assertThat(after.game().run().balance()).isEqualByComparingTo("60");
		assertThat(after.game().run().netWorth()).isEqualByComparingTo("60");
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
		assertThat(later.run().balance()).isEqualByComparingTo("140");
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
		rocket.nextRocketCrashesAt("1.20");

		GameStateView flying = crash.start(player, fromBalance("100", null)).game();
		assertThat(flying.run().active()).isTrue();
		assertThat(flying.run().netWorth()).isEqualByComparingTo("100");

		clock.advance(UNTIL_DOUBLE);
		GameStateView landed = game.state(player).orElseThrow();
		assertThat(landed.run().status()).isEqualTo("BUSTED");
		assertThat(landed.run().netWorth()).isEqualByComparingTo("0");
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
		assertThat(after.run().netWorth()).isEqualByComparingTo("40060");
		assertThat(after.run().status()).isEqualTo("WON");
	}

	@Test
	void skinsCanBeStakedToo() {
		String player = UUID.randomUUID().toString();
		game.startRoguelike(player, "regular", GOAL);
		GameStateView before = game.state(player).orElseThrow();
		ItemView skin = before.inventory().get(0);
		rocket.nextRocketCrashesAt("5.00");

		crash.start(player, new CrashStartRequest(List.of(skin.id()), null, null));
		clock.advance(UNTIL_DOUBLE);
		GameStateView after = crash.cashOut(player).game();

		assertThat(after.inventory()).noneMatch(item -> item.id().equals(skin.id()));
		assertThat(after.crash().stake()).isEqualByComparingTo(skin.price());
		// Скин сгорел в ставке, а выигрыш — вдвое больше его цены — пришёл на баланс
		assertThat(after.run().balance())
				.isEqualByComparingTo(before.run().balance().add(skin.price().multiply(BigDecimal.valueOf(2))));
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
		assertThat(after.run().netWorth()).isEqualByComparingTo("60");
		assertThat(after.crash().status()).isEqualTo("CRASHED");
	}
}
