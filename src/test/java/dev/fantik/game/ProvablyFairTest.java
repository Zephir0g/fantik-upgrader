package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.security.SecureRandom;

import org.junit.jupiter.api.Test;

/**
 * Эталонные значения посчитаны независимо — Node.js crypto (HMAC-SHA256 + BigInt), тем же способом,
 * что и проверка в браузере (crash.js). Совпадение до цента означает, что игрок, пересчитав раунд
 * у себя, получит ровно тот множитель, на котором упала ракета.
 */
class ProvablyFairTest {

	private static final String SEED = "3f1c0a9e5b7d2468ace013579bdf2468ace013579bdf2468ace013579bdf2468";
	private static final BigDecimal MAX = new BigDecimal("1000");

	@Test
	void hashOfTheSeedMatchesAnIndependentImplementation() {
		assertThat(ProvablyFair.sha256Hex(SEED))
				.isEqualTo("d760a121e89dbf2826ad50d64078d185fe37202315d274b4d0334190c36ad47f");
	}

	@Test
	void crashPointMatchesAnIndependentImplementation() {
		assertThat(ProvablyFair.crashPoint(SEED, "player-seed", 1, new BigDecimal("0.03"), MAX))
				.isEqualByComparingTo("5.99");
		assertThat(ProvablyFair.crashPoint(SEED, "player-seed", 2, new BigDecimal("0.03"), MAX))
				.isEqualByComparingTo("1.67");
		assertThat(ProvablyFair.crashPoint(SEED, "player-seed", 3, BigDecimal.ZERO, MAX))
				.isEqualByComparingTo("16.09");
		assertThat(ProvablyFair.crashPoint(SEED, "abc", 42, new BigDecimal("0.05"), MAX))
				.isEqualByComparingTo("1.00");
		assertThat(ProvablyFair.crashPoint(SEED, "player-seed", 26, new BigDecimal("0.03"), MAX))
				.isEqualByComparingTo("294.50");
	}

	@Test
	void everyInputChangesTheOutcome() {
		BigDecimal edge = new BigDecimal("0.03");
		BigDecimal base = ProvablyFair.crashPoint(SEED, "player-seed", 1, edge, MAX);
		assertThat(ProvablyFair.crashPoint(SEED, "player-seed", 2, edge, MAX)).isNotEqualByComparingTo(base);
		assertThat(ProvablyFair.crashPoint(SEED, "other-seed", 1, edge, MAX)).isNotEqualByComparingTo(base);
		assertThat(ProvablyFair.crashPoint(SEED.replace('3', '4'), "player-seed", 1, edge, MAX))
				.isNotEqualByComparingTo(base);
	}

	@Test
	void crashPointStaysWithinTheAllowedRange() {
		SecureRandom random = new SecureRandom();
		for (int i = 0; i < 2_000; i++) {
			BigDecimal point = ProvablyFair.crashPoint(ProvablyFair.newSeed(random), "c", i, new BigDecimal("0.05"),
					new BigDecimal("20"));
			assertThat(point).isBetween(BigDecimal.ONE, new BigDecimal("20"));
			assertThat(point.scale()).isEqualTo(2);
		}
	}

	@Test
	void chanceToReachAMultiplierIsOneMinusEdgeOverMultiplier() {
		BigDecimal edge = new BigDecimal("0.05");
		String seed = ProvablyFair.newSeed(new SecureRandom());
		int samples = 200_000;
		int reachedTwo = 0;
		int reachedTen = 0;
		for (int nonce = 0; nonce < samples; nonce++) {
			BigDecimal point = ProvablyFair.crashPoint(seed, "dist", nonce, edge, MAX);
			reachedTwo += point.compareTo(new BigDecimal("2")) >= 0 ? 1 : 0;
			reachedTen += point.compareTo(BigDecimal.TEN) >= 0 ? 1 : 0;
		}
		// (1 - 0.05) / 2 = 47.5%, (1 - 0.05) / 10 = 9.5%; допуск — около пяти стандартных отклонений
		assertThat(reachedTwo / (double) samples).isBetween(0.4693, 0.4807);
		assertThat(reachedTen / (double) samples).isBetween(0.0917, 0.0983);
	}
}
