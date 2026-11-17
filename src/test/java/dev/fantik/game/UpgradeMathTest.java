package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class UpgradeMathTest {

	@Test
	void chanceIsStakeShareOfTargetPrice() {
		assertThat(UpgradeMath.chance(new BigDecimal("50"), new BigDecimal("100"), BigDecimal.ZERO))
				.isEqualByComparingTo("0.5");
	}

	@Test
	void houseEdgeShrinksChance() {
		assertThat(UpgradeMath.chance(new BigDecimal("50"), new BigDecimal("100"), new BigDecimal("0.05")))
				.isEqualByComparingTo("0.475");
	}

	@Test
	void chanceIsRoundedDownInFavourOfTheHouse() {
		// 1/3 = 0.3333333... -> 0.333333, а не 0.333334
		assertThat(UpgradeMath.chance(BigDecimal.ONE, new BigDecimal("3"), BigDecimal.ZERO))
				.isEqualByComparingTo("0.333333");
	}

	@Test
	void emptyStakeHasNoChance() {
		assertThat(UpgradeMath.chance(BigDecimal.ZERO, BigDecimal.TEN, BigDecimal.ZERO)).isEqualByComparingTo("0");
	}

	@Test
	void rollCoversZeroInclusiveToOneExclusive() {
		assertThat(UpgradeMath.roll(0)).isEqualByComparingTo("0");
		assertThat(UpgradeMath.roll(UpgradeMath.ROLL_BOUND - 1)).isEqualByComparingTo("0.999999");
	}

	@Test
	void winRequiresRollStrictlyBelowChance() {
		BigDecimal chance = new BigDecimal("0.250000");
		assertThat(UpgradeMath.isWin(new BigDecimal("0.249999"), chance)).isTrue();
		assertThat(UpgradeMath.isWin(new BigDecimal("0.250000"), chance)).isFalse();
	}

	@Test
	void exactlyChanceShareOfAllRollsWins() {
		BigDecimal chance = UpgradeMath.chance(new BigDecimal("25"), new BigDecimal("100"), BigDecimal.ZERO);
		int wins = 0;
		for (int i = 0; i < UpgradeMath.ROLL_BOUND; i++) {
			if (UpgradeMath.isWin(UpgradeMath.roll(i), chance)) {
				wins++;
			}
		}
		assertThat(wins).isEqualTo(250_000);
	}
}
